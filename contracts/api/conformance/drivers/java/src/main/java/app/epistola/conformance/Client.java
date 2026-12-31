// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.conformance;

import app.epistola.client.java.ApiClient;
import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.EpistolaJson;
import app.epistola.client.java.auth.JwtSigner;
import app.epistola.client.java.identity.ClientIdentity;
import app.epistola.client.java.multipart.FileUpload;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;

/** What the shared {@code Driver} needs that {@code client-java} has its own way for. */
final class Client {

    private final EpistolaClient client;

    private Client(EpistolaClient client) {
        this.client = client;
    }

    static Client connect(String baseUri, ClientIdentity identity, String apiKey, JwtSigner jwtSigner) {
        EpistolaClient.Builder builder = EpistolaClient.builder().baseUri(baseUri).identity(identity);
        if (apiKey != null) {
            builder.apiKey(apiKey);
        }
        if (jwtSigner != null) {
            builder.jwtSigner(jwtSigner);
        }
        return new Client(builder.build());
    }

    /** {@code client.api(TemplatesApi::new)}, for the class the driver names. */
    <T> T api(Class<T> type) {
        return client.api(apiClient -> {
            try {
                return type.getConstructor(ApiClient.class).newInstance(apiClient);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** Template data as a caller holds it: a map. */
    static Object data(JsonObject data) {
        return read(data, Map.class);
    }

    /** A JSON value from the scenario, bound as the client binds a response. */
    static <T> T read(JsonValue value, Class<T> type) {
        try {
            return EpistolaJson.objectMapper().readValue(value.toString(), type);
        } catch (IOException e) {
            throw new UncheckedIOException("could not read " + value, e);
        }
    }

    static FileUpload upload(Path file) {
        return FileUpload.of(file);
    }

    static byte[] bytes(byte[] downloaded) {
        return downloaded;
    }
}
