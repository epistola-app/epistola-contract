<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Support;

use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;

/** Answers with one response, and keeps the requests it was given. */
final class FakeTransport implements Transport
{
    /** @var list<Request> */
    public array $requests = [];

    /** @param array<string, string> $headers */
    public function __construct(
        private readonly int $status = 200,
        private readonly string $body = '{}',
        private readonly array $headers = ['Content-Type' => 'application/vnd.epistola.v2+json'],
    ) {
    }

    public static function problem(int $status, string $body): self
    {
        return new self($status, $body, ['Content-Type' => 'application/problem+json; charset=utf-8']);
    }

    public function send(#[\SensitiveParameter] Request $request): Response
    {
        $this->requests[] = $request;

        return Response::fromString($this->status, $this->headers, $this->body);
    }

    public function sentBody(): string
    {
        return $this->requests[array_key_last($this->requests) ?? 0]->body ?? '';
    }
}
