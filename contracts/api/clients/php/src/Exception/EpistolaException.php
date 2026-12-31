<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Exception;

/**
 * Everything the client throws about a request that was made:
 *
 * - {@see TransportException}: no response came;
 * - {@see ProblemDetailException}: Epistola answered with a problem and says which;
 * - {@see ApiException}: an error answer of another form, such as a proxy's. A problem is one too;
 * - {@see UnexpectedResponseException}: a success the client cannot read.
 *
 * A wrong argument, found before anything is sent, is PHP's own \InvalidArgumentException.
 */
interface EpistolaException extends \Throwable
{
}
