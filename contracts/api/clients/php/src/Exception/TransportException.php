<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Exception;

/**
 * No complete response was received, so the request may or may not have been carried out.
 *
 * It takes no previous exception: an HTTP client's own holds the request, credentials included.
 */
final class TransportException extends \RuntimeException implements EpistolaException
{
    public function __construct(string $message)
    {
        parent::__construct($message);
    }
}
