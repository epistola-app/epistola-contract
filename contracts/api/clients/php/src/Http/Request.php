<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

/** A request for a {@see Transport} to send. */
final readonly class Request
{
    /**
     * @param non-empty-string $method
     * @param non-empty-string $url
     * @param array<string, string> $headers one value per name
     * @param string|null $body null when the request has none
     */
    public function __construct(
        public string $method,
        public string $url,
        #[\SensitiveParameter] public array $headers,
        #[\SensitiveParameter] public ?string $body = null,
    ) {
    }

    /** @return array<string, mixed> The headers and body stay out of dumps: they hold credentials and personal data. */
    public function __debugInfo(): array
    {
        return ['method' => $this->method, 'url' => $this->url, 'headers' => array_keys($this->headers), 'body' => '(hidden)'];
    }
}
