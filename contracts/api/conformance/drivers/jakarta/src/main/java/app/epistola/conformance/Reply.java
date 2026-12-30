// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.conformance;

import jakarta.ws.rs.core.Response;

/** An answer with its headers, from a {@code ...WithHttpInfo} operation of {@code client-jakarta}. */
final class Reply implements AutoCloseable {

    private final Response response;

    private Reply(Response response) {
        this.response = response;
    }

    static Reply of(Response response) {
        return new Reply(response);
    }

    <T> T body(Class<T> type) {
        return response.readEntity(type);
    }

    /** The header exactly as received, or {@code null} when absent. */
    String header(String name) {
        return response.getHeaderString(name);
    }

    @Override
    public void close() {
        response.close();
    }
}
