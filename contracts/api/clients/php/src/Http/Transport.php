<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Http;

use Epistola\Client\Exception\TransportException;

/**
 * Sends one HTTP request. Implement it to use the HTTP client of the application the code runs in.
 *
 * An implementation:
 *
 * - sends the method, URL, headers and body as given, and adds no `User-Agent` of its own;
 * - returns every response it receives, whatever its status, and does not follow redirects;
 * - marks its parameter `#[\SensitiveParameter]`, since the request holds the credentials. PHP does not
 *   take the attribute over from this interface;
 * - throws a {@see TransportException} when there is no response, without passing on the HTTP client's
 *   own exception, whose trace can hold the request.
 */
interface Transport
{
    /** @throws TransportException when no complete response was received */
    public function send(#[\SensitiveParameter] Request $request): Response;
}
