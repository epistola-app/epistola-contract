// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.collect;

import app.epistola.client.java.ApiClient;
import app.epistola.client.java.ApiException;
import app.epistola.client.java.ContractMediaTypes;
import app.epistola.client.java.ResponseBodies;
import app.epistola.client.java.error.ApiExceptions;
import app.epistola.client.java.model.CollectRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;

/**
 * The {@code /generation/collect} endpoint, answering with the response as it streams in.
 *
 * <p>Hand-written alongside the generated {@code GenerationApi}, whose
 * {@code collectGenerationResults} returns a {@code String} — that is, the whole batch in memory.
 * Collection is the production path for asynchronous generation and a batch is unbounded, so
 * {@link ResultCollector} reads the NDJSON response one line at a time instead.
 *
 * <p>Made as the generated APIs are: {@code epistola.api(GenerationCollectApi::new)}.
 */
public final class GenerationCollectApi {

    private final ApiClient apiClient;
    private final HttpClient httpClient;

    public GenerationCollectApi(ApiClient apiClient) {
        this.apiClient = apiClient;
        this.httpClient = apiClient.getHttpClient();
    }

    /**
     * Collects completed and failed generation results as a (possibly compressed) NDJSON stream.
     * Close the body when done with it.
     *
     * @param tenantKey      the tenant to collect for
     * @param acceptEncoding the compression the caller can decode, e.g. {@code "lz4, zstd, gzip"}
     * @param collectRequest the acknowledgement cursor and batch limit
     */
    public HttpResponse<InputStream> collectGenerationResults(
            String tenantKey, String acceptEncoding, CollectRequest collectRequest) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                        apiClient.getBaseUri() + "/tenants/" + ApiClient.urlEncode(tenantKey) + "/generation/collect"))
                .header("Accept", ContractMediaTypes.VENDOR_NDJSON + ", application/problem+json")
                .header("Accept-Encoding", acceptEncoding)
                .header("Content-Type", ContractMediaTypes.VENDOR_JSON)
                .POST(BodyPublishers.ofByteArray(write(collectRequest)));
        if (apiClient.getReadTimeout() != null) {
            request.timeout(apiClient.getReadTimeout());
        }
        if (apiClient.getRequestInterceptor() != null) {
            apiClient.getRequestInterceptor().accept(request);
        }

        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(request.build(), ResponseBodies.ofInputStream(apiClient.getReadTimeout()));
        } catch (IOException e) {
            throw new ApiException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(e);
        }
        if (apiClient.getResponseInterceptor() != null) {
            apiClient.getResponseInterceptor().accept(response);
        }
        if (response.statusCode() / 100 != 2) {
            throw ApiExceptions.from("collectGenerationResults", response);
        }
        return response;
    }

    private byte[] write(CollectRequest collectRequest) {
        try {
            return apiClient.getObjectMapper().writeValueAsBytes(collectRequest);
        } catch (JsonProcessingException e) {
            throw new ApiException(e);
        }
    }
}
