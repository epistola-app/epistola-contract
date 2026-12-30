<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Internal;

use Epistola\Client\Collect\CollectResult;

/**
 * How long to wait between polls, in milliseconds.
 *
 * @internal
 */
final readonly class PollBackoff
{
    public function __construct(private int $min, private int $max, private float $multiplier)
    {
        if ($min < 1 || $max < $min || $multiplier <= 1.0) {
            throw new \InvalidArgumentException('The intervals are at least 1 ms, the longest is not under the shortest, and the multiplier is over 1');
        }
    }

    public function after(CollectResult $result, int $interval): int
    {
        return match (true) {
            $result->hasMore => 0,
            $result->count > 0 => $this->min,
            default => $this->afterNothing($interval),
        };
    }

    /** After an empty poll or a failed one. Never under the minimum: after `hasMore` the interval is 0, and stays it. */
    public function afterNothing(int $interval): int
    {
        return min(max((int) ($interval * $this->multiplier), $this->min), $this->max);
    }
}
