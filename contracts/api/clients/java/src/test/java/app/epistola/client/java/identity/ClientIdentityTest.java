// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The headers as they arrive are in {@code EpistolaClientTest}. */
class ClientIdentityTest {

    @Test
    void the_header_name_and_product_token_come_from_the_contract_registry() {
        // Generated from the spec's x-client-identity extension. Pinning the literals means a registry
        // change shows up as a deliberate test edit rather than a silent change to what is sent.
        assertEquals("X-EP-Node-Id", ClientIdentity.HEADER_NODE_ID);
        assertEquals("epistola-contract", ContractIdentity.CONTRACT_PRODUCT);
        assertEquals(" ", ContractIdentity.PRODUCT_SEPARATOR);
        assertEquals("/", ContractIdentity.VERSION_SEPARATOR);
    }

    @Test
    void the_contract_version_comes_from_the_spec_not_a_placeholder() {
        String version = ClientIdentity.contractVersion();
        // A release (1.2.3), main (1.2-SNAPSHOT) and a feature branch (1.2.0-<branch>-SNAPSHOT).
        assertTrue(version.matches("\\d+\\.\\d+(\\.\\d+)?(-[\\w.-]+)?"), "expected a spec version, got: " + version);
    }

    @Test
    void products_are_appended_in_the_order_they_were_added() {
        ClientIdentity identity = ClientIdentity.builder()
                .nodeId("pod-7")
                .product("zaakafhandelcomponent", "3.4.0")
                .product("gzac", "5.0.0")
                .build();

        assertEquals("pod-7", identity.getNodeId());
        assertEquals(
                "epistola-contract/" + ClientIdentity.contractVersion() + " zaakafhandelcomponent/3.4.0 gzac/5.0.0",
                identity.getUserAgent());
    }

    @Test
    void the_node_id_defaults_to_the_hostname() {
        assertFalse(ClientIdentity.builder().build().getNodeId().isBlank(), "X-EP-Node-Id is required");
    }

    @Test
    void malformed_product_tokens_are_rejected_where_they_are_added() {
        ClientIdentity.Builder builder = ClientIdentity.builder();

        assertThrows(IllegalArgumentException.class, () -> builder.product("", "1.0"));
        assertThrows(IllegalArgumentException.class, () -> builder.product("app", ""));
        assertThrows(IllegalArgumentException.class, () -> builder.product("my app", "1.0"));
        assertThrows(IllegalArgumentException.class, () -> builder.product("my/app", "1.0"));
    }
}
