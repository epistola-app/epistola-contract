<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Exception;

/** The answer to a request was an error, or a redirect, which the client does not follow. */
class ApiException extends \RuntimeException implements EpistolaException
{
    /**
     * @param array<string, string> $headers by lowercase name
     * @param string $rawBody the response as received. It can hold what was sent, so mind where it is logged
     */
    public function __construct(
        public readonly int $statusCode,
        public readonly array $headers,
        #[\SensitiveParameter] public readonly string $rawBody,
        ?string $message = null,
    ) {
        parent::__construct($message ?? "Epistola answered with HTTP $statusCode", $statusCode);
    }

    /** Worth trying again later: the server is overloaded or failing, not refusing. */
    public function isTransient(): bool
    {
        return $this->statusCode === 429 || $this->statusCode >= 500 && $this->statusCode !== 501;
    }
}
