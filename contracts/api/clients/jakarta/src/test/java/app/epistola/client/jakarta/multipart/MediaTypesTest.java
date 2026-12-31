// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.multipart;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Shared source: {@code client-java} runs these tests too. */
class MediaTypesTest {

    /**
     * The JDK's own table is not enough: Java 17 has no entry for {@code .webp}, so relying on it
     * would upload a WebP image as {@code application/octet-stream} there and have the server reject
     * it as not an image, while the same code worked on a newer JDK.
     */
    @Test
    void the_media_type_of_every_uploadable_type_is_known_on_every_jdk() {
        Map.of(
                        "logo.png", "image/png",
                        "photo.jpg", "image/jpeg",
                        "photo.jpeg", "image/jpeg",
                        "mark.svg", "image/svg+xml",
                        "picture.webp", "image/webp",
                        "catalog.zip", "application/zip",
                        "LOGO.PNG", "image/png")
                .forEach((fileName, mediaType) -> assertEquals(mediaType, MediaTypes.of(fileName), fileName));
    }

    @Test
    void an_unknown_extension_falls_back_to_octet_stream() {
        assertEquals("application/octet-stream", MediaTypes.of("mystery.qqq"));
        assertEquals("application/octet-stream", MediaTypes.of("no-extension"));
    }
}
