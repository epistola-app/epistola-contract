<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

/**
 * An operation's result with the response's status and headers, from its `…WithHttpInfo` method.
 *
 * @template T
 */
final readonly class ApiResponse
{
    /**
     * @param array<string, string> $headers by lowercase name
     * @param T $data
     */
    public function __construct(public int $status, public array $headers, public mixed $data)
    {
    }

    public function header(string $name): ?string
    {
        return $this->headers[strtolower($name)] ?? null;
    }

    /** The version of what was read or written, to send as `ifMatch` with an update. */
    public function etag(): ?string
    {
        return $this->header('ETag');
    }

    /** Where what was created, or the job that was started, can be read. */
    public function location(): ?string
    {
        return $this->header('Location');
    }
}
