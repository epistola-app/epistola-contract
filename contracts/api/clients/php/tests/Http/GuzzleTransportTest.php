<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\Http\PsrTransport;
use Epistola\Client\Http\Transport;
use GuzzleHttp\Client;
use GuzzleHttp\Psr7\HttpFactory;

final class GuzzleTransportTest extends TransportTestCase
{
    protected function transport(int $timeoutSeconds = 30): Transport
    {
        $factory = new HttpFactory();

        return new PsrTransport(new Client(['timeout' => $timeoutSeconds]), $factory, $factory);
    }
}
