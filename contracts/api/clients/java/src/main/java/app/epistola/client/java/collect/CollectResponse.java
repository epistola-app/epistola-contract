// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.collect;

import app.epistola.client.java.EpistolaJson;
import app.epistola.client.java.model.CollectRequest;
import app.epistola.protocol.Compression;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * One open answer from {@code /generation/collect}, and how this client reads a line of it.
 *
 * <p>Everything {@link ResultCollector} needs from HTTP and JSON, and the only part of result
 * collection that is this client's own: {@code ResultCollector} itself is compiled from
 * {@code client-jakarta}, which has a class of this name on JAX-RS and JSON-B.
 */
final class CollectResponse implements AutoCloseable {

    private final InputStream body;

    private CollectResponse(InputStream body) {
        this.body = body;
    }

    /** Sends the request, asking for any compression this JVM can decode. */
    static CollectResponse request(GenerationCollectApi collectApi, String tenantKey, CollectRequest request) {
        return new CollectResponse(
                collectApi.collectGenerationResults(tenantKey, Compression.acceptEncoding(), request).body());
    }

    /** The body as it arrives, still compressed; {@code null} when there is none. */
    InputStream body() {
        return body;
    }

    static <T> T readLine(String line, Class<T> type) {
        try {
            return EpistolaJson.objectMapper().readValue(line, type);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException("Failed to read a line of the collect response", e);
        }
    }

    /** Also when lines are left unread, after a handler threw: that ends the connection. */
    @Override
    public void close() {
        if (body != null) {
            try {
                body.close();
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to close the collect response", e);
            }
        }
    }
}
