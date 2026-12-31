// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import app.epistola.client.java.ApiException;
import app.epistola.client.java.ApiResponse;
import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.EpistolaJson;
import app.epistola.client.java.StubServer;
import app.epistola.client.java.StubServer.StubResponse;
import app.epistola.client.java.error.KnownProblemSlugs;
import app.epistola.client.java.error.ProblemDetailException;
import app.epistola.client.java.model.CreateTenantRequest;
import app.epistola.client.java.model.TenantDto;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

/**
 * The rewrites the build applies to the generated operations, each over the wire. The build fails
 * when one no longer matches the generator's output; these say what each is for.
 */
class GeneratedApiTest {

    private static final String JSON = "application/vnd.epistola.v2+json";
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static <T, R> R call(
            StubServer stub, Function<app.epistola.client.java.ApiClient, T> api, Function<T, R> operation) {
        return operation.apply(EpistolaClient.builder().baseUri(stub.baseUri()).build().api(api));
    }

    @Test
    void text_is_utf_8_whatever_the_platform_uses() throws IOException {
        // tasks.test starts the JVM with another charset; without that this proves nothing.
        assertNotEquals(StandardCharsets.UTF_8, Charset.defaultCharset());

        try (StubServer stub = StubServer.start(
                request -> StubResponse.of(201, JSON, "{\"key\":\"acme\",\"name\":\"Caf\u00e9 \u20ac \ud83d\udcc4\"}"))) {
            TenantDto tenant = call(stub, TenantsApi::new, api -> api.createTenant(
                    new CreateTenantRequest().key("acme").name("Caf\u00e9 \u20ac \ud83d\udcc4")));

            assertEquals("Caf\u00e9 \u20ac \ud83d\udcc4", tenant.getName());
            // Read as JSON: Jackson may write a character beyond the first 65536 as an escape.
            assertEquals(
                    "Caf\u00e9 \u20ac \ud83d\udcc4",
                    EpistolaJson.objectMapper().readTree(stub.onlyRequest().body()).get("name").textValue());
        }
    }

    @Test
    void an_error_in_another_language_is_utf_8_too() {
        try (StubServer stub = StubServer.start(request -> StubResponse.of(
                404,
                "application/problem+json",
                "{\"type\":\"https://epistola.app/errors/not-found\",\"title\":\"Niet gevonden\","
                        + "\"status\":404,\"detail\":\"Geen cli\u00ebnt\"}"))) {
            ProblemDetailException e = assertThrows(
                    ProblemDetailException.class, () -> call(stub, TenantsApi::new, api -> api.getTenant("acme")));

            assertEquals(KnownProblemSlugs.NOT_FOUND, e.getTypeSlug());
            assertEquals("404 Niet gevonden: Geen cli\u00ebnt", e.getMessage());
            assertEquals(404, e.getCode());
            assertEquals(404, e.getStatusCode());
        }
    }

    @Test
    void an_error_that_is_no_problem_document_keeps_its_status_and_body() {
        for (String contentType : new String[] {"text/html", "application/problem+json"}) {
            try (StubServer stub = StubServer.start(request -> StubResponse.of(502, contentType, "<h1>Bad gateway</h1>"))) {
                ApiException e = assertThrows(
                        ApiException.class, () -> call(stub, TenantsApi::new, api -> api.getTenant("acme")));

                assertFalse(e instanceof ProblemDetailException, contentType);
                assertEquals(502, e.getCode());
                assertEquals("<h1>Bad gateway</h1>", e.getResponseBody());
                assertEquals("getTenant call failed with: 502 - <h1>Bad gateway</h1>", e.getMessage());
            }
        }
    }

    @Test
    void a_download_is_the_bytes_the_server_sent() {
        byte[] pdf = new byte[256];
        for (int i = 0; i < pdf.length; i++) {
            pdf[i] = (byte) i;
        }
        // The file name is the server's to choose, and must not decide where anything is written.
        try (StubServer stub = StubServer.start(request -> StubResponse.of(200, "application/pdf", pdf)
                .header("Content-Disposition", "attachment; filename=\"../../outside.pdf\""))) {
            assertArrayEquals(
                    pdf, call(stub, GenerationApi::new, api -> api.downloadDocument("acme-corp", ID)));
            assertEquals("application/pdf, application/problem+json", stub.onlyRequest().header("Accept"));
        }
    }

    @Test
    void a_compressed_answer_is_read_as_what_it_holds() throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write("{\"key\":\"acme\",\"name\":\"Acme\"}".getBytes(StandardCharsets.UTF_8));
        }
        try (StubServer stub = StubServer.start(
                request -> StubResponse.of(200, JSON, compressed.toByteArray()).contentEncoding("gzip"))) {
            assertEquals("Acme", call(stub, TenantsApi::new, api -> api.getTenant("acme")).getName());
        }
    }

    @Test
    void the_collected_results_come_back_as_the_lines_they_are() {
        String lines = "{\"sequence\":1}\n{\"_meta\":true,\"hasMore\":false}\n";
        try (StubServer stub = StubServer.start(
                request -> StubResponse.of(200, "application/vnd.epistola.v2+ndjson", lines))) {
            assertEquals(
                    lines,
                    call(stub, GenerationApi::new, api -> api.collectGenerationResults("acme-corp", null, null)));
        }
    }

    @Test
    void the_headers_of_a_response_are_found_whatever_their_case() {
        try (StubServer stub = StubServer.start(
                request -> StubResponse.of(200, JSON, "{\"key\":\"acme\"}").header("ETag", "\"7\""))) {
            ApiResponse<TenantDto> response =
                    call(stub, TenantsApi::new, api -> api.getTenantWithHttpInfo("acme"));

            assertEquals("acme", response.getData().getKey());
            assertEquals(java.util.List.of("\"7\""), response.getHeaders().get("ETag"));
            assertEquals(java.util.List.of("\"7\""), response.getHeaders().get("etag"));
        }
    }
}
