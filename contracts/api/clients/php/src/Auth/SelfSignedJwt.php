<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Auth;

/**
 * Signs a short-lived token for every request with the private key of a registered consumer.
 *
 * **Experimental.** Epistola Suite may not accept these yet, and how they work may change. Use an
 * {@see ApiKey} in production.
 */
final readonly class SelfSignedJwt implements Credentials
{
    private \OpenSSLAsymmetricKey $key;

    private bool $elliptic;

    /**
     * @param string $consumerId the consumer's id, as registered
     * @param string $privateKeyPem the key itself, not a path: RSA of 2048 bits or more, or EC P-256
     * @param int $lifetimeSeconds how long a token is valid; the server allows 60 at most
     *
     * @throws \InvalidArgumentException when the key is not one that can be used
     */
    public function __construct(private string $consumerId, #[\SensitiveParameter] string $privateKeyPem, private int $lifetimeSeconds = 60)
    {
        if (!extension_loaded('openssl')) {
            throw new \LogicException('SelfSignedJwt needs the openssl extension');
        }
        if (trim($consumerId) === '' || $lifetimeSeconds < 1) {
            throw new \InvalidArgumentException('A consumer id must not be blank, and a lifetime is at least a second');
        }
        // A path would be read as one too, and `file://` leads anywhere.
        $key = str_starts_with(ltrim($privateKeyPem), '-----BEGIN ') ? openssl_pkey_get_private($privateKeyPem) : false;
        $details = $key === false ? false : openssl_pkey_get_details($key);
        if ($key === false || $details === false) {
            throw new \InvalidArgumentException('The private key is not a PEM private key without a password');
        }
        $this->elliptic = $details['type'] === OPENSSL_KEYTYPE_EC;
        $usable = $this->elliptic
            ? ($details['ec']['curve_name'] ?? '') === 'prime256v1'
            : $details['type'] === OPENSSL_KEYTYPE_RSA && $details['bits'] >= 2048;
        if (!$usable) {
            throw new \InvalidArgumentException('The private key must be RSA of 2048 bits or more, or EC P-256');
        }
        $this->key = $key;
    }

    public function authorization(): string
    {
        $now = time();
        $signed = self::base64Url(['alg' => $this->elliptic ? 'ES256' : 'RS256', 'typ' => 'JWT']) . '.' . self::base64Url([
            'iss' => $this->consumerId,
            'iat' => $now,
            'exp' => $now + $this->lifetimeSeconds,
            'jti' => self::uuid(),
        ]);
        if (!openssl_sign($signed, $signature, $this->key, OPENSSL_ALGO_SHA256)) {
            throw new \RuntimeException('Could not sign a token');
        }

        return "Bearer $signed." . self::base64Url($this->elliptic ? self::rawSignature($signature) : $signature);
    }

    /** @return array<string, string> */
    public function __debugInfo(): array
    {
        return ['consumerId' => $this->consumerId, 'key' => '(hidden)'];
    }

    /** @param string|array<string, string|int> $value */
    private static function base64Url(string|array $value): string
    {
        $bytes = is_string($value) ? $value : json_encode($value, JSON_THROW_ON_ERROR | JSON_UNESCAPED_SLASHES);

        return rtrim(strtr(base64_encode($bytes), '+/', '-_'), '=');
    }

    /**
     * OpenSSL gives an ECDSA signature as a DER sequence of two integers, and a JWT holds them as 32 bytes
     * each. For P-256 every length in it fits one byte.
     */
    private static function rawSignature(string $der): string
    {
        $raw = '';
        for ($at = 2, $i = 0; $i < 2; $i++) {
            $length = ord($der[$at + 1]);
            $raw .= str_pad(ltrim(substr($der, $at + 2, $length), "\0"), 32, "\0", STR_PAD_LEFT);
            $at += 2 + $length;
        }

        return $raw;
    }

    private static function uuid(): string
    {
        $bytes = random_bytes(16);
        $bytes[6] = chr(ord($bytes[6]) & 0x0f | 0x40);
        $bytes[8] = chr(ord($bytes[8]) & 0x3f | 0x80);

        return vsprintf('%s%s-%s-%s-%s-%s%s%s', str_split(bin2hex($bytes), 4));
    }
}
