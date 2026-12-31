<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

use Epistola\Client\Exception\TransportException;

/** Sends requests with PHP's curl extension. Keeps the connection open from one request to the next. */
final class CurlTransport implements Transport
{
    /** Up to this size a response body is kept in memory; a larger one goes to a temporary file. */
    private const int MEMORY_LIMIT_BYTES = 2 * 1024 * 1024;

    private ?\CurlHandle $curl = null;

    /**
     * @param int $connectTimeoutSeconds how long to wait for a connection
     * @param int $idleTimeoutSeconds gives up when nothing at all arrives for this long. There is no limit
     *     on a whole request, because a large document may take a while.
     */
    public function __construct(private readonly int $connectTimeoutSeconds = 10, private readonly int $idleTimeoutSeconds = 60)
    {
        if (!extension_loaded('curl')) {
            throw new \LogicException('CurlTransport needs the curl extension. Install it, or give the client another Transport.');
        }
        if ($connectTimeoutSeconds < 1 || $idleTimeoutSeconds < 1) {
            throw new \InvalidArgumentException('A timeout is at least one second');
        }
    }

    public function send(#[\SensitiveParameter] Request $request): Response
    {
        $body = fopen('php://temp/maxmemory:' . self::MEMORY_LIMIT_BYTES, 'w+b');
        if ($body === false) {
            throw new TransportException('Could not create a buffer for the response');
        }

        $headers = [];
        $curl = $this->curl ??= curl_init();
        curl_reset($curl);
        curl_setopt_array($curl, [
            CURLOPT_URL => $request->url,
            // Not CURLOPT_PROTOCOLS_STR, which PHP only has with libcurl 7.85 or later.
            CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
            CURLOPT_PATH_AS_IS => true,
            CURLOPT_CUSTOMREQUEST => $request->method,
            CURLOPT_HTTPHEADER => self::headerLines($request),
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_CONNECTTIMEOUT => $this->connectTimeoutSeconds,
            CURLOPT_LOW_SPEED_LIMIT => 1,
            CURLOPT_LOW_SPEED_TIME => $this->idleTimeoutSeconds,
            CURLOPT_NOSIGNAL => true,
            CURLOPT_FILE => $body,
            CURLOPT_HEADERFUNCTION => static function (\CurlHandle $curl, string $line) use (&$headers): int {
                if (str_starts_with($line, 'HTTP/')) {
                    // A new status line: what came before was an interim response, such as 100 Continue.
                    $headers = [];
                } elseif (str_contains($line, ':')) {
                    [$name, $value] = explode(':', $line, 2);
                    $name = strtolower(trim($name));
                    $headers[$name] = isset($headers[$name]) ? $headers[$name] . ', ' . trim($value) : trim($value);
                }

                return strlen($line);
            },
        ]);
        if ($request->body !== null || in_array($request->method, ['POST', 'PUT', 'PATCH'], true)) {
            curl_setopt($curl, CURLOPT_POSTFIELDS, $request->body ?? '');
        }

        if (curl_exec($curl) === false) {
            $error = curl_error($curl) !== '' ? curl_error($curl) : curl_strerror(curl_errno($curl));
            // Not reused: its connection may be in an unknown state.
            $this->curl = null;
            fclose($body);

            throw new TransportException("Epistola could not be reached: $error");
        }
        rewind($body);

        return new Response(curl_getinfo($curl, CURLINFO_RESPONSE_CODE), $headers, $body);
    }

    /** @return list<string> */
    private static function headerLines(#[\SensitiveParameter] Request $request): array
    {
        // Empty ones stop curl from adding its own: a wait for `100 Continue`, and a form content type.
        $lines = ['Expect:'];
        if (!in_array('content-type', array_map(strtolower(...), array_keys($request->headers)), true)) {
            $lines[] = 'Content-Type:';
        }
        foreach ($request->headers as $name => $value) {
            $lines[] = "$name: $value";
        }

        return $lines;
    }
}
