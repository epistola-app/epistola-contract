<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Internal;

use Epistola\Client\Auth\Credentials;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Exception\TransportException;
use Epistola\Client\Exception\UnexpectedResponseException;
use Epistola\Client\Http\FileUpload;
use Epistola\Client\Http\Request;
use Epistola\Client\Http\Response;
use Epistola\Client\Http\Transport;
use Epistola\Client\Identity\ClientIdentity;
use Uri\InvalidUriException;
use Uri\Rfc3986\Uri;

/**
 * Builds the requests of the generated operations, and reads their responses.
 *
 * @internal
 */
final readonly class ApiClient
{
    /** @var non-empty-string */
    private string $baseUrl;

    public function __construct(
        string $baseUrl,
        private ClientIdentity $identity,
        #[\SensitiveParameter] private ?Credentials $credentials,
        private Transport $transport,
    ) {
        $this->baseUrl = self::checkedBaseUrl($baseUrl);
    }

    /**
     * Sends a request and returns the response to it, when that is a success.
     *
     * @param string $operation the contract's operation id
     * @param non-empty-string $method
     * @param string $template the operation's path, with `{name}` for each path parameter
     * @param string $accept what the operation can answer, problems included
     * @param array<string, string|int|float|bool|\BackedEnum> $path
     * @param array<string, string|int|float|bool|\BackedEnum|null> $query null leaves a parameter out
     * @param array<string, string|int|float|bool|\BackedEnum|null> $headers null leaves a header out
     * @param array<string, FileUpload|string|null> $form the fields of a form; null leaves a field out
     *
     * @throws TransportException when there was no response
     * @throws ApiException when the response is an error
     */
    public function send(
        string $operation,
        string $method,
        string $template,
        string $accept,
        array $path = [],
        array $query = [],
        array $headers = [],
        #[\SensitiveParameter] ?\JsonSerializable $body = null,
        ?string $contentType = null,
        #[\SensitiveParameter] array $form = [],
    ): Response {
        $sent = $this->identity->headers();
        if ($accept !== '') {
            $sent['Accept'] = $accept;
        }
        if ($this->credentials !== null) {
            $sent['Authorization'] = $this->credentials->authorization();
        }
        foreach ($headers as $name => $value) {
            if ($value !== null) {
                $sent[$name] = self::text($value);
            }
        }
        $content = null;
        if ($body !== null && $contentType !== null) {
            $sent['Content-Type'] = $contentType;
            $content = self::encode($operation, $body);
        } elseif ($form !== []) {
            // Random, so it is not in a file that is sent.
            $boundary = 'epistola-' . bin2hex(random_bytes(16));
            $sent['Content-Type'] = "multipart/form-data; boundary=$boundary";
            $content = self::form($boundary, $form);
        }
        foreach ($sent as $name => $value) {
            if (preg_match('/[\x00-\x08\x0a-\x1f\x7f]/', $value) === 1) {
                throw new \InvalidArgumentException("The value for the $name header holds a control character");
            }
        }

        $response = $this->transport->send(new Request($method, $this->baseUrl . self::path($template, $path) . self::query($query), $sent, $content));
        if ($response->status < 200 || $response->status > 299) {
            $contents = $response->contents();

            throw ProblemDetailException::tryParse($response->status, $response->headers, $contents)
                ?? new ApiException($response->status, $response->headers, $contents);
        }

        return $response;
    }

    /**
     * Reads the JSON object of a response.
     *
     * @template T
     * @param callable(\stdClass): T $read
     * @return T
     *
     * @throws UnexpectedResponseException when the response is not what the contract describes
     */
    public function decode(string $operation, Response $response, callable $read): mixed
    {
        try {
            $json = Json::decode($response->contents());
        } catch (\JsonException) {
            throw new UnexpectedResponseException("The response to $operation is not JSON");
        }
        if (!$json instanceof \stdClass) {
            throw new UnexpectedResponseException("The response to $operation is not a JSON object");
        }
        try {
            return $read($json);
        } catch (\TypeError | \UnexpectedValueException $e) {
            // Its message names the member and the types, never a value. The exception itself is not
            // passed on, because its trace holds the response.
            $reason = preg_replace('/, called in .*$/s', '', $e->getMessage());

            throw new UnexpectedResponseException("The response to $operation is not what the contract describes: $reason");
        }
    }

    private static function encode(string $operation, #[\SensitiveParameter] \JsonSerializable $body): string
    {
        try {
            return Json::encode($body);
        } catch (\JsonException $e) {
            throw new \InvalidArgumentException("The request for $operation cannot be written as JSON: {$e->getMessage()}");
        }
    }

    /** @param array<string, FileUpload|string|null> $fields */
    private static function form(string $boundary, #[\SensitiveParameter] array $fields): string
    {
        // Quotes and line breaks as browsers write them (the HTML standard, multipart/form-data).
        $quote = static fn (string $text): string => '"' . strtr($text, ['"' => '%22', "\r" => '%0D', "\n" => '%0A']) . '"';
        $content = '';
        foreach ($fields as $name => $value) {
            if ($value === null) {
                continue;
            }
            $content .= "--$boundary\r\nContent-Disposition: form-data; name=" . $quote($name);
            $content .= $value instanceof FileUpload
                ? '; filename=' . $quote($value->filename) . "\r\nContent-Type: $value->contentType\r\n\r\n$value->contents\r\n"
                : "\r\n\r\n$value\r\n";
        }

        return "$content--$boundary--\r\n";
    }

    /** @param array<string, string|int|float|bool|\BackedEnum> $parameters */
    private static function path(string $template, array $parameters): string
    {
        $replacements = [];
        foreach ($parameters as $name => $value) {
            $segment = self::text($value);
            // An empty segment, or one a server resolves as a relative path, would address something else.
            if (in_array($segment, ['', '.', '..'], true)) {
                throw new \InvalidArgumentException("$name must not be '$segment'");
            }
            $replacements['{' . $name . '}'] = rawurlencode($segment);
        }

        return strtr($template, $replacements);
    }

    /** @param array<string, string|int|float|bool|\BackedEnum|null> $parameters */
    private static function query(array $parameters): string
    {
        $pairs = [];
        foreach ($parameters as $name => $value) {
            if ($value !== null) {
                $pairs[] = rawurlencode($name) . '=' . rawurlencode(self::text($value));
            }
        }

        return $pairs === [] ? '' : '?' . implode('&', $pairs);
    }

    private static function text(string|int|float|bool|\BackedEnum $value): string
    {
        return match (true) {
            is_bool($value) => $value ? 'true' : 'false',
            $value instanceof \BackedEnum => (string) $value->value,
            default => (string) $value,
        };
    }

    /** @return non-empty-string */
    private static function checkedBaseUrl(string $baseUrl): string
    {
        try {
            $uri = new Uri($baseUrl);
        } catch (InvalidUriException) {
            throw new \InvalidArgumentException('The base URL is not a URL');
        }
        if (!in_array($uri->getScheme(), ['http', 'https'], true) || ($uri->getHost() ?? '') === '') {
            throw new \InvalidArgumentException('The base URL must be an absolute http or https URL, such as https://epistola.example.com/api');
        }
        if ($uri->getQuery() !== null || $uri->getFragment() !== null || $uri->getUserInfo() !== null) {
            throw new \InvalidArgumentException('The base URL must not hold a query, a fragment or credentials');
        }

        return $uri->getScheme() . '://' . preg_replace('~^[^:]+://|/+$~', '', $baseUrl);
    }
}
