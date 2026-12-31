<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

use Epistola\Client\Exception\TransportException;
use Psr\Http\Client\ClientExceptionInterface;
use Psr\Http\Client\ClientInterface;
use Psr\Http\Message\RequestFactoryInterface;
use Psr\Http\Message\ResponseInterface;
use Psr\Http\Message\StreamFactoryInterface;

/**
 * Sends requests with the HTTP client your application has already: Guzzle, Symfony's, or any other that
 * implements PSR-18. For Guzzle:
 *
 *     $http = new \GuzzleHttp\Client(['connect_timeout' => 10, 'timeout' => 300]);
 *     $factory = new \GuzzleHttp\Psr7\HttpFactory();
 *     $transport = new PsrTransport($http, $factory, $factory);
 *
 * For Symfony's:
 *
 *     $http = HttpClient::create(['max_redirects' => 0, 'timeout' => 60]);
 *     $factory = new \Nyholm\Psr7\Factory\Psr17Factory();
 *     $transport = new PsrTransport(new Psr18Client($http), $factory, $factory);
 *
 * Timeouts, proxies and certificates are that client's to set. It must not follow redirects: Symfony's does
 * unless told otherwise, and then sends a redirected request again elsewhere. Do not set Guzzle 7's `stream`
 * option: it cannot tell then that a response without a length was cut off.
 */
final readonly class PsrTransport implements Transport
{
    /** Up to this size a response body is kept in memory; a larger one goes to a temporary file. */
    private const int MEMORY_LIMIT_BYTES = 2 * 1024 * 1024;

    public function __construct(
        private ClientInterface $client,
        private RequestFactoryInterface $requests,
        private StreamFactoryInterface $streams,
    ) {
    }

    public function send(#[\SensitiveParameter] Request $request): Response
    {
        $sent = $this->requests->createRequest($request->method, $request->url);
        foreach ($request->headers as $name => $value) {
            $sent = $sent->withHeader($name, $value);
        }
        if ($request->body !== null) {
            $sent = $sent->withBody($this->streams->createStream($request->body));
        }
        try {
            $response = $this->client->sendRequest($sent);
        } catch (ClientExceptionInterface $e) {
            // Not passed on as the previous one: it holds the request, and so the credentials.
            throw new TransportException("Epistola could not be reached: {$e->getMessage()}");
        }

        $headers = [];
        foreach ($response->getHeaders() as $name => $values) {
            $headers[(string) $name] = implode(', ', $values);
        }

        return new Response($response->getStatusCode(), $headers, self::body($request->method, $response));
    }

    /**
     * The whole body. Some clients return a response while its body is still coming in, and only then would
     * it turn out to be cut off.
     *
     * @return resource
     */
    private static function body(string $method, ResponseInterface $response)
    {
        $source = $response->getBody();
        if (in_array($source->getMetadata('stream_type'), ['TEMP', 'MEMORY'], true)) {
            $complete = $source->detach();
            if (is_resource($complete) && rewind($complete)) {
                return $complete;
            }
        }

        $body = fopen('php://temp/maxmemory:' . self::MEMORY_LIMIT_BYTES, 'w+b');
        if ($body === false) {
            throw new TransportException('Could not create a buffer for the response');
        }
        $bytes = 0;
        // Symfony's client reports a lost connection as a warning, besides failing the read. The exception
        // below says it, so the application's error handler need not.
        set_error_handler(static fn (): bool => true);
        try {
            while (!$source->eof()) {
                $chunk = $source->read(65536);
                if (fwrite($body, $chunk) !== strlen($chunk)) {
                    throw new TransportException('Could not buffer the response');
                }
                $bytes += strlen($chunk);
            }
        } catch (\RuntimeException $e) {
            throw $e instanceof TransportException ? $e : new TransportException('The connection was lost while the response came in');
        } finally {
            restore_error_handler();
        }
        // With an encoding, the length is that of the encoded bytes, which the client may have decoded.
        $length = $response->getHeaderLine('Content-Length');
        if ($method !== 'HEAD' && preg_match('/^[0-9]+$/D', $length) === 1 && !$response->hasHeader('Content-Encoding') && $bytes !== (int) $length) {
            throw new TransportException("The response is incomplete: $bytes of $length bytes arrived");
        }
        rewind($body);

        return $body;
    }
}
