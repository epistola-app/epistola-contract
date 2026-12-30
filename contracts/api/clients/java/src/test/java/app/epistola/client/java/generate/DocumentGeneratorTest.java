// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.generate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.ApiException;
import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.StubServer;
import app.epistola.client.java.StubServer.StubResponse;
import app.epistola.client.java.api.GenerationApi;
import app.epistola.client.java.error.ProblemDetailException;
import app.epistola.client.java.model.GenerateDocumentRequest;
import app.epistola.client.java.model.GenerationItemStatus;
import app.epistola.client.java.model.InteractiveGenerationRequest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DocumentGeneratorTest {

    private static final String JSON = "application/vnd.epistola.v2+json";
    private static final UUID JOB = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID DOCUMENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final byte[] PDF = {'%', 'P', 'D', 'F', (byte) 0xe2, (byte) 0xff, 0};

    private final GenerateDocumentRequest request =
            new GenerateDocumentRequest().namespace("acme-corp").catalogKey("default").templateKey("invoice").data(Map.of());

    /** Epistola, answering each question about the job with the next of {@code statuses}; the last one stays. */
    private static StubServer epistola(String item, StubResponse... statuses) {
        Deque<StubResponse> remaining = new ArrayDeque<>(List.of(statuses));
        return StubServer.start(request -> {
            String path = request.path();
            if (path.endsWith("/documents/generate")) {
                return StubResponse.of(202, JSON, "{\"requestId\":\"" + JOB + "\",\"status\":\"pending\"}");
            }
            if (path.endsWith("/jobs/" + JOB)) {
                return remaining.size() > 1 ? remaining.poll() : remaining.peek();
            }
            if (path.endsWith("/items")) {
                return StubResponse.of(200, JSON, "{\"items\":[" + item + "]}");
            }
            return StubResponse.of(200, "application/pdf", PDF);
        });
    }

    private static StubResponse status(String status) {
        return StubResponse.of(200, JSON, "{\"requestId\":\"" + JOB + "\",\"status\":\"" + status + "\"}");
    }

    private static final String DONE = "{\"status\":\"completed\",\"documentId\":\"" + DOCUMENT + "\"}";

    private static DocumentGenerator generator(StubServer stub, Duration timeout) {
        return new DocumentGenerator(
                EpistolaClient.builder().baseUri(stub.baseUri()).build().api(GenerationApi::new), timeout);
    }

    private DocumentGenerationException failure(StubServer stub, Duration timeout) {
        DocumentGenerationException e = assertThrows(
                DocumentGenerationException.class, () -> generator(stub, timeout).generate("acme-corp", request));
        assertEquals(JOB, e.getRequestId(), "without it nobody can look the request up");
        return e;
    }

    @Test
    void waits_until_the_document_is_there() {
        // `paused` stands for a status added after this client was built: not an end, so it waits on.
        try (StubServer stub = epistola(DONE, status("pending"), status("paused"), status("completed"))) {
            GeneratedDocument document = generator(stub, Duration.ofSeconds(20)).generate("acme-corp", request);

            assertArrayEquals(PDF, document.content());
            assertEquals(DOCUMENT, document.documentId());
            assertEquals(JOB, document.requestId());
            assertEquals(6, stub.requests().size(), "one submission, three questions, the item, the document");
        }
    }

    @Test
    void a_server_that_is_away_for_a_moment_does_not_lose_the_document() {
        try (StubServer stub = epistola(DONE, StubResponse.of(503, "text/plain", "restarting"), status("completed"))) {
            assertArrayEquals(PDF, generator(stub, Duration.ofSeconds(20)).generate("acme-corp", request).content());
        }
    }

    @Test
    void a_document_that_could_not_be_rendered_says_why() {
        try (StubServer stub = epistola(
                "{\"status\":\"failed\",\"errorMessage\":\"no such font\"}", status("completed"))) {
            DocumentGenerationException e = failure(stub, Duration.ofSeconds(20));
            assertEquals(GenerationItemStatus.FAILED, e.getStatus());
            assertTrue(e.getMessage().contains("no such font"), e.getMessage());
        }
    }

    @Test
    void a_job_that_failed_or_was_cancelled_ends_the_wait() {
        try (StubServer stub = epistola(DONE, status("failed"))) {
            assertEquals(GenerationItemStatus.FAILED, failure(stub, Duration.ofSeconds(20)).getStatus());
        }
        try (StubServer stub = epistola(DONE, status("cancelled"))) {
            assertEquals(GenerationItemStatus.CANCELLED, failure(stub, Duration.ofSeconds(20)).getStatus());
        }
    }

    @Test
    void a_document_that_takes_too_long_may_still_come() {
        try (StubServer stub = epistola(DONE, status("in-progress"))) {
            assertNull(failure(stub, Duration.ofMillis(400)).getStatus());
        }
    }

    @Test
    void a_problem_after_the_submission_still_names_the_request() {
        try (StubServer stub = epistola(DONE, StubResponse.of(
                404,
                "application/problem+json",
                "{\"type\":\"https://epistola.app/errors/not-found\",\"title\":\"Not Found\",\"status\":404}"))) {
            assertInstanceOf(ProblemDetailException.class, failure(stub, Duration.ofSeconds(20)).getCause());
        }
    }

    @Test
    void a_refused_request_is_refused_as_by_the_api_itself() {
        try (StubServer stub = StubServer.start(served -> StubResponse.of(401, "text/plain", "no"))) {
            ApiException e = assertThrows(
                    ApiException.class,
                    () -> generator(stub, Duration.ofSeconds(20)).generate("acme-corp", request));
            assertEquals(401, e.getCode());
            assertEquals(1, stub.requests().size());
        }
    }

    @Test
    void an_interrupted_wait_stops_and_stays_interrupted() {
        try (StubServer stub = epistola(DONE, status("in-progress"))) {
            Thread test = Thread.currentThread();
            Thread interrupter = new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    return;
                }
                test.interrupt();
            });
            interrupter.start();
            failure(stub, Duration.ofSeconds(20));
            assertTrue(Thread.interrupted(), "the interrupt is the caller's to see");
        }
    }

    @Test
    void a_request_that_waits_for_a_person_is_not_waited_for() {
        try (StubServer stub = epistola(DONE, status("awaiting-input"))) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> generator(stub, Duration.ofSeconds(1))
                            .generate("acme-corp", request.interactive(new InteractiveGenerationRequest())));
            assertTrue(stub.requests().isEmpty());
        }
    }
}
