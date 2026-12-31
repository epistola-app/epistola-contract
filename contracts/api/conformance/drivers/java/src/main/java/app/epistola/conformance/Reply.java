// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.conformance;

import app.epistola.client.java.ApiResponse;
import java.util.List;

/** An answer with its headers, from a {@code ...WithHttpInfo} operation of {@code client-java}. */
final class Reply implements AutoCloseable {

    private final ApiResponse<?> response;

    private Reply(ApiResponse<?> response) {
        this.response = response;
    }

    static Reply of(ApiResponse<?> response) {
        return new Reply(response);
    }

    <T> T body(Class<T> type) {
        return type.cast(response.getData());
    }

    /** The header exactly as received, or {@code null} when absent. */
    String header(String name) {
        List<String> values = response.getHeaders().get(name);
        return values == null ? null : String.join(",", values);
    }

    /** Nothing to close: the client has read the answer whole. */
    @Override
    public void close() {}
}
