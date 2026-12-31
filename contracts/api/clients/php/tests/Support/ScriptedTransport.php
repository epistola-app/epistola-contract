<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Support;

use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;

/** Answers each request with the next thing in its script, and fails a test that asks for more. */
final class ScriptedTransport implements Transport
{
    /** @var list<string> the bodies that were sent */
    public array $bodies = [];

    /** @var list<Response|\Throwable> */
    private array $script;

    public function __construct(Response|\Throwable ...$script)
    {
        $this->script = array_values($script);
    }

    public function send(#[\SensitiveParameter] Request $request): Response
    {
        $this->bodies[] = (string) $request->body;
        $next = array_shift($this->script) ?? throw new \LogicException('A request too many');

        return $next instanceof Response ? $next : throw $next;
    }
}
