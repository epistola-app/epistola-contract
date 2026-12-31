// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.api.SystemApi;
import app.epistola.client.java.auth.JwtSigner;
import app.epistola.client.java.identity.ClientIdentity;
import app.epistola.client.java.model.PingRequest;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The connection itself: what every request carries, and what the builder accepts. */
class EpistolaClientTest {

    private static final String JSON = "application/vnd.epistola.v2+json";

    private static StubServer pong() {
        return StubServer.start(request -> StubServer.StubResponse.of(200, JSON, "{}"));
    }

    private static EpistolaClient.Builder client(StubServer stub) {
        return EpistolaClient.builder().baseUri(stub.baseUri());
    }

    private static StubServer.RecordedRequest ping(EpistolaClient epistola, StubServer stub) {
        epistola.api(SystemApi::new).ping(new PingRequest());
        return stub.requests().get(stub.requests().size() - 1);
    }

    @Test
    void every_request_says_who_sends_it() {
        try (StubServer stub = pong()) {
            StubServer.RecordedRequest request = ping(
                    client(stub)
                            .identity(ClientIdentity.builder().nodeId("pod-1").product("my-app", "1.0.0").build())
                            .build(),
                    stub);

            assertEquals(
                    "epistola-contract/" + ClientIdentity.contractVersion() + " my-app/1.0.0",
                    request.header("User-Agent"));
            assertEquals("pod-1", request.header("X-EP-Node-Id"));
            assertNull(request.header("Authorization"));
        }
    }

    @Test
    void a_client_without_an_identity_of_its_own_still_sends_the_mandatory_headers() {
        try (StubServer stub = pong()) {
            StubServer.RecordedRequest request = ping(client(stub).build(), stub);

            assertEquals("epistola-contract/" + ClientIdentity.contractVersion(), request.header("User-Agent"));
            assertTrue(!request.header("X-EP-Node-Id").isBlank());
        }
    }

    @Test
    void an_api_key_is_sent_as_the_contract_writes_it() {
        try (StubServer stub = pong()) {
            assertEquals(
                    "ApiKey epk_test",
                    ping(client(stub).apiKey(" epk_test ").build(), stub).header("Authorization"));
        }
    }

    @Test
    void each_request_gets_a_token_of_its_own() throws NoSuchAlgorithmException {
        KeyPairGenerator keys = KeyPairGenerator.getInstance("EC");
        keys.initialize(256);
        JwtSigner signer = JwtSigner.builder()
                .consumerId("invoice-service")
                .privateKey(keys.generateKeyPair().getPrivate())
                .build();

        try (StubServer stub = pong()) {
            EpistolaClient epistola = client(stub).jwtSigner(signer).build();
            Set<String> tokens = new HashSet<>();
            for (int i = 0; i < 3; i++) {
                String authorization = ping(epistola, stub).header("Authorization");
                assertTrue(authorization.startsWith("Bearer "), authorization);
                tokens.add(authorization);
            }
            assertEquals(3, tokens.size());
        }
    }

    @Test
    void an_interceptor_has_the_last_word() {
        try (StubServer stub = pong()) {
            StubServer.RecordedRequest request = ping(
                    client(stub)
                            .apiKey("epk_test")
                            .requestInterceptor(builder -> builder
                                    .setHeader("Authorization", "Bearer from-elsewhere")
                                    .setHeader("traceparent", "00-1"))
                            .build(),
                    stub);

            assertEquals("Bearer from-elsewhere", request.header("Authorization"));
            assertEquals("00-1", request.header("traceparent"));
        }
    }

    @Test
    void a_trailing_slash_on_the_base_uri_does_not_reach_the_path() {
        try (StubServer stub = pong()) {
            EpistolaClient epistola = EpistolaClient.builder().baseUri(stub.baseUri() + "/").build();
            assertEquals("/api/ping", ping(epistola, stub).path());
        }
    }

    @Test
    void a_plain_http_request_does_not_ask_for_http_2() {
        try (StubServer stub = pong()) {
            StubServer.RecordedRequest request = ping(client(stub).build(), stub);
            assertNull(request.header("Upgrade"));
            assertNull(request.header("HTTP2-Settings"));
        }
    }

    @Test
    void every_api_uses_the_one_http_client() {
        HttpClient mine = HttpClient.newHttpClient();
        EpistolaClient withMine =
                EpistolaClient.builder().baseUri("https://epistola.example.com/api").httpClient(mine).build();
        assertSame(mine, withMine.apiClient().getHttpClient());

        EpistolaClient withDefault = EpistolaClient.builder().baseUri("https://epistola.example.com/api").build();
        assertSame(withDefault.apiClient().getHttpClient(), withDefault.apiClient().getHttpClient());
        assertNotSame(withDefault.apiClient(), withDefault.apiClient(), "settings are not shared between APIs");
    }

    @Test
    void a_server_that_does_not_answer_is_given_up_on() {
        try (StubServer stub = StubServer.start(request -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return StubServer.StubResponse.of(200, JSON, "{}");
        })) {
            SystemApi system = client(stub).readTimeout(Duration.ofMillis(100)).build().api(SystemApi::new);
            ApiException e = assertThrows(ApiException.class, () -> system.ping(new PingRequest()));
            assertInstanceOf(HttpTimeoutException.class, e.getCause());
            assertEquals(0, e.getCode(), "there was no response, so no status");
        }
    }

    @Test
    void what_cannot_work_is_refused_when_building() {
        EpistolaClient.Builder builder = EpistolaClient.builder();
        assertThrows(IllegalStateException.class, builder::build);
        for (String notAnApi : List.of("epistola.example.com/api", "ftp://epistola.example.com/api", "/api")) {
            assertThrows(IllegalArgumentException.class, () -> builder.baseUri(notAnApi), notAnApi);
        }
        assertThrows(IllegalArgumentException.class, () -> builder.identity(null));
        assertThrows(IllegalArgumentException.class, () -> builder.apiKey(" "));

        builder.baseUri("https://epistola.example.com/api");
        assertThrows(
                IllegalStateException.class,
                () -> builder.httpClient(HttpClient.newHttpClient()).connectTimeout(Duration.ofSeconds(1)).build());
    }
}
