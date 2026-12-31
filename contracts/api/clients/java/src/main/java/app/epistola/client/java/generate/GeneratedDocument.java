// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.generate;

import java.util.UUID;

/**
 * A document {@link DocumentGenerator} waited for.
 *
 * @param requestId  the generation job it came from
 * @param documentId the document, which Epistola keeps until it is deleted or expires; to download it
 *                   again, or delete it once stored elsewhere
 * @param content    the PDF
 */
public record GeneratedDocument(UUID requestId, UUID documentId, byte[] content) {
}
