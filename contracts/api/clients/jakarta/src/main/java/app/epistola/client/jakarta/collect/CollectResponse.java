// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.collect;

import app.epistola.client.jakarta.EpistolaJson;
import app.epistola.client.jakarta.model.CollectRequest;
import app.epistola.protocol.Compression;
import jakarta.ws.rs.core.Response;
import java.io.InputStream;

/**
 * One open answer from {@code /generation/collect}, and how this client reads a line of it.
 *
 * <p>Everything {@link ResultCollector} needs from JAX-RS and JSON-B, and the only part of result
 * collection that is this client's own: {@code client-java} compiles the same
 * {@code ResultCollector} against a {@code CollectResponse} on the JDK's HTTP client and Jackson.
 */
final class CollectResponse implements AutoCloseable {

    private final Response response;

    private CollectResponse(Response response) {
        this.response = response;
    }

    /** Sends the request, asking for any compression this JVM can decode. */
    static CollectResponse request(GenerationCollectApi collectApi, String tenantKey, CollectRequest request) {
        return new CollectResponse(
                collectApi.collectGenerationResults(tenantKey, Compression.acceptEncoding(), request));
    }

    /** The body as it arrives, still compressed; {@code null} when there is none. */
    InputStream body() {
        return response.readEntity(InputStream.class);
    }

    static <T> T readLine(String line, Class<T> type) {
        return EpistolaJson.jsonb().fromJson(line, type);
    }

    @Override
    public void close() {
        response.close();
    }
}
