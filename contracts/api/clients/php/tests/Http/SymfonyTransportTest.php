<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\Http\PsrTransport;
use Epistola\Client\Http\Transport;
use GuzzleHttp\Psr7\HttpFactory;
use Symfony\Component\HttpClient\HttpClient;
use Symfony\Component\HttpClient\Psr18Client;

/** Symfony's client always returns before the body has arrived. */
final class SymfonyTransportTest extends TransportTestCase
{
    /** Symfony adds it to every POST without a body, and PSR-18 gives no way to stop that. */
    protected const string CONTENT_TYPE_WITHOUT_BODY = 'application/x-www-form-urlencoded';

    protected function transport(int $timeoutSeconds = 30): Transport
    {
        $factory = new HttpFactory();

        return new PsrTransport(new Psr18Client(HttpClient::create(['timeout' => $timeoutSeconds, 'max_redirects' => 0]), $factory, $factory), $factory, $factory);
    }
}
