<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Auth;

use Epistola\Client\Auth\ApiKey;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\EpistolaException;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Http\FileUpload;
use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Tests\Support\FakeTransport;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

final class ApiKeyTest extends TestCase
{
    private const string KEY = 'epk_very_secret_value';

    public function testSendsTheKeyInTheContractsScheme(): void
    {
        self::assertSame('ApiKey ' . self::KEY, new ApiKey(' ' . self::KEY . "\n")->authorization());
    }

    #[TestWith([''])]
    #[TestWith(['  '])]
    #[TestWith(["epk_a\r\nX-Evil: 1"])]
    #[TestWith(['epk a'])]
    public function testRefusesAKeyThatCannotBeSent(string $key): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new ApiKey($key);
    }

    public function testTheKeyStaysOutOfDumpsAndSerialization(): void
    {
        $client = new EpistolaClient('https://e.example/api', new ClientIdentity('n'), new ApiKey(self::KEY), new FakeTransport());

        self::assertStringNotContainsString(self::KEY, print_r(new ApiKey(self::KEY), true));
        self::assertStringNotContainsString(self::KEY, print_r($client, true));
        $this->expectException(\LogicException::class);
        serialize($client);
    }

    /** Hosts log the arguments of every call in a trace, including what the objects among them hold. */
    public function testNeitherKeyNorDataIsInATrace(): void
    {
        $failing = new class () implements Transport {
            public function send(#[\SensitiveParameter] Request $request): Response
            {
                throw new TransportException('no connection');
            }
        };
        ini_set('zend.exception_ignore_args', '0');
        try {
            foreach ([$failing, new FakeTransport(500, 'oops')] as $transport) {
                $client = new EpistolaClient('https://e.example/api', new ClientIdentity('n'), new ApiKey(self::KEY), $transport);
                try {
                    $client->generation()->generateDocument('acme', new \Epistola\Client\Model\GenerateDocumentRequest('ns', 'cat', 'tpl', ['bsn' => 'personal-data']));
                    self::fail('no exception');
                } catch (EpistolaException $e) {
                    $checked = 0;
                    foreach ($e->getTrace() as $frame) {
                        $class = $frame['class'] ?? '';
                        if (!str_starts_with($class, 'Epistola\\Client\\') || str_contains($class, '\\Tests\\')) {
                            continue;
                        }
                        $args = $frame['args'] ?? self::fail('the test needs the arguments to prove anything');
                        $arguments = var_export(array_map(static fn (mixed $a): mixed => is_object($a) ? (array) $a : $a, $args), true);
                        self::assertStringNotContainsString(self::KEY, $arguments);
                        self::assertStringNotContainsString('personal-data', $arguments);
                        $checked++;
                    }
                    self::assertGreaterThan(1, $checked);
                    self::assertNull($e->getPrevious());
                }
            }
        } finally {
            ini_set('zend.exception_ignore_args', '1');
        }
    }

    public function testAnUploadStaysOutOfATrace(): void
    {
        ini_set('zend.exception_ignore_args', '0');
        try {
            new EpistolaClient('https://e.example/api', new ClientIdentity('n'), new ApiKey(self::KEY), new FakeTransport(500))
                ->catalogs()->importCatalog('acme', new FileUpload('personal-data', 'a.zip', 'application/zip'));
            self::fail('no exception');
        } catch (ApiException $e) {
            foreach ($e->getTrace() as $frame) {
                if (str_starts_with($frame['class'] ?? '', 'Epistola\\Client\\Api\\') || str_starts_with($frame['class'] ?? '', 'Epistola\\Client\\Internal\\')) {
                    // The upload itself hides its contents only when dumped, so it must not be in the trace at all.
                    self::assertStringNotContainsString('FileUpload', print_r($frame['args'] ?? self::fail('no arguments'), true));
                }
            }
        } finally {
            ini_set('zend.exception_ignore_args', '1');
        }
    }

    public function testARefusedKeyIsAnApiException(): void
    {
        $client = new EpistolaClient('https://e.example/api', new ClientIdentity('n'), new ApiKey(self::KEY), new FakeTransport(401, '<html>', ['Content-Type' => 'text/html']));

        $this->expectException(ApiException::class);
        $this->expectExceptionMessageIs('Epistola answered with HTTP 401');
        $client->tenants()->listTenants();
    }
}
