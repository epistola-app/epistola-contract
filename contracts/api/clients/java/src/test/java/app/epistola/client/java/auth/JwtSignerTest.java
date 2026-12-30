// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.EpistolaJson;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reads the tokens as a server would: decode the parts, then check the signature. */
class JwtSignerTest {

    private static KeyPair keyPair(String algorithm, int size) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
        generator.initialize(size);
        return generator.generateKeyPair();
    }

    private static JsonNode part(String token, int index) throws Exception {
        return EpistolaJson.objectMapper().readTree(Base64.getUrlDecoder().decode(token.split("\\.")[index]));
    }

    private static boolean verifies(String token, String algorithm, KeyPair keys) throws Exception {
        Signature signature = Signature.getInstance(algorithm);
        signature.initVerify(keys.getPublic());
        signature.update(token.substring(0, token.lastIndexOf('.')).getBytes(StandardCharsets.US_ASCII));
        return signature.verify(Base64.getUrlDecoder().decode(token.split("\\.")[2]));
    }

    @Test
    void an_rsa_and_an_ec_key_each_sign_a_token_a_server_can_verify() throws Exception {
        KeyPair rsa = keyPair("RSA", 2048);
        String rs256 = JwtSigner.builder().consumerId("app").privateKey(rsa.getPrivate()).build().createToken();
        assertEquals("RS256", part(rs256, 0).get("alg").textValue());
        assertTrue(verifies(rs256, "SHA256withRSA", rsa));

        KeyPair ec = keyPair("EC", 256);
        String es256 = JwtSigner.builder().consumerId("app").privateKey(ec.getPrivate()).build().createToken();
        assertEquals("ES256", part(es256, 0).get("alg").textValue());
        assertTrue(verifies(es256, "SHA256withECDSAinP1363Format", ec));
    }

    @Test
    void the_claims_carry_the_issuer_the_lifetime_and_a_new_nonce() throws Exception {
        JwtSigner signer = JwtSigner.builder()
                .consumerId("invoice-service")
                .privateKey(keyPair("EC", 256).getPrivate())
                .tokenLifetime(Duration.ofSeconds(120))
                .build();

        JsonNode claims = part(signer.createToken(), 1);
        assertEquals("invoice-service", claims.get("iss").textValue());
        assertEquals(120, claims.get("exp").longValue() - claims.get("iat").longValue());
        assertTrue(Math.abs(Instant.now().getEpochSecond() - claims.get("iat").longValue()) < 60);
        assertNotEquals(claims.get("jti"), part(signer.createToken(), 1).get("jti"));
    }

    @Test
    void a_pem_key_can_be_loaded_from_a_file(@TempDir Path directory) throws Exception {
        PrivateKey key = keyPair("EC", 256).getPrivate();
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----\n";

        assertEquals(key, JwtSigner.parsePrivateKeyPem(pem));
        assertEquals(key, JwtSigner.loadPrivateKey(Files.writeString(directory.resolve("private.pem"), pem)));
    }
}
