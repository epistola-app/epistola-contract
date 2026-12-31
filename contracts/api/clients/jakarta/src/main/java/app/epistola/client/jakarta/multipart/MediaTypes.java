// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.multipart;

import java.net.URLConnection;
import java.util.Locale;
import java.util.Map;

/** The media type an uploaded file declares, from its name. */
// Shared source: client-java compiles this file too, under its own package.
final class MediaTypes {

    /**
     * Media types for the file extensions the contract's upload operations accept, so that what the
     * client declares does not depend on the JDK it runs on.
     *
     * <p>{@link URLConnection#guessContentTypeFromName} is the obvious answer and is the fallback
     * below, but its table grew over time: Java 17 has no entry for {@code .webp}, so a WebP image
     * would upload as {@code application/octet-stream} there and be rejected as not an image, while
     * the same code on Java 21 uploaded it correctly.
     */
    private static final Map<String, String> CONTRACT_MEDIA_TYPES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "svg", "image/svg+xml",
            "webp", "image/webp",
            "zip", "application/zip");

    private static final String FALLBACK_MEDIA_TYPE = "application/octet-stream";

    /** The media type a filename implies, falling back to {@code application/octet-stream}. */
    static String of(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String extension = dot == -1 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        String declared = CONTRACT_MEDIA_TYPES.get(extension);
        if (declared != null) {
            return declared;
        }
        String guessed = URLConnection.guessContentTypeFromName(fileName);
        return guessed != null ? guessed : FALLBACK_MEDIA_TYPE;
    }

    private MediaTypes() {
    }
}
