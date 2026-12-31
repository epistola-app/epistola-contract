// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.auth;

import java.net.http.HttpRequest;
import java.util.function.Consumer;

/**
 * Static API-key authentication.
 *
 * <p>The key is sent as {@code Authorization: ApiKey <key>}.
 *
 * <p>Some Epistola Suite deployments disable API-key authentication entirely; that surfaces as a
 * {@code ProblemDetailException} whose {@code typeSlug} is
 * {@code KnownProblemSlugs.API_KEY_AUTH_DISABLED}.
 */
public final class ApiKeyAuth {

    private final String apiKey;

    private ApiKeyAuth(String apiKey) {
        this.apiKey = apiKey;
    }

    public static ApiKeyAuth of(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("apiKey must not be blank");
        }
        return new ApiKeyAuth(apiKey.trim());
    }

    /** Sets {@code Authorization: ApiKey <key>} on a request. */
    public Consumer<HttpRequest.Builder> interceptor() {
        return request -> request.setHeader("Authorization", "ApiKey " + apiKey);
    }
}
