// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.generate;

import app.epistola.client.java.model.GenerationItemStatus;
import java.util.UUID;

/**
 * No document came out of a request Epistola had accepted: it could not be rendered, it was
 * cancelled, or it was not ready in time.
 *
 * <p>The request has been made, so sending it again may make a second document. Look the first one up
 * with {@link #getRequestId()}.
 */
public class DocumentGenerationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final UUID requestId;
    private final GenerationItemStatus status;

    DocumentGenerationException(UUID requestId, GenerationItemStatus status, String message, Throwable cause) {
        super(message, cause);
        this.requestId = requestId;
        this.status = status;
    }

    /** The generation job, for {@code getGenerationJobStatus} and {@code cancelGenerationJob}. */
    public UUID getRequestId() {
        return requestId;
    }

    /**
     * How it ended ({@code FAILED}, {@code CANCELLED}), or {@code null} when it had not ended yet:
     * then the document may still come.
     */
    public GenerationItemStatus getStatus() {
        return status;
    }
}
