// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.generate;

import app.epistola.client.java.ApiException;
import app.epistola.client.java.api.GenerationApi;
import app.epistola.client.java.model.DocumentGenerationItemDto;
import app.epistola.client.java.model.DocumentGenerationJobDto;
import app.epistola.client.java.model.GenerateDocumentRequest;
import app.epistola.client.java.model.GenerationItemStatus;
import app.epistola.client.java.model.GenerationJobStatus;
import app.epistola.protocol.PollBackoff;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Generates one document and waits for it.
 *
 * <pre>{@code
 * DocumentGenerator generator = new DocumentGenerator(epistola.api(GenerationApi::new));
 * byte[] pdf = generator.generate("acme-corp", request).content();
 * }</pre>
 *
 * <p>For a plugin, a script or a button: something that needs one document now and has a thread to
 * spare. Generation is asynchronous, so this asks for the job's status until the document is there.
 * An application that generates many should submit them and let {@code ResultCollector} bring the
 * results: one request then answers for all of them, and nothing is lost when the application
 * restarts halfway.
 *
 * <p>Thread-safe.
 */
public final class DocumentGenerator {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    /** From a quarter to half a second between questions: someone is waiting, and the question is cheap. */
    private static final PollBackoff BACKOFF = PollBackoff.of(250, 500, 2.0);

    private final GenerationApi generation;
    private final Duration timeout;

    /** Waits up to a minute for a document. */
    public DocumentGenerator(GenerationApi generation) {
        this(generation, DEFAULT_TIMEOUT);
    }

    /** @param timeout how long to wait for a document, from the moment the request was accepted */
    public DocumentGenerator(GenerationApi generation, Duration timeout) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.generation = generation;
        this.timeout = timeout;
    }

    /**
     * Generates a document and returns it.
     *
     * @throws ApiException when Epistola refuses the request; a {@code ProblemDetailException} says why
     * @throws DocumentGenerationException when it accepted the request, and no document came of it
     */
    public GeneratedDocument generate(String tenantKey, GenerateDocumentRequest request) {
        if (request.getInteractive() != null) {
            throw new IllegalArgumentException(
                    "an interactive request waits for a person to submit a form, which may take days;"
                            + " submit it with GenerationApi and collect the result");
        }
        UUID requestId = generation.generateDocument(tenantKey, request).getRequestId();
        try {
            awaitEnd(tenantKey, requestId);
            UUID documentId = documentOf(tenantKey, requestId);
            return new GeneratedDocument(requestId, documentId, generation.downloadDocument(tenantKey, documentId));
        } catch (ApiException e) {
            throw new DocumentGenerationException(
                    requestId, null, "generation request " + requestId + " was accepted, but then: " + e.getMessage(), e);
        }
    }

    private void awaitEnd(String tenantKey, UUID requestId) {
        long deadline = System.nanoTime() + timeout.toNanos();
        long interval = BACKOFF.afterResults();
        while (!hasEnded(tenantKey, requestId, deadline)) {
            long remaining = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
            if (remaining <= 0) {
                throw new DocumentGenerationException(
                        requestId, null, "generation request " + requestId + " was not ready within " + timeout, null);
            }
            try {
                Thread.sleep(Math.min(interval, remaining));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DocumentGenerationException(
                        requestId, null, "interrupted while waiting for generation request " + requestId, e);
            }
            interval = BACKOFF.afterIdlePoll(interval);
        }
    }

    /**
     * Whether the job is done, one way or another. A question the server could not answer (no
     * connection, or a 5xx) is asked again while there is time: the job goes on regardless.
     */
    private boolean hasEnded(String tenantKey, UUID requestId, long deadline) {
        try {
            DocumentGenerationJobDto job = generation.getGenerationJobStatus(tenantKey, requestId, null);
            GenerationJobStatus status = job.getStatus();
            if (status == GenerationJobStatus.FAILED || status == GenerationJobStatus.CANCELLED) {
                boolean failed = status == GenerationJobStatus.FAILED;
                throw new DocumentGenerationException(
                        requestId,
                        failed ? GenerationItemStatus.FAILED : GenerationItemStatus.CANCELLED,
                        failed
                                ? "generation request " + requestId + " failed: " + job.getErrorMessage()
                                : "generation request " + requestId + " was cancelled: " + job.getCancelReason(),
                        null);
            }
            return status == GenerationJobStatus.COMPLETED;
        } catch (ApiException e) {
            boolean mayPass = e.getCode() == 0 || e.getCode() >= 500;
            if (mayPass && !Thread.currentThread().isInterrupted() && System.nanoTime() < deadline) {
                return false;
            }
            throw e;
        }
    }

    /** A job that completed has tried its items; whether this one became a document is on the item. */
    private UUID documentOf(String tenantKey, UUID requestId) {
        List<DocumentGenerationItemDto> items =
                generation.listGenerationJobItems(tenantKey, requestId, null, null, null).getItems();
        if (items.size() != 1) {
            throw new DocumentGenerationException(
                    requestId, null, "generation request " + requestId + " has " + items.size() + " items, not one", null);
        }
        DocumentGenerationItemDto item = items.get(0);
        if (item.getDocumentId() == null) {
            throw new DocumentGenerationException(
                    requestId,
                    item.getStatus(),
                    "generation request " + requestId + " " + item.getStatus() + ": " + item.getErrorMessage(),
                    null);
        }
        return item.getDocumentId();
    }
}
