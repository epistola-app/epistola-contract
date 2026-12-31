// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import java.io.InputStream;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * Reads a response as it arrives, and gives up when it stops arriving.
 *
 * <p>The timeout of a {@link java.net.http.HttpRequest} ends once the headers of the response are
 * there. A connection that goes silent halfway through a document would then keep the caller waiting
 * forever. This puts the same limit on the wait for each next part. It does not limit the whole: a
 * large document over a slow connection may take as long as it needs. (From Java 26 on, the JDK's own
 * timeout runs until the end of the response, so there it does limit the whole.)
 *
 * <p>The generated operations use it; there is normally no reason to use it directly.
 */
public final class ResponseBodies {

    /** @param timeout how long to wait for the next part of the body; {@code null} waits forever */
    public static BodyHandler<InputStream> ofInputStream(Duration timeout) {
        BodyHandler<InputStream> handler = BodyHandlers.ofInputStream();
        return timeout == null ? handler : response -> new TimedSubscriber(handler.apply(response), timeout);
    }

    /**
     * Passes everything on to {@code body}, and ends it when a part it asked for does not come. Time
     * the caller takes between two reads does not count once that part is in.
     */
    private static final class TimedSubscriber implements BodySubscriber<InputStream> {

        private final BodySubscriber<InputStream> body;
        private final Duration timeout;

        // Guarded by this. The caller asks for parts on its own thread, the HTTP client delivers them
        // on another, and the timer runs on a third.
        private Flow.Subscription subscription;
        private CompletableFuture<Void> timer;
        private long awaited;
        private boolean ended;

        TimedSubscriber(BodySubscriber<InputStream> body, Duration timeout) {
            this.body = body;
            this.timeout = timeout;
        }

        @Override
        public CompletionStage<InputStream> getBody() {
            return body.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription upstream) {
            synchronized (this) {
                subscription = upstream;
            }
            body.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long parts) {
                    await(parts);
                    // Outside the lock: this may deliver a part right away.
                    upstream.request(parts);
                }

                @Override
                public void cancel() {
                    end();
                    upstream.cancel();
                }
            });
        }

        @Override
        public synchronized void onNext(List<ByteBuffer> part) {
            if (ended) {
                return;
            }
            stopTimer();
            awaited--;
            body.onNext(part);
            if (awaited > 0) {
                startTimer();
            }
        }

        @Override
        public synchronized void onError(Throwable error) {
            if (end()) {
                body.onError(error);
            }
        }

        @Override
        public synchronized void onComplete() {
            if (end()) {
                body.onComplete();
            }
        }

        private synchronized void await(long parts) {
            awaited = awaited + parts < 0 ? Long.MAX_VALUE : awaited + parts;
            if (!ended && timer == null && awaited > 0) {
                startTimer();
            }
        }

        private synchronized void giveUp(CompletableFuture<Void> expired) {
            if (timer == expired && end()) {
                subscription.cancel();
                body.onError(new HttpTimeoutException("the response stopped arriving: nothing came for " + timeout));
            }
        }

        /** @return whether this ended it, rather than something before */
        private synchronized boolean end() {
            boolean first = !ended;
            ended = true;
            stopTimer();
            return first;
        }

        private void startTimer() {
            // On the timer thread the JDK has for this, so there is none of our own to stop.
            CompletableFuture<Void> next = new CompletableFuture<>();
            timer = next;
            next.completeOnTimeout(null, timeout.toNanos(), TimeUnit.NANOSECONDS).thenRun(() -> giveUp(next));
        }

        private void stopTimer() {
            if (timer != null) {
                timer.cancel(false);
                timer = null;
            }
        }
    }

    private ResponseBodies() {
    }
}
