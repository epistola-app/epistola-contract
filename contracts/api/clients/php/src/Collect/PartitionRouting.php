<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Collect;

use Epistola\Client\Model\PartitionAssignment;

/**
 * Which node a result goes to, as the server decides it: by the hash of the request's routing key.
 *
 * @internal Ask a {@see ResultCollector}.
 */
final readonly class PartitionRouting
{
    private const int MAX_ATTEMPTS = 1000;

    /** @param non-empty-list<int> $mine */
    private function __construct(private int $total, private array $mine)
    {
    }

    /** Null when there is nothing to tell: no partitions, or a hash this client does not know. */
    public static function of(PartitionAssignment $assignment): ?self
    {
        return $assignment->hash === 'murmur3' && $assignment->total > 0 && $assignment->mine !== []
            ? new self($assignment->total, $assignment->mine)
            : null;
    }

    public function partitionFor(string $routingKey): int
    {
        return (int) (hexdec(hash('murmur3a', $routingKey)) & 0x7fffffff) % $this->total;
    }

    public function isMine(string $routingKey): bool
    {
        return in_array($this->partitionFor($routingKey), $this->mine, true);
    }

    /** Tries numbers until one lands here: `3:key` need not land on partition 3. */
    public function routingKeyToMe(string $key): ?string
    {
        if ($this->isMine($key)) {
            return $key;
        }
        for ($attempt = 0; $attempt < self::MAX_ATTEMPTS; $attempt++) {
            if ($this->isMine("$attempt:$key")) {
                return "$attempt:$key";
            }
        }

        return null;
    }
}
