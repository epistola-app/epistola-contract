// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * The Jackson configuration this client's payloads need. The generated operations and the
 * hand-written helpers all use it.
 *
 * <p>What it does that a default {@link ObjectMapper} does not:
 *
 * <ul>
 *   <li>A property left unset stays off the wire. The contract types many of them as an array or an
 *       object, for which a {@code null} is a violation. A {@code null} <em>inside</em> free-form
 *       JSON, such as a member of {@code data}, is the caller's value and is sent.
 *   <li>A decimal in free-form JSON is read as {@link java.math.BigDecimal}, so data read from the
 *       API goes back exactly as it came.
 *   <li>A response member this client does not know is ignored: a minor version may add one.
 *   <li>A timestamp is text, and keeps the offset it was sent with.
 * </ul>
 *
 * <p>It finds no modules on the classpath, so what the application registers there does not change
 * what this client sends.
 */
public final class EpistolaJson {

    private static final class Holder {
        private static final ObjectMapper INSTANCE = create();

        private static ObjectMapper create() {
            ObjectMapper mapper = new ObjectMapper();
            mapper.registerModule(new JavaTimeModule());
            // The second argument is for the contents of a map. `setSerializationInclusion` would
            // apply NON_NULL to those too, and drop the null members of `data`.
            mapper.setDefaultPropertyInclusion(
                    JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS));
            mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            mapper.disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
            mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
            mapper.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
            return mapper;
        }
    }

    /**
     * The shared mapper. It is thread-safe as long as nobody reconfigures it: take a
     * {@link ObjectMapper#copy() copy} to change something.
     */
    public static ObjectMapper objectMapper() {
        return Holder.INSTANCE;
    }

    private EpistolaJson() {
    }
}
