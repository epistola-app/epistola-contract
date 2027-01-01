// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.collect;

import app.epistola.client.jakarta.model.CollectMeta;
import app.epistola.client.jakarta.model.CollectRequest;
import app.epistola.client.jakarta.model.GenerationResult;
import app.epistola.client.jakarta.model.PartitionAssignment;
import app.epistola.protocol.CollectTurn;
import app.epistola.protocol.Compression;
import app.epistola.protocol.PartitionRouting;
import app.epistola.protocol.PollBackoff;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Collects generation results from {@code /generation/collect} with NDJSON streaming,
 * compression and adaptive polling.
 *
 * <p>Results are processed one at a time — the response is never held in memory. Results from this
 * node come first; orphaned results from nodes that stopped polling follow.
 *
 * <p>A result is {@code completed} or {@code failed}, or {@code cancelled} for an interactive job
 * whose form was cancelled or expired (alpha, ADR 0011), with its {@code cancelReason}. A result of
 * an interactive job also carries the complete {@code data} the document rendered from, as the
 * person amended it, a failed render included, and {@code editedFields}. That {@code data} is typed
 * {@code Object}, as {@code GenerateDocumentRequest.data} is, so it goes back into a request as is.
 *
 * <p>What it handles:
 * <ul>
 *   <li>NDJSON streaming (constant memory)</li>
 *   <li>Compression: gzip built in, lz4/zstd used when those libraries are on the classpath</li>
 *   <li>Adaptive polling — immediate while {@code hasMore}, exponential backoff when idle</li>
 *   <li>Sequence-based acknowledgement: safe across restarts, and a batch whose handler threw
 *       is redelivered rather than lost</li>
 *   <li>Long polling with {@link Builder#waitSeconds(int)} (alpha, contract ADR 0017)</li>
 *   <li>Partition-aware routing-key helpers</li>
 *   <li>Observability through {@link MetricsListener}</li>
 *   <li>A thread-safe {@link #collectOnce()} for scheduling the polls yourself</li>
 * </ul>
 *
 * <pre>{@code
 * ResultCollector collector = ResultCollector.builder()
 *     .collectApi(collectApi)
 *     .tenantKey("acme-corp")
 *     .handler(result -> {
 *         switch (result.getStatus()) {
 *             case COMPLETED -> downloadAndProcess(result.getDocumentId(), result.getCorrelationId());
 *             case FAILED -> logFailure(result.getCorrelationId(), result.getError());
 *             case CANCELLED -> logCancelled(result.getCorrelationId(), result.getCancelReason());
 *             // A later 2.x may add a status; the result is acknowledged once this returns.
 *             default -> logUnhandled(result);
 *         }
 *     })
 *     .build();
 *
 * collector.start();  // blocks, runs the adaptive poll loop
 * }</pre>
 *
 * <p>In an application server, run {@link #start()} on a managed thread
 * ({@code ManagedExecutorService}) or drive {@link #collectOnce()} from the server's own timer
 * ({@code @Schedule}) — never on an unmanaged {@code new Thread(...)}.
 */
// Shared source: client-java compiles this file too, under its own package. What differs between the
// two is in CollectResponse and GenerationCollectApi, so keep JAX-RS and JSON-B out of here.
public final class ResultCollector {

    private final GenerationCollectApi collectApi;
    private final String tenantKey;
    private final int batchSize;
    private final Duration minInterval;
    private final Duration maxInterval;
    private final Duration kickInterval;
    private final Consumer<GenerationResult> handler;
    private final Consumer<Exception> errorHandler;
    private final MetricsListener metricsListener;
    private final boolean registerShutdownHook;

    /**
     * How many prefixes {@link #routingKeyToMe(String)} tries before giving up. Reaching this
     * means every one of a thousand hashes missed every partition this node owns.
     */
    private static final int MAX_ROUTING_KEY_ATTEMPTS = 1000;

    // The polling policy — shared with the Kotlin client, because the collapse-to-zero bug lived
    // in this arithmetic in every client.
    private final PollBackoff backoff;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ReentrantLock pollLock = new ReentrantLock();

    // Wakeable sleep — replaces Thread.sleep so kick() and stop() can cut an in-progress wait
    // short. Capacity 1 is intentional: rapid repeat calls collapse into a single wake-up.
    private final LinkedBlockingQueue<Boolean> wakeUp = new LinkedBlockingQueue<>(1);

    private volatile long currentInterval;
    private volatile PartitionAssignment partitionAssignment;

    // What the next poll acknowledges. One object, so that a sequence is never sent with the token of
    // another batch; volatile, because stop() reads it on its own thread.
    private volatile Acknowledgement acknowledgement;
    private final int waitSeconds;
    private final CollectTurn turn = new CollectTurn();
    private Thread shutdownHook;

    private ResultCollector(Builder builder) {
        this.collectApi = builder.collectApi;
        this.tenantKey = builder.tenantKey;
        this.batchSize = builder.batchSize;
        this.minInterval = builder.minInterval;
        this.maxInterval = builder.maxInterval;
        this.kickInterval = builder.kickInterval;
        this.handler = builder.handler;
        this.errorHandler = builder.errorHandler;
        this.metricsListener = builder.metricsListener;
        this.registerShutdownHook = builder.registerShutdownHook;
        this.waitSeconds = builder.waitSeconds;
        this.backoff = PollBackoff.of(
                builder.minInterval.toMillis(), builder.maxInterval.toMillis(), builder.backoffMultiplier);
        this.currentInterval = builder.minInterval.toMillis();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The last result handled, and the token of its batch when the server gave one. */
    private static final class Acknowledgement {

        private final long sequence;
        private final String batchToken;

        Acknowledgement(long sequence, String batchToken) {
            this.sequence = sequence;
            this.batchToken = batchToken;
        }
    }

    /** The outcome of a single collection. */
    public static final class CollectResult {

        private final int count;
        private final boolean hasMore;

        CollectResult(int count, boolean hasMore) {
            this.count = count;
            this.hasMore = hasMore;
        }

        /** How many results the handler was called for. */
        public int getCount() {
            return count;
        }

        /** True when the server still has results queued for this node. */
        public boolean isHasMore() {
            return hasMore;
        }
    }

    /** Observability hooks. Implementations must not block the poll loop. */
    public interface MetricsListener {

        /** Called after each poll completes, successfully or not. */
        void onPoll(int count, boolean hasMore, long durationMs, Exception error);

        /** Called when the server hands this node a different set of partitions. */
        void onPartitionChange(PartitionAssignment oldAssignment, PartitionAssignment newAssignment);
    }

    /** The current partition assignment, refreshed from the {@code _meta} line of every poll. */
    public PartitionAssignment getPartitionAssignment() {
        return partitionAssignment;
    }

    // --- Partition routing helpers ---

    /**
     * The current assignment as the shared router sees it, or null while it is unknown. Also null
     * when the server hashes with an algorithm this client does not implement: routing with the
     * wrong one would send results to other nodes, while no routing only loses node affinity.
     */
    private PartitionRouting routing() {
        PartitionAssignment assignment = partitionAssignment;
        if (assignment == null || assignment.getHash() != PartitionAssignment.HashEnum.MURMUR3) {
            return null;
        }
        return PartitionRouting.of(assignment.getTotal(), assignment.getMine());
    }

    /**
     * The partition a routing key lands on, using the server's hash (murmur3 x86 32-bit, seed 0).
     * Returns {@code null} until the first poll has reported an assignment.
     */
    public Integer partitionFor(String routingKey) {
        PartitionRouting routing = routing();
        return routing == null ? null : routing.partitionFor(routingKey);
    }

    /** True when {@code routingKey} would land on one of this node's partitions. */
    public boolean isMyPartition(String routingKey) {
        PartitionRouting routing = routing();
        return routing != null && routing.isMine(routingKey);
    }

    /**
     * A routing key that targets one of this node's partitions — useful to make a submission's
     * result come back to the node that made it. Returns {@code null} until the first poll has
     * reported an assignment.
     *
     * <p>The prefix is what the server hashes, so a rewritten key is a different key: pass the
     * value returned here as the request's {@code routingKey}, and expect it back on the result.
     */
    public String routingKeyToMe(String key) {
        PartitionRouting routing = routing();
        return routing == null ? null : routing.routingKeyToMe(key);
    }

    // --- Poll loop ---

    /** Runs the adaptive poll loop, blocking the calling thread until {@link #stop()}. */
    public void start() {
        running.set(true);
        turn.loopStarted();
        currentInterval = minInterval.toMillis();

        if (registerShutdownHook) {
            shutdownHook = new Thread(this::stop, "ResultCollector-shutdown");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        }

        try {
            while (running.get()) {
                try {
                    long askedAt = System.nanoTime();
                    CollectResult result = collectOnce();
                    if (!running.get()) {
                        break;
                    }
                    long answeredAfter = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - askedAt);
                    if (result.isHasMore()) {
                        currentInterval = backoff.afterHasMore();
                    } else if (result.getCount() > 0) {
                        currentInterval = backoff.afterResults();
                    } else if (PollBackoff.wasHeld(answeredAfter, waitSeconds)) {
                        // The server did the waiting.
                        currentInterval = backoff.initial();
                        sleepInterruptibly(0);
                        continue;
                    } else {
                        currentInterval = backoff.afterIdlePoll(currentInterval);
                        if (waitSeconds > 0) {
                            sleepInterruptibly(PollBackoff.spread(
                                    currentInterval, ThreadLocalRandom.current().nextDouble()));
                            continue;
                        }
                    }
                    sleepInterruptibly(currentInterval);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    if (errorHandler != null) {
                        errorHandler.accept(e);
                    }
                    long jitter = ThreadLocalRandom.current().nextLong(currentInterval / 2 + 1);
                    currentInterval = backoff.afterIdlePoll(currentInterval);
                    try {
                        sleepInterruptibly(currentInterval + jitter);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } finally {
            if (turn.loopEnded()) {
                leave();
            }
            removeShutdownHook();
        }
    }

    /**
     * Hints that a result is expected soon — typically called straight after a submission, so the
     * next poll happens within the kick interval instead of waiting out the full backoff.
     *
     * <p>Threshold-guarded: while the collector is already polling at or below the kick interval
     * the next poll is imminent anyway, and waking early would only burn a poll. So this does
     * nothing during active periods and matters only once the collector has backed off into idle.
     *
     * <p>Safe to call from any thread, any number of times.
     */
    public void kick() {
        long shortened = backoff.afterKick(currentInterval, kickInterval.toMillis());
        if (shortened != currentInterval) {
            currentInterval = shortened;
            wakeUp.offer(Boolean.TRUE);
        }
    }

    /**
     * Signals the poll loop to stop once the current collection completes.
     *
     * <p>With {@link Builder#waitSeconds(int)}, the collector also tells the server that this node
     * leaves, so the other nodes get its partitions at once. While the server is holding a request,
     * {@code stop} sends that itself, which ends the wait; otherwise {@link #start()} sends it before it
     * returns. Let {@link #start()} return before the process exits.
     */
    public void stop() {
        running.set(false);
        // Wake the loop so shutdown is not delayed by an in-progress backoff.
        wakeUp.offer(Boolean.TRUE);
        if (turn.stop()) {
            leave();
        }
    }

    /**
     * Tells the server that this node stops collecting, with the acknowledgement of what it handled.
     * The answer is not read: a server that does not know {@code leaving} puts results in it, and those
     * come again. A failure costs time and no results, as the server then finds out by itself.
     */
    private void leave() {
        if (waitSeconds == 0) {
            return;
        }
        // An interrupted loop ends here as well, and an interrupted thread cannot send a request.
        boolean interrupted = Thread.interrupted();
        try {
            CollectResponse.request(collectApi, tenantKey, request(1).leaving(true)).close();
        } catch (RuntimeException e) {
            if (errorHandler != null) {
                errorHandler.accept(e);
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private CollectRequest request(int limit) {
        CollectRequest request = new CollectRequest().limit(limit);
        Acknowledgement handled = acknowledgement;
        if (handled != null) {
            request.acknowledgeUpTo(handled.sequence).batchToken(handled.batchToken);
        }
        return request;
    }

    /**
     * Performs a single collection. Thread-safe: concurrent calls are serialized so a result is
     * never delivered twice.
     *
     * <p>Streams the NDJSON response line by line, calling the handler for each result. If the
     * handler throws, the acknowledgement cursor is not advanced past the failing result and the
     * rest of the batch is redelivered on the next call.
     */
    public CollectResult collectOnce() {
        pollLock.lock();
        try {
            long startTime = System.currentTimeMillis();
            try {
                CollectResult result = poll();
                if (metricsListener != null) {
                    metricsListener.onPoll(
                            result.getCount(), result.isHasMore(), System.currentTimeMillis() - startTime, null);
                }
                return result;
            } catch (RuntimeException e) {
                turn.failed();
                if (metricsListener != null) {
                    metricsListener.onPoll(0, false, System.currentTimeMillis() - startTime, e);
                }
                throw e;
            }
        } finally {
            pollLock.unlock();
        }
    }

    private CollectResult poll() {
        CollectRequest request = request(batchSize);
        if (waitSeconds > 0) {
            if (!turn.ask()) {
                return new CollectResult(0, false);
            }
            request.setWaitSeconds(waitSeconds);
        }

        try (CollectResponse response = CollectResponse.request(collectApi, tenantKey, request)) {
            if (waitSeconds > 0 && !turn.answered()) {
                // stop() told the server that this node leaves while it held the request: what is in
                // the answer goes to another node, and nothing acknowledges it here.
                return new CollectResult(0, false);
            }
            InputStream body = response.body();
            if (body == null) {
                return new CollectResult(0, false);
            }

            int count = 0;
            boolean hasMore = false;
            Long lastSequenceInBatch = null;
            String batchToken = null;

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(Compression.decompress(body), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    GenerationResult result = CollectResponse.readLine(line, GenerationResult.class);
                    if (result.getSequence() == null) {
                        // Only the trailing _meta line lacks a sequence; re-read it as such.
                        CollectMeta meta = CollectResponse.readLine(line, CollectMeta.class);
                        hasMore = applyMeta(meta);
                        batchToken = meta.getBatchToken();
                        break;
                    }
                    handler.accept(result);
                    lastSequenceInBatch = result.getSequence();
                    count++;
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to read the collect response stream", e);
            }

            // Only reached when every line was handled: a throwing handler leaves the cursor
            // where it was, so the whole batch is redelivered rather than silently dropped.
            if (lastSequenceInBatch != null) {
                acknowledgement = new Acknowledgement(lastSequenceInBatch, batchToken);
            }

            return new CollectResult(count, hasMore);
        }
    }

    private boolean applyMeta(CollectMeta meta) {
        PartitionAssignment assignment = meta.getPartitions();
        if (assignment != null && !Objects.equals(partitionAssignment, assignment)) {
            PartitionAssignment previous = partitionAssignment;
            partitionAssignment = assignment;
            if (metricsListener != null) {
                metricsListener.onPartitionChange(previous, assignment);
            }
        }
        return Boolean.TRUE.equals(meta.getHasMore());
    }

    /**
     * Wakeable replacement for {@code Thread.sleep}: returns early when {@link #kick()} or
     * {@link #stop()} offers a token, and drains any extra tokens afterwards so a burst of calls
     * cannot shorten the next wait too.
     */
    private void sleepInterruptibly(long durationMs) throws InterruptedException {
        if (durationMs <= 0) {
            wakeUp.clear();
            return;
        }
        wakeUp.poll(durationMs, TimeUnit.MILLISECONDS);
        wakeUp.clear();
    }

    private void removeShutdownHook() {
        if (shutdownHook == null) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException e) {
            // The JVM is already shutting down; the hook is running or has run.
        }
        shutdownHook = null;
    }

    /** Builds a {@link ResultCollector}. {@code collectApi}, {@code tenantKey} and {@code handler} are required. */
    public static final class Builder {

        private GenerationCollectApi collectApi;
        private String tenantKey;
        private int batchSize = 100;
        private Duration minInterval = Duration.ofSeconds(1);
        private Duration maxInterval = Duration.ofSeconds(30);
        private Duration kickInterval = Duration.ofSeconds(3);
        private double backoffMultiplier = 3.0;
        private Consumer<GenerationResult> handler;
        private Consumer<Exception> errorHandler;
        private MetricsListener metricsListener;
        private boolean registerShutdownHook = true;
        private int waitSeconds;

        /** The collect endpoint; {@link GenerationCollectApi} says how to get one. */
        public Builder collectApi(GenerationCollectApi collectApi) {
            this.collectApi = collectApi;
            return this;
        }

        public Builder tenantKey(String tenantKey) {
            this.tenantKey = tenantKey;
            return this;
        }

        /** Maximum results per collection (default: 100). */
        public Builder batchSize(int batchSize) {
            if (batchSize < 1 || batchSize > 10000) {
                throw new IllegalArgumentException("batchSize must be between 1 and 10000");
            }
            this.batchSize = batchSize;
            return this;
        }

        /** Minimum poll interval while results are flowing (default: 1s). */
        public Builder minInterval(Duration minInterval) {
            this.minInterval = requirePositive(minInterval, "minInterval");
            return this;
        }

        /** Maximum poll interval when idle (default: 30s). */
        public Builder maxInterval(Duration maxInterval) {
            this.maxInterval = requirePositive(maxInterval, "maxInterval");
            return this;
        }

        /**
         * Wait used by {@link #kick()} to override the current backoff (default: 3s). Short enough
         * to feel responsive, long enough that the server has had a chance to produce the expected
         * result before the poll asks for it.
         */
        public Builder kickInterval(Duration kickInterval) {
            this.kickInterval = requirePositive(kickInterval, "kickInterval");
            return this;
        }

        /**
         * Exponential backoff multiplier applied on each empty poll (default: 3.0). With the
         * default 1s minimum and 30s maximum that is 1s → 3s → 9s → 27s → 30s. Higher multipliers
         * reach the maximum sooner and cut idle poll volume; {@link #kick()} is the safety net that
         * gets back to fast polling when a result is expected.
         */
        public Builder backoffMultiplier(double backoffMultiplier) {
            if (backoffMultiplier <= 1.0) {
                throw new IllegalArgumentException("backoffMultiplier must be > 1.0");
            }
            this.backoffMultiplier = backoffMultiplier;
            return this;
        }

        /** Called for each result as it streams in. Throwing leaves the batch unacknowledged from that point. */
        public Builder handler(Consumer<GenerationResult> handler) {
            this.handler = handler;
            return this;
        }

        /** Optional handler for collection failures; the loop backs off and retries either way. */
        public Builder errorHandler(Consumer<Exception> errorHandler) {
            this.errorHandler = errorHandler;
            return this;
        }

        /** Optional metrics listener. */
        public Builder metricsListener(MetricsListener metricsListener) {
            this.metricsListener = metricsListener;
            return this;
        }

        /**
         * Registers a JVM shutdown hook that stops polling gracefully (default: true). Turn it off
         * inside an application server, where the container's lifecycle callbacks own shutdown.
         */
        public Builder registerShutdownHook(boolean registerShutdownHook) {
            this.registerShutdownHook = registerShutdownHook;
            return this;
        }

        /**
         * Lets the server hold a poll that finds nothing until there is a result, for at most this many
         * seconds (alpha, contract ADR 0017; default: 0, do not wait; 25 at most). A result then arrives
         * as soon as it is ready, with far fewer polls. With a server that does not wait, the collector
         * backs off as it does without this.
         *
         * <p>The client's read timeout must be longer. Every running process needs a node id of its own:
         * two with the same one end each other's waits.
         */
        public Builder waitSeconds(int waitSeconds) {
            if (waitSeconds < 0 || waitSeconds > 25) {
                throw new IllegalArgumentException("waitSeconds must be between 0 and 25");
            }
            this.waitSeconds = waitSeconds;
            return this;
        }

        public ResultCollector build() {
            if (collectApi == null) {
                throw new IllegalStateException("collectApi is required");
            }
            if (tenantKey == null) {
                throw new IllegalStateException("tenantKey is required");
            }
            if (handler == null) {
                throw new IllegalStateException("handler is required");
            }
            return new ResultCollector(this);
        }

        private static Duration requirePositive(Duration value, String name) {
            if (value == null || value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
            return value;
        }
    }
}
