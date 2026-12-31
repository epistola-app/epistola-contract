<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Auth;

use Epistola\Client\Auth\SelfSignedJwt;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class SelfSignedJwtTest extends TestCase
{
    private const array P256 = ['private_key_type' => OPENSSL_KEYTYPE_EC, 'curve_name' => 'prime256v1'];

    private const array RSA = ['private_key_type' => OPENSSL_KEYTYPE_RSA, 'private_key_bits' => 2048];

    public function testAnRsaTokenVerifiesAndHasTheClaims(): void
    {
        [$private, $public] = self::keys(self::RSA);
        [$header, $claims, $signature] = $parts = self::parts(new SelfSignedJwt('invoices', $private, 30));

        self::assertSame(1, openssl_verify("$header.$claims", self::decode($signature), $public, OPENSSL_ALGO_SHA256));
        self::assertSame('{"alg":"RS256","typ":"JWT"}', self::decode($header));
        $claims = json_decode(self::decode($claims), true);
        self::assertIsArray($claims);
        self::assertSame('invoices', $claims['iss']);
        self::assertEqualsWithDelta(time(), $claims['iat'], 5);
        self::assertSame($claims['iat'] + 30, $claims['exp']);
        self::assertMatchesRegularExpression('/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/', $claims['jti']);
        self::assertNotSame($parts, self::parts(new SelfSignedJwt('invoices', $private, 30)));
    }

    /** Many, because one in 128 signatures has a number that is a byte shorter, and must be filled up. */
    public function testEveryEllipticTokenVerifies(): void
    {
        [$private, $public] = self::keys(self::P256);
        $jwt = new SelfSignedJwt('invoices', $private);
        for ($i = 0; $i < 1500; $i++) {
            [$header, $claims, $signature] = self::parts($jwt);
            $raw = self::decode($signature);
            self::assertSame(64, strlen($raw));
            self::assertSame(1, openssl_verify("$header.$claims", self::der($raw), $public, OPENSSL_ALGO_SHA256));
        }
        self::assertSame('{"alg":"ES256","typ":"JWT"}', self::decode($header));
    }

    #[DataProvider('unusable')]
    public function testRefusesAKeyItCannotUse(string $pem): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new SelfSignedJwt('invoices', $pem);
    }

    /** @return iterable<string, array{string}> */
    public static function unusable(): iterable
    {
        yield 'not a key' => ['secret'];
        yield 'a path' => ['file://' . __FILE__];
        yield 'a public key' => [self::keys(self::P256)[1]];
        yield 'another curve' => [self::keys(['curve_name' => 'secp384r1'] + self::P256)[0]];
        yield 'a short RSA key' => [self::keys(['private_key_bits' => 1024] + self::RSA)[0]];
    }

    /**
     * @param array<string, mixed> $options
     * @return array{string, string} private and public
     */
    private static function keys(array $options): array
    {
        $key = openssl_pkey_new($options);
        self::assertNotFalse($key);
        openssl_pkey_export($key, $private);
        $details = openssl_pkey_get_details($key);
        self::assertNotFalse($details);

        return [$private, $details['key']];
    }

    /** @return array{string, string, string} */
    private static function parts(SelfSignedJwt $jwt): array
    {
        self::assertStringStartsWith('Bearer ', $jwt->authorization());
        $parts = explode('.', substr($jwt->authorization(), 7));
        self::assertCount(3, $parts);

        return [$parts[0], $parts[1], $parts[2]];
    }

    private static function decode(string $base64Url): string
    {
        self::assertStringNotContainsString('=', $base64Url);

        return (string) base64_decode(strtr($base64Url, '-_', '+/'), true);
    }

    /** Back to the form OpenSSL verifies. */
    private static function der(string $raw): string
    {
        $integers = '';
        foreach (str_split($raw, 32) as $number) {
            $number = ltrim($number, "\0");
            $number = ord($number[0]) > 127 ? "\0$number" : $number;
            $integers .= "\x02" . pack('C', strlen($number)) . $number;
        }

        return "\x30" . pack('C', strlen($integers)) . $integers;
    }
}
