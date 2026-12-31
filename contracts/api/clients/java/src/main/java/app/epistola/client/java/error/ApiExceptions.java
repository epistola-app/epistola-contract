// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.error;

import app.epistola.client.java.ApiClient;
import app.epistola.client.java.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * Turns an error response from the Epistola API into the exception to throw: a typed
 * {@link ProblemDetailException} for an {@code application/problem+json} body, and a plain
 * {@link ApiException} for anything else, such as a proxy's own error page.
 *
 * <p>The generated operations and the hand-written ones both come here, so an error looks the same
 * whichever was called.
 */
public final class ApiExceptions {

    /**
     * Reads and closes the response.
     *
     * @param operationId the operation that was called, for the message
     */
    public static ApiException from(String operationId, HttpResponse<InputStream> response) {
        int status = response.statusCode();
        HttpHeaders headers = response.headers();
        String body = readBody(response);

        if (ProblemDetailParser.isProblemJson(headers.firstValue("Content-Type").orElse(null))) {
            ProblemDetailParser.ParsedProblem problem = ProblemDetailParser.parse(body);
            if (problem != null) {
                return new ProblemDetailException(status, headers, body, problem);
            }
        }
        String message = operationId + " call failed with: " + status + " - "
                + (body == null || body.isEmpty() ? "[no body]" : body);
        return new ApiException(status, message, headers, body);
    }

    /** The body as text; {@code null} when it cannot be read, since the status is what matters then. */
    private static String readBody(HttpResponse<InputStream> response) {
        try (InputStream body = ApiClient.getResponseBody(response)) {
            return body == null ? null : new String(body.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private ApiExceptions() {
    }
}
