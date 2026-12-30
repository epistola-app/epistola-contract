<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

/** What a {@see Transport} received. */
final readonly class Response
{
    /** @var array<string, string> by lowercase name */
    public array $headers;

    /**
     * @param array<string, string> $headers several values of one name joined by `, `; the case of a name does not matter
     * @param resource $body a readable stream, at its start
     */
    public function __construct(public int $status, array $headers, public mixed $body)
    {
        if (!is_resource($body)) {
            throw new \InvalidArgumentException('The response body must be a stream');
        }
        $this->headers = array_change_key_case($headers, CASE_LOWER);
    }

    /**
     * A response whose body is already in memory, for an HTTP client that returns a string.
     *
     * @param array<string, string> $headers
     */
    public static function fromString(int $status, array $headers, #[\SensitiveParameter] string $body): self
    {
        $stream = fopen('php://temp', 'w+b');
        if ($stream === false || fwrite($stream, $body) !== strlen($body) || !rewind($stream)) {
            throw new \RuntimeException('Could not buffer a response');
        }

        return new self($status, $headers, $stream);
    }

    public function header(string $name): ?string
    {
        return $this->headers[strtolower($name)] ?? null;
    }

    /** Reads the rest of the body and closes it. */
    public function contents(): string
    {
        $contents = stream_get_contents($this->body);
        fclose($this->body);

        return $contents === false ? '' : $contents;
    }
}
