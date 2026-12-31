<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\Http\PsrTransport;
use Epistola\Client\Http\Transport;
use GuzzleHttp\Client;
use GuzzleHttp\ClientInterface;
use GuzzleHttp\Psr7\HttpFactory;
use PHPUnit\Framework\Attributes\TestWith;

/** Guzzle as an application may have set it up: it then returns before the body has arrived. */
final class GuzzleStreamTransportTest extends TransportTestCase
{
    protected function transport(int $timeoutSeconds = 30): Transport
    {
        $factory = new HttpFactory();

        return new PsrTransport(new Client(['stream' => true, 'timeout' => $timeoutSeconds, 'read_timeout' => $timeoutSeconds]), $factory, $factory);
    }

    #[TestWith(['/cut-off'])]
    #[TestWith(['/cut-off-chunk'])]
    public function testAResponseThatWasCutOffIsAnException(string $path): void
    {
        // @phpstan-ignore identical.alwaysFalse, booleanAnd.alwaysFalse (CI tests with Guzzle 7 too)
        if ($path === '/cut-off-chunk' && ClientInterface::MAJOR_VERSION === 7) {
            self::markTestSkipped('Guzzle 7 streams with PHP\'s http wrapper, which does not tell. PsrTransport says so.');
        }
        parent::testAResponseThatWasCutOffIsAnException($path);
    }
}
