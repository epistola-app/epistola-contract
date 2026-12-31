// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.api.GenerationApi;
import app.epistola.client.java.collect.GenerationCollectApi;
import app.epistola.client.java.model.CollectRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** What happens after a response has started, which the timeout of the JDK's HTTP client leaves out. */
class ResponseBodiesTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final Duration FOREVER = Duration.ofSeconds(10);

    @Test
    void a_document_that_stops_arriving_is_given_up_on() throws Exception {
        try (SlowServer server = new SlowServer(10, 3, Duration.ZERO)) {
            GenerationApi generation = server.client(TIMEOUT).api(GenerationApi::new);

            ApiException e = assertTimeoutPreemptively(
                    FOREVER,
                    () -> assertThrows(
                            ApiException.class, () -> generation.downloadDocument("acme-corp", UUID.randomUUID())));

            assertEquals(0, e.getCode(), "there is no usable response, so no status");
            assertTimedOut(e);
            assertTrue(server.hungUp.await(5, TimeUnit.SECONDS), "the connection is closed, not kept for a next request");
        }
    }

    @Test
    void collected_results_that_stop_arriving_are_given_up_on() throws Exception {
        try (SlowServer server = new SlowServer(10, 3, Duration.ZERO)) {
            GenerationCollectApi collect = server.client(TIMEOUT).api(GenerationCollectApi::new);

            IOException e = assertTimeoutPreemptively(FOREVER, () -> {
                try (InputStream body = collect.collectGenerationResults("acme-corp", "gzip", new CollectRequest()).body()) {
                    return assertThrows(IOException.class, body::readAllBytes);
                }
            });

            assertTimedOut(e);
        }
    }

    @Test
    void a_document_that_keeps_arriving_may_take_longer_than_the_timeout() throws Exception {
        try (SlowServer server = new SlowServer(10, 10, TIMEOUT.dividedBy(6))) {
            byte[] document =
                    server.client(TIMEOUT).api(GenerationApi::new).downloadDocument("acme-corp", UUID.randomUUID());

            assertEquals("part ".repeat(10), new String(document, StandardCharsets.UTF_8));
        }
    }

    @Test
    void a_caller_that_reads_slowly_is_not_timed_out_when_everything_is_there() throws Exception {
        try (SlowServer server = new SlowServer(10, 10, Duration.ZERO)) {
            GenerationCollectApi collect = server.client(TIMEOUT).api(GenerationCollectApi::new);
            try (InputStream body = collect.collectGenerationResults("acme-corp", "gzip", new CollectRequest()).body()) {
                assertEquals('p', body.read());
                Thread.sleep(TIMEOUT.multipliedBy(2).toMillis());
                assertEquals("part ".repeat(10).length() - 1, body.readAllBytes().length);
            }
        }
    }

    private static void assertTimedOut(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertInstanceOf(HttpTimeoutException.class, root);
        assertTrue(root.getMessage().contains("PT1S"), root.getMessage());
    }

    /** Promises a number of parts, sends some of them with a pause before each, and then stays silent. */
    private static final class SlowServer implements AutoCloseable {

        private final ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        private final CountDownLatch hungUp = new CountDownLatch(1);

        SlowServer(int promised, int sent, Duration pause) throws IOException {
            Thread thread = new Thread(() -> serve(promised, sent, pause), "slow-server");
            thread.setDaemon(true);
            thread.start();
        }

        EpistolaClient client(Duration readTimeout) {
            return EpistolaClient.builder()
                    .baseUri("http://127.0.0.1:" + socket.getLocalPort() + "/api")
                    .readTimeout(readTimeout)
                    .build();
        }

        private void serve(int promised, int sent, Duration pause) {
            try (Socket connection = socket.accept()) {
                InputStream in = connection.getInputStream();
                in.read(new byte[8192]);
                OutputStream out = connection.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/pdf\r\nContent-Length: "
                                + "part ".length() * promised + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                for (int i = 0; i < sent; i++) {
                    Thread.sleep(pause.toMillis());
                    out.write("part ".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
                while (in.read() >= 0) {
                    // What is left of the request.
                }
                hungUp.countDown();
            } catch (IOException e) {
                hungUp.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
