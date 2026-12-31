// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.multipart;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The file of an upload: what it holds, and the name and media type it is sent under.
 *
 * <pre>{@code
 * images.uploadImage("acme-corp", "~", "acme-corp", "main", releaseId,
 *         FileUpload.of("logo.png", bytes), "Logo", null);
 * }</pre>
 */
public final class FileUpload {

    private final String fileName;
    private final String mediaType;
    private final byte[] bytes;
    private final Path path;

    private FileUpload(String fileName, String mediaType, byte[] bytes, Path path) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("fileName must not be blank");
        }
        if (mediaType == null || mediaType.isBlank()) {
            throw new IllegalArgumentException("mediaType must not be blank");
        }
        this.fileName = fileName;
        this.mediaType = mediaType;
        this.bytes = bytes;
        this.path = path;
    }

    /** Content in memory; its media type follows from the extension of {@code fileName}. */
    public static FileUpload of(String fileName, byte[] content) {
        return of(fileName, MediaTypes.of(fileName), content);
    }

    /** Content in memory, with the media type given. */
    public static FileUpload of(String fileName, String mediaType, byte[] content) {
        return new FileUpload(fileName, mediaType, content.clone(), null);
    }

    /** A file on disk, read when the request is sent, under its own name. */
    public static FileUpload of(Path file) {
        String fileName = file.getFileName().toString();
        return new FileUpload(fileName, MediaTypes.of(fileName), null, file);
    }

    /** A file on disk, read when the request is sent, under its own name. */
    public static FileUpload of(File file) {
        return of(file.toPath());
    }

    public String getFileName() {
        return fileName;
    }

    public String getMediaType() {
        return mediaType;
    }

    BodyPublisher content() {
        if (bytes != null) {
            return BodyPublishers.ofByteArray(bytes);
        }
        if (!Files.isRegularFile(path)) {
            throw new UncheckedIOException(new FileNotFoundException(path.toString()));
        }
        try {
            return BodyPublishers.ofFile(path);
        } catch (FileNotFoundException e) {
            throw new UncheckedIOException(e);
        }
    }
}
