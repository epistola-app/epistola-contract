// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.collect

import app.epistola.client.ContractMediaTypes
import app.epistola.client.error.handleErrorResponse
import app.epistola.protocol.CollectTurn
import app.epistola.protocol.Compression
import app.epistola.protocol.PartitionRouting
import app.epistola.protocol.PollBackoff
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Collects generation results via the `/generation/collect` endpoint with
 * NDJSON streaming, compression, and adaptive polling.
 *
 * Results are processed one at a time — the response is never loaded into memory.
 * Results from your node are returned first; orphaned results from dead nodes follow.
 *
 * Features:
 * - NDJSON streaming (constant memory)
 * - Compression: gzip built-in, lz4/zstd auto-detected if libraries on classpath
 * - Adaptive polling (immediate on hasMore, exponential backoff when idle)
 * - Sequence-based acknowledgment (safe on restart, partial ack)
 * - Long polling with [Builder.waitSeconds] (alpha, contract ADR 0017)
 * - Partition-aware routing key helpers
 * - Metrics via [MetricsListener]
 * - Thread-safe [collectOnce] for custom scheduling
 * - Shutdown hook for graceful stop
 *
 * Example:
 * ```
 * val collector = ResultCollector.builder()
 *     .restClient(restClient)
 *     .tenantKey("acme-corp")
 *     .handler { result ->
 *         when (result.status) {
 *             "completed" -> downloadAndProcess(result.documentId, result.correlationId)
 *             "failed" -> logFailure(result.correlationId, result.error)
 *             // An interactive job whose form was cancelled or expired (alpha, ADR 0011).
 *             "cancelled" -> logCancelled(result.correlationId, result.cancelReason)
 *             // A later 2.x may add a status; the result is acknowledged once this returns.
 *             else -> logUnhandled(result)
 *         }
 *     }
 *     .build()
 *
 * collector.start()  // blocks, runs adaptive poll loop
 * ```
 */
class ResultCollector private constructor(
    private val restClient: RestClient,
    private val tenantKey: String,
    private val batchSize: Int,
    private val minInterval: Duration,
    private val maxInterval: Duration,
    private val kickInterval: Duration,
    private val backoffMultiplier: Double,
    private val handler: (GenerationResult) -> Unit,
    private val errorHandler: ((Exception) -> Unit)?,
    private val metricsListener: MetricsListener?,
    private val objectMapper: ObjectMapper,
    private val registerShutdownHook: Boolean,
    private val waitSeconds: Int,
) {
    // The polling policy — shared with the Jakarta client, because the collapse-to-zero bug lived
    // in this arithmetic in every client.
    private val backoff = PollBackoff.of(minInterval.toMillis(), maxInterval.toMillis(), backoffMultiplier)

    // Reads each line with decimals as BigDecimal rather than Double, so a result's free-form `data`
    // holds its numbers exactly as received and goes back unchanged when it is resubmitted.
    private val lineReader = objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    // Turns a result's `data` into plain JSON values: maps, lists, strings, numbers, booleans, null.
    private val dataReader = objectMapper.readerFor(Any::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    private val running = AtomicBoolean(false)

    @Volatile
    private var currentInterval: Long = minInterval.toMillis()

    // What the next poll acknowledges. One object, so that a sequence is never sent with the token of
    // another batch; volatile, because stop() reads it on its own thread.
    @Volatile
    private var acknowledgement: Acknowledgement? = null
    private val turn = CollectTurn()
    private val pollLock = ReentrantLock()
    private var shutdownHook: Thread? = null

    // Wakeable sleep — replaces Thread.sleep so kick() can shorten an in-progress
    // wait. Capacity 1 is intentional: multiple rapid kicks collapse into one
    // (the queue can only hold one token; subsequent offer() calls are dropped
    // by tryOffer-like semantics, and we drain after wake regardless).
    private val wakeUp = LinkedBlockingQueue<Unit>(1)

    /** Current partition assignment, updated on each poll from the _meta line. */
    @Volatile
    var partitionAssignment: PartitionAssignment? = null
        private set

    companion object {
        // Generated from the spec, because the vendor media type carries the API major version.
        private val NDJSON = MediaType.parseMediaType(ContractMediaTypes.VENDOR_NDJSON)
        private val EPISTOLA_JSON = MediaType.parseMediaType(ContractMediaTypes.VENDOR_JSON)

        fun builder(): Builder = Builder()

        /**
         * How many prefixes [routingKeyToMe] tries before giving up. Reaching this means every one
         * of a thousand hashes missed every partition this node owns.
         */
        private const val MAX_ROUTING_KEY_ATTEMPTS = 1000
    }

    /**
     * A finished generation result: `completed` or `failed`, or `cancelled` for an interactive job
     * whose form was cancelled or expired (alpha, ADR 0011). Treat a status you do not recognize as
     * unknown: a later 2.x may add one.
     *
     * The members after [completedAt] were added for interactive generation; they are null for a
     * job that had no form, and for a server that does not support it.
     */
    data class GenerationResult(
        val sequence: Long,
        val requestId: String,
        val batchId: String?,
        val status: String,
        val documentId: String?,
        val correlationId: String?,
        val routingKey: String?,
        val templateKey: String?,
        val variantKey: String?,
        /** Registry of the template's catalog, in full. */
        val registry: String,
        /** Namespace of the template's catalog. */
        val namespace: String,
        /** Key of the template's catalog. */
        val catalogKey: String,
        /** Release of the template's catalog used; null when the document was rendered from a draft. */
        val version: String?,
        /** Id of the release rendered: the draft's when [version] is null. */
        val releaseId: String?,
        /** Name of the release rendered, at render time; null for a release that has none. */
        val releaseName: String?,
        val filename: String?,
        val contentType: String?,
        val sizeBytes: Long?,
        val error: String?,
        val completedAt: String?,
        /**
         * Why the job was cancelled, for a `cancelled` result: `caller`, `user` or `expired`, or a
         * reason a later 2.x adds. Null otherwise.
         */
        val cancelReason: String? = null,
        /**
         * The complete data the document rendered from, as the person amended it in the form, for a
         * failed render too; null for a job that had no form, and for a cancelled one. Plain JSON
         * values (maps, lists, strings, numbers, booleans, null), typed as the generated
         * `GenerateDocumentRequest.data` is, so it can be sent back as is to render again. Decimals
         * are [java.math.BigDecimal], so they go back exactly as they arrived.
         */
        val data: Any? = null,
        /** JSON Pointers into [data] of the fields the person changed; null without a form. */
        val editedFields: List<String>? = null,
        /**
         * The `context` the generation request gave, unchanged: the caller's own references, on
         * every status. Null when the request gave none, and from a server before 2.2.
         */
        val context: Map<String, String>? = null,
    )

    /** The last result handled, and the token of its batch when the server gave one. */
    private class Acknowledgement(val sequence: Long, val batchToken: String?)

    data class CollectResult(
        val count: Int,
        val hasMore: Boolean,
    )

    /** Partition assignment info from the server. */
    data class PartitionAssignment(
        val total: Int,
        val mine: List<Int>,
        val hash: String,
    )

    /** Callback interface for observability. */
    interface MetricsListener {
        /** Called after each poll completes. */
        fun onPoll(count: Int, hasMore: Boolean, durationMs: Long, error: Exception? = null)

        /** Called when partition assignment changes. */
        fun onPartitionChange(oldAssignment: PartitionAssignment?, newAssignment: PartitionAssignment)
    }

    // --- Partition routing helpers ---

    /**
     * Compute the partition number for a given routing key using the same
     * hash algorithm as the server (murmur3 x86 32-bit, seed 0).
     *
     * Returns null if the partition assignment is not yet known (call after first poll), or names a
     * hash this client does not implement.
     */
    fun partitionFor(routingKey: String): Int? = routing()?.partitionFor(routingKey)

    /**
     * Check if a routing key would land on one of this node's partitions.
     */
    fun isMyPartition(routingKey: String): Boolean = routing()?.isMine(routingKey) ?: false

    /**
     * Find a routing key that targets one of this node's partitions.
     *
     * Returns [key] unchanged when it already routes here; otherwise searches numbered prefixes
     * (`"0:key"`, `"1:key"`, …) for one that does. The search is deterministic, so the same key
     * always yields the same routed key. Returns null when the assignment is not yet known, or in
     * the vanishingly unlikely event that no prefix within [MAX_ROUTING_KEY_ATTEMPTS] lands here.
     *
     * The prefix is what the server hashes, so a rewritten key is a different key: pass the value
     * returned here as the request's `routingKey`, and expect it back on the result.
     */
    fun routingKeyToMe(key: String): String? = routing()?.routingKeyToMe(key)

    /**
     * The current assignment as the shared router sees it, or null while it is unknown. Also null
     * when the server hashes with an algorithm this client does not implement: routing with the
     * wrong one would send results to other nodes, while no routing only loses node affinity.
     */
    private fun routing(): PartitionRouting? = partitionAssignment
        ?.takeIf { it.hash == PartitionRouting.HASH }
        ?.let { PartitionRouting.of(it.total, it.mine) }

    // --- Poll loop ---

    /**
     * Starts the adaptive poll loop. Blocks the current thread until [stop] is called.
     */
    fun start() {
        running.set(true)
        turn.loopStarted()
        currentInterval = minInterval.toMillis()

        if (registerShutdownHook) {
            shutdownHook = Thread({ stop() }, "ResultCollector-shutdown").also {
                Runtime.getRuntime().addShutdownHook(it)
            }
        }

        try {
            while (running.get()) {
                try {
                    val askedAt = System.nanoTime()
                    val result = collectOnce()
                    if (!running.get()) break
                    val answeredAfter = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - askedAt)

                    currentInterval = when {
                        result.hasMore -> backoff.afterHasMore()
                        result.count > 0 -> backoff.afterResults()
                        PollBackoff.wasHeld(answeredAfter, waitSeconds) -> backoff.initial()
                        else -> backoff.afterIdlePoll(currentInterval)
                    }
                    val pause = when {
                        waitSeconds == 0 || result.hasMore || result.count > 0 -> currentInterval
                        // The server did the waiting.
                        PollBackoff.wasHeld(answeredAfter, waitSeconds) -> 0L
                        else -> PollBackoff.spread(currentInterval, ThreadLocalRandom.current().nextDouble())
                    }

                    sleepInterruptibly(pause)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: Exception) {
                    errorHandler?.invoke(e)
                    val jitter = ThreadLocalRandom.current().nextLong(currentInterval / 2 + 1)
                    currentInterval = backoff.afterIdlePoll(currentInterval)
                    try {
                        sleepInterruptibly(currentInterval + jitter)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        } finally {
            if (turn.loopEnded()) leave()
            removeShutdownHook()
        }
    }

    /**
     * Wakeable replacement for `Thread.sleep`. Returns early when [kick] is
     * called or when [stop] is signalled (we offer a token from both). Multiple
     * tokens collapse via [wakeUp]'s capacity-1 + [LinkedBlockingQueue.clear]
     * after wake.
     */
    private fun sleepInterruptibly(durationMs: Long) {
        if (durationMs <= 0) {
            wakeUp.clear()
            return
        }
        wakeUp.poll(durationMs, TimeUnit.MILLISECONDS)
        wakeUp.clear()
    }

    /**
     * Hint that a result is expected soon — typically called right after a
     * successful submission, so the next poll happens within [kickInterval]
     * instead of waiting out the full adaptive backoff.
     *
     * Threshold-guarded: if `currentInterval <= kickInterval` we're already
     * polling fast enough; the next poll is imminent and a wake-up would just
     * burn a poll for no benefit. So this is a no-op during active periods,
     * useful only when the collector has backed off into idle mode.
     *
     * Safe to call from any thread, any number of times — extra calls collapse
     * harmlessly thanks to the capacity-1 [wakeUp] queue.
     */
    fun kick() {
        val shortened = backoff.afterKick(currentInterval, kickInterval.toMillis())
        if (shortened != currentInterval) {
            currentInterval = shortened
            wakeUp.offer(Unit)
        }
    }

    /**
     * Signals the poll loop to stop after the current collection completes.
     *
     * With [Builder.waitSeconds], the collector also tells the server that this node leaves, so the
     * other nodes get its partitions at once. While the server is holding a request, `stop` sends
     * that itself, which ends the wait; otherwise [start] sends it before it returns. Let [start]
     * return before the process exits.
     */
    fun stop() {
        running.set(false)
        // Wake the loop so shutdown isn't delayed by an in-progress backoff.
        wakeUp.offer(Unit)
        if (turn.stop()) leave()
    }

    /**
     * Tells the server that this node stops collecting, with the acknowledgement of what it handled.
     * The answer is not read: a server that does not know `leaving` puts results in it, and those come
     * again. A failure costs time and no results, as the server then finds out by itself.
     */
    private fun leave() {
        if (waitSeconds == 0) return
        // An interrupted loop ends here as well, and an interrupted thread cannot send a request.
        val interrupted = Thread.interrupted()
        try {
            collectRequest(requestBody(limit = 1, leaving = true)).exchange { _, response ->
                if (!response.statusCode.is2xxSuccessful) handleErrorResponse(response)
            }
        } catch (e: Exception) {
            errorHandler?.invoke(e)
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun requestBody(limit: Int, leaving: Boolean = false): String = buildString {
        append("{")
        acknowledgement?.let {
            append("\"acknowledgeUpTo\":").append(it.sequence).append(",")
            if (it.batchToken != null) {
                append("\"batchToken\":").append(objectMapper.writeValueAsString(it.batchToken)).append(",")
            }
        }
        append("\"limit\":").append(limit)
        if (leaving) {
            append(",\"leaving\":true")
        } else if (waitSeconds > 0) {
            append(",\"waitSeconds\":").append(waitSeconds)
        }
        append("}")
    }

    private fun collectRequest(body: String) = restClient.method(HttpMethod.POST)
        .uri("/tenants/{tenantKey}/generation/collect", tenantKey)
        .contentType(EPISTOLA_JSON)
        .accept(NDJSON)
        .header("Accept-Encoding", Compression.acceptEncoding())
        .body(body)

    /**
     * Performs a single collection call. Thread-safe — concurrent calls are serialized
     * via a lock to prevent duplicate delivery.
     *
     * Streams the NDJSON response line by line, calling the handler for each result.
     * If the handler throws, the sequence is not advanced and the batch will be
     * redelivered on the next call.
     */
    fun collectOnce(): CollectResult = pollLock.withLock {
        val startTime = System.currentTimeMillis()
        var error: Exception? = null

        try {
            if (waitSeconds > 0 && !turn.ask()) return CollectResult(count = 0, hasMore = false)

            val result = collectRequest(requestBody(batchSize))
                .exchange { _, response ->
                    // `exchange` does not raise on an error status, so an error body would otherwise
                    // be read as result lines: a 403 problem then surfaced as a NullPointerException
                    // on its missing `sequence`. Raise it as the client raises every API error: a
                    // ProblemDetailException for problem+json, else Spring's HTTP error.
                    if (!response.statusCode.is2xxSuccessful) handleErrorResponse(response)
                    // Sniffs the stream's leading bytes rather than trusting Content-Encoding,
                    // which is only correct if every request factory this client might be configured
                    // with either leaves the body encoded or strips the header when it decodes.
                    val stream = Compression.decompress(response.body)
                    // stop() told the server that this node leaves while it held the request: what is
                    // in the answer goes to another node, and nothing acknowledges it here.
                    if (waitSeconds > 0 && !turn.answered()) {
                        return@exchange CollectResult(count = 0, hasMore = false)
                    }
                    val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))

                    var count = 0
                    var hasMore = false
                    var lastSequenceInBatch: Long? = null
                    var batchToken: String? = null

                    reader.useLines { lines ->
                        for (line in lines) {
                            if (line.isBlank()) continue
                            val node = lineReader.readTree(line)

                            if (node.has("_meta") && node["_meta"].asBoolean(false)) {
                                hasMore = node["hasMore"]?.asBoolean(false) ?: false
                                batchToken = node.optionalField("batchToken")?.asText()
                                updatePartitionAssignment(node)
                                break
                            }

                            val parsed = parseResult(node)
                            handler(parsed)
                            lastSequenceInBatch = parsed.sequence
                            count++
                        }
                    }

                    lastSequenceInBatch?.let { acknowledgement = Acknowledgement(it, batchToken) }

                    val collectResult = CollectResult(count = count, hasMore = hasMore)
                    metricsListener?.onPoll(count, hasMore, System.currentTimeMillis() - startTime)
                    collectResult
                }

            return result ?: CollectResult(count = 0, hasMore = false)
        } catch (e: Exception) {
            error = e
            turn.failed()
            metricsListener?.onPoll(0, false, System.currentTimeMillis() - startTime, e)
            throw e
        }
    }

    private fun updatePartitionAssignment(metaNode: JsonNode) {
        val partitionsNode = metaNode["partitions"] ?: return
        val newAssignment = PartitionAssignment(
            total = partitionsNode["total"]?.asInt(0) ?: return,
            mine = partitionsNode["mine"]?.values()?.map { it.asInt(0) } ?: return,
            hash = partitionsNode["hash"]?.text() ?: "murmur3",
        )
        val old = partitionAssignment
        if (old != newAssignment) {
            partitionAssignment = newAssignment
            metricsListener?.onPartitionChange(old, newAssignment)
        }
    }

    private fun parseResult(node: JsonNode) = GenerationResult(
        sequence = node.resultField("sequence").asLong(0),
        requestId = node.resultField("requestId").text(),
        batchId = node.optionalField("batchId")?.text(),
        status = node.resultField("status").text(),
        documentId = node.optionalField("documentId")?.text(),
        correlationId = node.optionalField("correlationId")?.text(),
        routingKey = node.optionalField("routingKey")?.text(),
        templateKey = node.optionalField("templateKey")?.text(),
        variantKey = node.optionalField("variantKey")?.text(),
        registry = node.resultField("registry").text(),
        namespace = node.resultField("namespace").text(),
        catalogKey = node.resultField("catalogKey").text(),
        version = node.optionalField("version")?.text(),
        releaseId = node.optionalField("releaseId")?.text(),
        releaseName = node.optionalField("releaseName")?.text(),
        filename = node.optionalField("filename")?.text(),
        contentType = node.optionalField("contentType")?.text(),
        sizeBytes = node.optionalField("sizeBytes")?.asLong(0),
        error = node.optionalField("error")?.text(),
        completedAt = node.optionalField("completedAt")?.text(),
        cancelReason = node.optionalField("cancelReason")?.text(),
        data = node.optionalField("data")?.let { dataReader.readValue<Any>(it) },
        editedFields = node.optionalField("editedFields")?.values()?.map { it.text() },
        context = node.optionalField("context")?.properties()?.associate { (key, value) -> key to value.text() },
    )

    /** [field] of a result line, or null when it is absent or JSON `null` (which `asText()` would make `"null"`). */
    private fun JsonNode.optionalField(field: String): JsonNode? = get(field)?.takeUnless { it.isNull }

    /** [field] of a result line, or a refusal naming the line instead of a bare NullPointerException. */
    private fun JsonNode.resultField(field: String): JsonNode = get(field)?.takeUnless { it.isNull } ?: throw IllegalStateException("Unexpected collect line without '$field': $this")

    /**
     * The node's value as text, as Jackson 2's `asText()` gave it: a scalar's text, and `""` for an
     * array or object. Jackson 3's `asString()` throws on those, which here would fail the whole
     * poll on one malformed member and leave the batch unacknowledged.
     */
    private fun JsonNode.text(): String = asString("")

    private fun removeShutdownHook() {
        shutdownHook?.let {
            try {
                Runtime.getRuntime().removeShutdownHook(it)
            } catch (_: IllegalStateException) {
                // JVM is already shutting down
            }
        }
        shutdownHook = null
    }

    class Builder {
        private var restClient: RestClient? = null
        private var tenantKey: String? = null
        private var batchSize: Int = 100
        private var minInterval: Duration = Duration.ofSeconds(1)
        private var maxInterval: Duration = Duration.ofSeconds(30)
        private var kickInterval: Duration = Duration.ofSeconds(3)
        private var backoffMultiplier: Double = 3.0
        private var handler: ((GenerationResult) -> Unit)? = null
        private var errorHandler: ((Exception) -> Unit)? = null
        private var metricsListener: MetricsListener? = null
        private var objectMapper: ObjectMapper? = null
        private var registerShutdownHook: Boolean = true
        private var waitSeconds: Int = 0

        fun restClient(client: RestClient) = apply { this.restClient = client }
        fun tenantKey(tenantKey: String) = apply { this.tenantKey = tenantKey }

        /** Maximum results per collection (default: 100). */
        fun batchSize(size: Int) = apply {
            require(size in 1..10000) { "batchSize must be between 1 and 10000" }
            this.batchSize = size
        }

        /** Minimum poll interval when results are flowing (default: 1s). */
        fun minInterval(interval: Duration) = apply {
            require(!interval.isNegative && !interval.isZero) { "minInterval must be positive" }
            this.minInterval = interval
        }

        /** Maximum poll interval when idle (default: 30s). */
        fun maxInterval(interval: Duration) = apply {
            require(!interval.isNegative && !interval.isZero) { "maxInterval must be positive" }
            this.maxInterval = interval
        }

        /**
         * Wait time used by [kick] to override the current backoff (default: 3s).
         * Should be small enough to feel responsive but long enough that the
         * server has had a chance to actually emit the expected row before we
         * poll for it. 3 s is a reasonable balance for typical document
         * generation latencies.
         */
        fun kickInterval(interval: Duration) = apply {
            require(!interval.isNegative && !interval.isZero) { "kickInterval must be positive" }
            this.kickInterval = interval
        }

        /**
         * Exponential backoff multiplier applied to `currentInterval` on each
         * empty poll (default: 3.0). With minInterval=1s, maxInterval=30s and
         * multiplier=3 the back-off sequence is 1s → 3s → 9s → 27s → 30s
         * (capped). Higher multipliers reach `maxInterval` faster, reducing
         * idle poll volume; the [kick] mechanism is the safety net that gets
         * us back to fast polling when a result is expected.
         */
        fun backoffMultiplier(multiplier: Double) = apply {
            require(multiplier > 1.0) { "backoffMultiplier must be > 1.0" }
            this.backoffMultiplier = multiplier
        }

        /** Handler called for each result as it streams in. */
        fun handler(handler: (GenerationResult) -> Unit) = apply { this.handler = handler }

        /** Optional error handler for collection failures. */
        fun errorHandler(handler: (Exception) -> Unit) = apply { this.errorHandler = handler }

        /** Optional metrics listener for observability. */
        fun metricsListener(listener: MetricsListener) = apply { this.metricsListener = listener }

        /** Custom ObjectMapper (default: a plain [JsonMapper], which reads `java.time` itself in Jackson 3). */
        fun objectMapper(mapper: ObjectMapper) = apply { this.objectMapper = mapper }

        /** Register a JVM shutdown hook to stop polling gracefully (default: true). */
        fun registerShutdownHook(register: Boolean) = apply { this.registerShutdownHook = register }

        /**
         * Lets the server hold a poll that finds nothing until there is a result, for at most this many
         * seconds (alpha, contract ADR 0017; default: 0, do not wait; 25 at most). A result then arrives
         * as soon as it is ready, with far fewer polls. With a server that does not wait, the collector
         * backs off as it does without this.
         *
         * The [restClient]'s read timeout must be longer. Every running process needs a node id of its
         * own: two with the same one end each other's waits.
         */
        fun waitSeconds(seconds: Int) = apply {
            require(seconds in 0..25) { "waitSeconds must be between 0 and 25" }
            this.waitSeconds = seconds
        }

        @Suppress("ktlint:standard:function-signature")
        fun build(): ResultCollector =
            ResultCollector(
                restClient = requireNotNull(restClient) { "restClient is required" },
                tenantKey = requireNotNull(tenantKey) { "tenantKey is required" },
                batchSize = batchSize,
                minInterval = minInterval,
                maxInterval = maxInterval,
                kickInterval = kickInterval,
                backoffMultiplier = backoffMultiplier,
                handler = requireNotNull(handler) { "handler is required" },
                errorHandler = errorHandler,
                metricsListener = metricsListener,
                objectMapper = objectMapper ?: JsonMapper(),
                registerShutdownHook = registerShutdownHook,
                waitSeconds = waitSeconds,
            )
    }
}
