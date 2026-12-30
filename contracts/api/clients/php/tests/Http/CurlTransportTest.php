<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\Exception\TransportException;
use Epistola\Client\Http\CurlTransport;
use Epistola\Client\Http\Request;
use Epistola\Client\Http\Transport;

final class CurlTransportTest extends TransportTestCase
{
    protected function transport(int $timeoutSeconds = 30): Transport
    {
        return new CurlTransport(idleTimeoutSeconds: $timeoutSeconds);
    }

    public function testDoesNotWaitForPermissionToSendALargeBody(): void
    {
        self::assertObjectNotHasProperty('expect', $this->received('POST', '/', [], str_repeat('x', 2 * 1024 * 1024))->headers);
    }

    public function testReusesTheHandleWithoutLeavingAnythingBehind(): void
    {
        $transport = new CurlTransport();
        $transport->send(new Request('POST', $this->url('/'), ['X-First' => '1'], 'first'))->contents();
        $second = json_decode($transport->send(new Request('GET', $this->url('/'), []))->contents());

        self::assertSame('GET', $second->method);
        self::assertSame('', $second->body);
        self::assertObjectNotHasProperty('x-first', $second->headers);
    }

    public function testOnlySpeaksHttp(): void
    {
        $this->expectException(TransportException::class);
        new CurlTransport()->send(new Request('GET', 'file:///etc/hosts', []));
    }
}
