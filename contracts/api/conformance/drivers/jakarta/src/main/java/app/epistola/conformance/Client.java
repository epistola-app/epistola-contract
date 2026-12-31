// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.conformance;

import app.epistola.client.jakarta.EpistolaRestClients;
import app.epistola.client.jakarta.auth.JwtSigner;
import app.epistola.client.jakarta.identity.ClientIdentity;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.json.bind.JsonbBuilder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** What the shared {@link Driver} needs that {@code client-jakarta} has its own way for. */
final class Client {

    private final EpistolaRestClients clients;

    private Client(EpistolaRestClients clients) {
        this.clients = clients;
    }

    static Client connect(String baseUri, ClientIdentity identity, String apiKey, JwtSigner jwtSigner) {
        EpistolaRestClients.Builder builder = EpistolaRestClients.builder().baseUri(baseUri).identity(identity);
        if (apiKey != null) {
            builder.apiKey(apiKey);
        }
        if (jwtSigner != null) {
            builder.jwtSigner(jwtSigner);
        }
        return new Client(builder.build());
    }

    <T> T api(Class<T> type) {
        return clients.api(type);
    }

    /** Template data as a Jakarta caller may well hold it: a JSON-P object, passed as it is. */
    static Object data(JsonObject data) {
        return data;
    }

    /** A JSON value from the scenario, bound as the client binds a response. */
    static <T> T read(JsonValue value, Class<T> type) {
        try (var jsonb = JsonbBuilder.create()) {
            return jsonb.fromJson(value.toString(), type);
        } catch (Exception e) {
            throw new IllegalStateException("could not read " + value, e);
        }
    }

    /** The generated upload takes a {@link File}, and names the part after it. */
    static File upload(Path file) {
        return file.toFile();
    }

    static byte[] bytes(File downloaded) throws IOException {
        return Files.readAllBytes(downloaded.toPath());
    }
}
