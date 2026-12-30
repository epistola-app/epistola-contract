// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.collect;

import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.EpistolaJson;
import app.epistola.client.java.StubServer;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * What the shared {@code ResultCollectorTest} needs from this client's own HTTP and JSON stack.
 */
final class CollectorClient {

    static GenerationCollectApi collectApi(StubServer stub) {
        return EpistolaClient.builder().baseUri(stub.baseUri()).build().api(GenerationCollectApi::new);
    }

    /** A request as this client writes it to the wire. */
    static String write(Object request) {
        try {
            return EpistolaJson.objectMapper().writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** JSON text as a value that is equal to another when their content is, numbers digit for digit. */
    static Object parse(String json) {
        try {
            return EpistolaJson.objectMapper().readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private CollectorClient() {
    }
}
