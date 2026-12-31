<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Support;

use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;

/** Sends a request to a server that answers with what it received, keeps that, and answers with an error. */
final class EchoTransport implements Transport
{
    public ?\stdClass $received = null;

    /** @param non-empty-string $url */
    public function __construct(private readonly Transport $transport, private readonly string $url)
    {
    }

    public function send(#[\SensitiveParameter] Request $request): Response
    {
        $received = json_decode($this->transport->send(new Request($request->method, $this->url, $request->headers, $request->body))->contents());
        $this->received = $received instanceof \stdClass ? $received : null;

        return Response::fromString(500, [], '');
    }
}
