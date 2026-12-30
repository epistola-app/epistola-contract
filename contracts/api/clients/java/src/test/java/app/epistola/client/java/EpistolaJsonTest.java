// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.model.GenerateDocumentRequest;
import app.epistola.client.java.model.GenerationResult;
import app.epistola.client.java.model.UpdateAttributeRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What is sent for a value set, unset, empty or null, and what is read from a newer server. */
class EpistolaJsonTest {

    private final ObjectMapper mapper = EpistolaJson.objectMapper();

    private JsonNode sent(Object request) throws JsonProcessingException {
        return mapper.readTree(mapper.writeValueAsString(request));
    }

    @Test
    void only_what_the_caller_set_is_sent() throws JsonProcessingException {
        JsonNode sent = sent(new GenerateDocumentRequest()
                .namespace("acme-corp")
                .catalogKey("letters")
                .templateKey("invoice")
                .variantKey("english")
                .data(Map.of()));

        // `attributes` above all: next to a variantKey, even an empty list is refused.
        assertEquals(
                List.of("namespace", "catalogKey", "templateKey", "variantKey", "data"),
                List.copyOf(sent.properties().stream().map(Map.Entry::getKey).toList()));
    }

    @Test
    void an_empty_list_the_caller_set_is_a_value() throws JsonProcessingException {
        assertEquals(
                "{\"allowedValues\":[]}",
                mapper.writeValueAsString(new UpdateAttributeRequest().allowedValues(List.of())));
    }

    @Test
    void free_form_data_goes_out_as_it_came_in() throws JsonProcessingException {
        String result = "{\"sequence\":1,\"status\":\"completed\",\"data\":{\"reference\":null,"
                + "\"amount\":0.1000000000000000055511151231257827,\"big\":12345678901234567890,"
                + "\"nested\":{\"none\":null,\"list\":[1,null]}}}";
        Object data = mapper.readValue(result, GenerationResult.class).getData();
        assertEquals(new BigDecimal("0.1000000000000000055511151231257827"), ((Map<?, ?>) data).get("amount"));

        JsonNode sent = sent(new GenerateDocumentRequest().data(data));
        assertEquals(mapper.readTree(result).get("data"), sent.get("data"));
        assertTrue(sent.get("data").has("reference"), "a null inside data is the caller's");
    }

    @Test
    void a_newer_server_may_say_more_than_this_client_knows() throws JsonProcessingException {
        GenerationResult result = mapper.readValue(
                "{\"sequence\":1,\"status\":\"paused\",\"addedLater\":{\"a\":1}}", GenerationResult.class);
        assertEquals(GenerationResult.StatusEnum.UNKNOWN_DEFAULT_OPEN_API, result.getStatus());
    }

    @Test
    void a_module_on_the_classpath_is_not_picked_up() {
        assertFalse(mapper.getRegisteredModuleIds().isEmpty());
        assertEquals(1, mapper.getRegisteredModuleIds().size(), "java.time support, and only that");
    }
}
