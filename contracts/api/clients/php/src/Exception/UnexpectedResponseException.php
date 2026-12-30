<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Exception;

/** Epistola accepted the request, but its answer is not what the contract describes. */
final class UnexpectedResponseException extends \RuntimeException implements EpistolaException
{
    public function __construct(string $message)
    {
        parent::__construct($message);
    }

    /**
     * Its reason names a member and types, never a value. The exception is not passed on as the previous
     * one, because its trace holds the response.
     *
     * @internal
     */
    public static function because(string $operation, #[\SensitiveParameter] \Throwable $e): self
    {
        $reason = $e instanceof \JsonException ? 'it is not JSON' : preg_replace('/, called in .*$/s', '', $e->getMessage());

        return new self("The response to $operation is not what the contract describes: $reason");
    }
}
