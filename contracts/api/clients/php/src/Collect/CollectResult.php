<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Collect;

/** What one poll gave. */
final readonly class CollectResult
{
    /**
     * @param int $count how many results the handler was given
     * @param bool $hasMore whether more are waiting, so polling again at once makes sense
     */
    public function __construct(public int $count, public bool $hasMore)
    {
    }
}
