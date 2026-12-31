// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.multipart;

import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A {@code multipart/form-data} request body on the JDK's own HTTP client, which has none.
 *
 * <p>The generated upload operations build one from their arguments; there is normally no reason to
 * use it directly. A {@code null} value is left out, so an optional field the caller did not set is
 * absent from the body rather than sent empty or as the text {@code "null"}. The length is known up
 * front and a file is streamed from disk, so an upload is neither chunked nor held in memory.
 */
public final class MultipartForm {

    private final String boundary = "epistola-" + UUID.randomUUID();
    private final List<BodyPublisher> parts = new ArrayList<>();

    /** A new, empty form. */
    public static MultipartForm create() {
        return new MultipartForm();
    }

    /** Adds a file part. A null file adds nothing. */
    public MultipartForm file(String name, FileUpload file) {
        if (file != null) {
            add("; name=\"" + quoted(name) + "\"; filename=\"" + quoted(file.getFileName()) + "\"",
                    file.getMediaType(),
                    file.content());
        }
        return this;
    }

    /** Adds a text field carrying {@code value.toString()}. A null value adds nothing. */
    public MultipartForm field(String name, Object value) {
        if (value != null) {
            add("; name=\"" + quoted(name) + "\"", "text/plain; charset=UTF-8", text(value.toString()));
        }
        return this;
    }

    /** The {@code Content-Type} of the request, naming the boundary between the parts. */
    public String contentType() {
        return "multipart/form-data; boundary=" + boundary;
    }

    /** The request body. */
    public BodyPublisher bodyPublisher() {
        List<BodyPublisher> body = new ArrayList<>(parts);
        body.add(text("--" + boundary + "--\r\n"));
        return BodyPublishers.concat(body.toArray(new BodyPublisher[0]));
    }

    private void add(String disposition, String mediaType, BodyPublisher content) {
        parts.add(text("--" + boundary + "\r\n"
                + "Content-Disposition: form-data" + disposition + "\r\n"
                + "Content-Type: " + singleLine(mediaType) + "\r\n\r\n"));
        parts.add(content);
        parts.add(text("\r\n"));
    }

    /**
     * A name inside the quotes of a header, escaped as browsers do (the WHATWG form encoding), so that
     * a name cannot end the quotes or the header.
     */
    private static String quoted(String name) {
        return name.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
    }

    private static String singleLine(String mediaType) {
        if (mediaType.indexOf('\r') >= 0 || mediaType.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("a media type must not contain a line break");
        }
        return mediaType;
    }

    private static BodyPublisher text(String text) {
        return BodyPublishers.ofString(text, StandardCharsets.UTF_8);
    }

    private MultipartForm() {
    }
}
