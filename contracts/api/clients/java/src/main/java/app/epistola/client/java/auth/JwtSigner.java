// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.auth;

import app.epistola.protocol.ProtocolJwtSigner;
import java.net.http.HttpRequest;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * Creates and signs short-lived JWTs for self-signed JWT authentication with Epistola.
 *
 * <p><strong>Experimental.</strong> Epistola Suite may not implement self-signed JWT authentication
 * yet, and the flow may still change. Use {@link ApiKeyAuth} for production integrations.
 *
 * <p>Each token contains:
 * <ul>
 *   <li>{@code iss} — the consumer ID</li>
 *   <li>{@code iat} — issued-at timestamp</li>
 *   <li>{@code exp} — expiry ({@code iat} + token lifetime)</li>
 *   <li>{@code jti} — unique nonce (UUID) for replay protection</li>
 * </ul>
 *
 * <p>The signing itself is {@link ProtocolJwtSigner}, shared with the other JVM clients: the JDK's
 * own {@code java.security} primitives, no JOSE library.
 *
 * <pre>{@code
 * JwtSigner signer = JwtSigner.builder()
 *     .consumerId("invoice-service")
 *     .privateKey(JwtSigner.loadPrivateKey(Path.of("private.pem")))
 *     .build();
 *
 * EpistolaClient epistola = EpistolaClient.builder().baseUri(baseUri).jwtSigner(signer).build();
 * }</pre>
 */
public final class JwtSigner {

    private final ProtocolJwtSigner signer;

    private JwtSigner(ProtocolJwtSigner signer) {
        this.signer = signer;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Loads a private key from a PEM file. Supports RSA and EC (P-256) keys in PKCS#8 format
     * ({@code BEGIN PRIVATE KEY}).
     */
    public static PrivateKey loadPrivateKey(Path path) {
        return ProtocolJwtSigner.loadPrivateKey(path);
    }

    /**
     * Parses a PEM-encoded private key string. Supports RSA and EC (P-256) keys in PKCS#8 format
     * ({@code BEGIN PRIVATE KEY}).
     */
    public static PrivateKey parsePrivateKeyPem(String pem) {
        return ProtocolJwtSigner.parsePrivateKeyPem(pem);
    }

    /** Creates a signed JWT with a fresh {@code iat}, {@code exp} and {@code jti}. */
    public String createToken() {
        return signer.createToken();
    }

    /**
     * Sets {@code Authorization: Bearer <jwt>} on a request. A fresh token is created per request, so
     * an expired one is never sent.
     */
    public Consumer<HttpRequest.Builder> interceptor() {
        return request -> request.setHeader("Authorization", "Bearer " + createToken());
    }

    public static final class Builder {

        private final ProtocolJwtSigner.Builder delegate = ProtocolJwtSigner.builder();

        /** Sets the consumer ID used as the JWT {@code iss} claim. */
        public Builder consumerId(String consumerId) {
            delegate.consumerId(consumerId);
            return this;
        }

        /** Sets the private key used to sign tokens. */
        public Builder privateKey(PrivateKey privateKey) {
            delegate.privateKey(privateKey);
            return this;
        }

        /** Sets the token lifetime (default: 60 seconds). */
        public Builder tokenLifetime(Duration tokenLifetime) {
            delegate.tokenLifetime(tokenLifetime);
            return this;
        }

        public JwtSigner build() {
            return new JwtSigner(delegate.build());
        }
    }
}
