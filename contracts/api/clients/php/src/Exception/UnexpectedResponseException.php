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
}
