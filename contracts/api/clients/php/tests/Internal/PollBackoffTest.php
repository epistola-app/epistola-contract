<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Internal;

use Epistola\Client\Collect\CollectResult;
use Epistola\Client\Internal\PollBackoff;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

final class PollBackoffTest extends TestCase
{
    public function testWaitsLongerWhileThereIsNothing(): void
    {
        $backoff = new PollBackoff(1000, 30_000, 3.0);
        $nothing = new CollectResult(0, false);

        self::assertSame(3000, $backoff->after($nothing, 1000));
        self::assertSame(30_000, $backoff->after($nothing, 27_000));
        self::assertSame(1000, $backoff->after(new CollectResult(2, false), 27_000));
        self::assertSame(0, $backoff->after(new CollectResult(2, true), 27_000));
        self::assertSame(1000, $backoff->after($nothing, 0), 'after a burst it must not keep polling at once');
    }

    #[TestWith([0, 10, 2.0])]
    #[TestWith([10, 9, 2.0])]
    #[TestWith([10, 10, 1.0])]
    public function testRefusesIntervalsThatMakeNoSense(int $min, int $max, float $multiplier): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new PollBackoff($min, $max, $multiplier);
    }
}
