// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.collect;

import app.epistola.client.jakarta.EpistolaJson;
import app.epistola.client.jakarta.EpistolaRestClients;
import app.epistola.client.jakarta.StubServer;
import jakarta.json.Json;
import jakarta.json.JsonReader;
import java.io.StringReader;

/**
 * What {@link ResultCollectorTest} needs from this client's own HTTP and JSON stack. The test itself
 * is shared with {@code client-java}, which has a class of this name on its own stack.
 */
final class CollectorClient {

    static GenerationCollectApi collectApi(StubServer stub) {
        return EpistolaRestClients.builder().baseUri(stub.baseUri()).build().api(GenerationCollectApi.class);
    }

    /** A request as this client writes it to the wire. */
    static String write(Object request) {
        return EpistolaJson.jsonb().toJson(request);
    }

    /** JSON text as a value that is equal to another when their content is, numbers digit for digit. */
    static Object parse(String json) {
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            return reader.readValue();
        }
    }

    private CollectorClient() {
    }
}
