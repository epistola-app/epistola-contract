// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.multipart;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.StubServer;
import app.epistola.client.java.api.ImagesApi;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublisher;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MultipartFormTest {

    @TempDir
    Path directory;

    private static byte[] body(MultipartForm form) {
        BodyPublisher publisher = form.bodyPublisher();
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        CompletableFuture<byte[]> done = new CompletableFuture<>();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                while (buffer.hasRemaining()) {
                    received.write(buffer.get());
                }
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(received.toByteArray());
            }
        });
        byte[] body = done.join();
        assertEquals(publisher.contentLength(), body.length, "the length is announced before the body is sent");
        return body;
    }

    private static String boundary(MultipartForm form) {
        return form.contentType().substring("multipart/form-data; boundary=".length());
    }

    @Test
    void a_form_is_written_as_the_standard_has_it() {
        MultipartForm form = MultipartForm.create()
                .file("file", FileUpload.of("logo.png", new byte[] {'P', 'N', 'G'}))
                .field("name", "Caf\u00e9")
                .field("mediaType", null);

        String boundary = boundary(form);
        assertEquals(
                "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"file\"; filename=\"logo.png\"\r\n"
                        + "Content-Type: image/png\r\n\r\n"
                        + "PNG\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"name\"\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                        + "Caf\u00e9\r\n"
                        + "--" + boundary + "--\r\n",
                new String(body(form), StandardCharsets.UTF_8));
    }

    @Test
    void a_file_on_disk_arrives_byte_for_byte() throws IOException {
        byte[] content = new byte[100_000];
        for (int i = 0; i < content.length; i++) {
            content[i] = (byte) (i * 31);
        }
        Path file = Files.write(directory.resolve("catalog.zip"), content);

        byte[] body = body(MultipartForm.create().file("file", FileUpload.of(file.toFile())));

        String text = new String(body, StandardCharsets.ISO_8859_1);
        int start = text.indexOf("\r\n\r\n") + 4;
        assertTrue(text.contains("filename=\"catalog.zip\"\r\nContent-Type: application/zip\r\n"));
        assertArrayEquals(content, java.util.Arrays.copyOfRange(body, start, start + content.length));
    }

    @Test
    void a_file_name_cannot_write_headers_of_its_own() {
        String body = new String(
                body(MultipartForm.create()
                        .file("file", FileUpload.of("a\"\r\nX-Injected: yes\r\n\r\n.png", new byte[0]))),
                StandardCharsets.UTF_8);

        assertFalse(body.contains("\r\nX-Injected"), body);
        assertTrue(body.contains("filename=\"a%22%0D%0AX-Injected: yes%0D%0A%0D%0A.png\""), body);
        assertThrows(
                IllegalArgumentException.class,
                () -> MultipartForm.create().file("file", FileUpload.of("a.png", "image/png\r\nX: y", new byte[0])));
    }

    @Test
    void a_file_that_is_not_there_says_so_before_anything_is_sent() {
        FileUpload missing = FileUpload.of(directory.resolve("missing.png"));
        assertThrows(UncheckedIOException.class, () -> MultipartForm.create().file("file", missing));
        assertThrows(IllegalArgumentException.class, () -> FileUpload.of(" ", new byte[0]));
    }

    @Test
    void the_generated_upload_sends_the_form() {
        try (StubServer stub = StubServer.start(request -> StubServer.StubResponse.of(
                201, "application/vnd.epistola.v2+json", "{\"key\":\"logo\"}"))) {
            EpistolaClient.builder().baseUri(stub.baseUri()).build().api(ImagesApi::new).uploadImage(
                    "acme-corp", "~", "acme-corp", "main", "draft-1",
                    FileUpload.of("logo.svg", "<svg/>".getBytes(StandardCharsets.UTF_8)), "Logo", null);

            StubServer.RecordedRequest request = stub.onlyRequest();
            assertTrue(request.header("Content-Type").startsWith("multipart/form-data; boundary="));
            assertEquals(
                    request.body().getBytes(StandardCharsets.UTF_8).length,
                    Integer.parseInt(request.header("Content-Length")),
                    "not chunked");
            assertTrue(request.body().contains("Content-Type: image/svg+xml\r\n\r\n<svg/>\r\n"), request.body());
            assertFalse(request.body().contains("mediaType"), "an unset optional field is left out");
        }
    }
}
