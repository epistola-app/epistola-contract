// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import app.epistola.client.java.auth.ApiKeyAuth;
import app.epistola.client.java.auth.JwtSigner;
import app.epistola.client.java.identity.ClientIdentity;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Where to start: one connection to Epistola, from which the generated APIs are made.
 *
 * <pre>{@code
 * EpistolaClient epistola = EpistolaClient.builder()
 *     .baseUri("https://epistola.example.com/api")
 *     .identity(ClientIdentity.builder().product("my-app", "1.0.0").build())
 *     .apiKey("epk_...")
 *     .build();
 *
 * TemplatesApi templates = epistola.api(TemplatesApi::new);
 * GenerationApi generation = epistola.api(GenerationApi::new);
 * }</pre>
 *
 * <p>Make one and keep it: it holds one {@link HttpClient}, with its connections and its thread, and
 * every API made from it uses that one. It is immutable and thread-safe, and so are the APIs.
 */
public final class EpistolaClient {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(60);

    private final String baseUri;
    private final HttpClient httpClient;
    private final Duration readTimeout;
    private final Consumer<HttpRequest.Builder> requestInterceptor;

    private EpistolaClient(Builder builder) {
        this.baseUri = withoutTrailingSlash(builder.baseUri);
        this.httpClient = builder.httpClient != null ? builder.httpClient : defaultHttpClient(builder);
        this.readTimeout = builder.readTimeout;
        Consumer<HttpRequest.Builder> interceptor = builder.identity.interceptor();
        if (builder.apiKeyAuth != null) {
            interceptor = interceptor.andThen(builder.apiKeyAuth.interceptor());
        }
        if (builder.jwtSigner != null) {
            interceptor = interceptor.andThen(builder.jwtSigner.interceptor());
        }
        if (builder.requestInterceptor != null) {
            interceptor = interceptor.andThen(builder.requestInterceptor);
        }
        this.requestInterceptor = interceptor;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Makes one of the generated APIs, or {@code GenerationCollectApi}, on this connection:
     * {@code epistola.api(TemplatesApi::new)}.
     */
    public <T> T api(Function<ApiClient, T> constructor) {
        return constructor.apply(apiClient());
    }

    /**
     * The settings the generated APIs take, for what {@link #api} does not cover, such as a response
     * interceptor. A new object each time, so changing it affects only the APIs made from it.
     */
    public ApiClient apiClient() {
        ApiClient apiClient = new SharedHttpClient(httpClient, baseUri);
        apiClient.setRequestInterceptor(requestInterceptor);
        apiClient.setReadTimeout(readTimeout);
        return apiClient;
    }

    /**
     * The generated class builds a new {@link HttpClient} for every API made from it, each with a
     * thread and connections of its own.
     */
    private static final class SharedHttpClient extends ApiClient {

        private final HttpClient httpClient;

        private SharedHttpClient(HttpClient httpClient, String baseUri) {
            super(HttpClient.newBuilder(), EpistolaJson.objectMapper(), baseUri);
            this.httpClient = httpClient;
        }

        @Override
        public HttpClient getHttpClient() {
            return httpClient;
        }
    }

    private static HttpClient defaultHttpClient(Builder builder) {
        HttpClient.Builder client = HttpClient.newBuilder()
                .connectTimeout(builder.connectTimeout != null ? builder.connectTimeout : DEFAULT_CONNECT_TIMEOUT);
        if ("http".equalsIgnoreCase(builder.baseUri.getScheme())) {
            // Without TLS the JDK asks for HTTP/2 with an Upgrade header on the request, which some
            // servers and proxies refuse. With TLS it is negotiated before the request.
            client.version(HttpClient.Version.HTTP_1_1);
        }
        return client.build();
    }

    private static String withoutTrailingSlash(URI baseUri) {
        String text = baseUri.toString();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    /** Builds an {@link EpistolaClient}. Only {@code baseUri} is required. */
    public static final class Builder {

        private URI baseUri;
        private ClientIdentity identity = ClientIdentity.builder().build();
        private ApiKeyAuth apiKeyAuth;
        private JwtSigner jwtSigner;
        private Consumer<HttpRequest.Builder> requestInterceptor;
        private HttpClient httpClient;
        private Duration connectTimeout;
        private Duration readTimeout = DEFAULT_READ_TIMEOUT;

        /** The API base URL, including the {@code /api} path segment. Required. */
        public Builder baseUri(URI baseUri) {
            if (baseUri == null || baseUri.getHost() == null
                    || !("http".equalsIgnoreCase(baseUri.getScheme()) || "https".equalsIgnoreCase(baseUri.getScheme()))) {
                throw new IllegalArgumentException("baseUri must be an absolute http or https URL: " + baseUri);
            }
            this.baseUri = baseUri;
            return this;
        }

        /** The API base URL, including the {@code /api} path segment. Required. */
        public Builder baseUri(String baseUri) {
            return baseUri(URI.create(baseUri));
        }

        /**
         * The {@code User-Agent} / {@code X-EP-Node-Id} identity. Defaults to
         * {@code epistola-contract/{version}} with the local hostname as the node ID — the headers
         * are mandatory, so there is no "no identity" option.
         */
        public Builder identity(ClientIdentity identity) {
            if (identity == null) {
                throw new IllegalArgumentException("identity must not be null");
            }
            this.identity = identity;
            return this;
        }

        /** Authenticate with a static tenant API key. Mutually exclusive with {@link #jwtSigner}. */
        public Builder apiKey(String apiKey) {
            this.apiKeyAuth = ApiKeyAuth.of(apiKey);
            return this;
        }

        /** Authenticate with self-signed JWTs. Mutually exclusive with {@link #apiKey}. */
        public Builder jwtSigner(JwtSigner jwtSigner) {
            this.jwtSigner = jwtSigner;
            return this;
        }

        /**
         * Changes every request just before it is sent, after the identity and authentication headers
         * are set: for another way to authenticate, or a tracing header. Use {@code setHeader}, which
         * replaces, rather than {@code header}, which adds.
         */
        public Builder requestInterceptor(Consumer<HttpRequest.Builder> requestInterceptor) {
            this.requestInterceptor = requestInterceptor;
            return this;
        }

        /**
         * The {@link HttpClient} to send with, for a proxy, a certificate, an executor, or one the
         * application shares. Its connect timeout is its own.
         */
        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /** How long to wait for a connection (default: 10 seconds). */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        /**
         * How long to wait for the server to start answering a request, and then for each next part of
         * the answer (default: 60 seconds). {@code null} waits forever.
         *
         * <p>From Java 26 on, the JDK counts the whole answer: there it is also the longest a document
         * may take to arrive.
         */
        public Builder readTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
            return this;
        }

        public EpistolaClient build() {
            if (baseUri == null) {
                throw new IllegalStateException("baseUri is required");
            }
            if (apiKeyAuth != null && jwtSigner != null) {
                throw new IllegalStateException("Configure either apiKey or jwtSigner, not both");
            }
            if (httpClient != null && connectTimeout != null) {
                throw new IllegalStateException("Set the connect timeout on the httpClient you pass");
            }
            return new EpistolaClient(this);
        }
    }
}
