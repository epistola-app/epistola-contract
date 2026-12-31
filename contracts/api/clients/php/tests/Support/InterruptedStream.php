<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Support;

/** A stream that does something else halfway: what another process would do meanwhile. */
final class InterruptedStream
{
    /** @var list<string> */
    private static array $parts = [];

    /** @var \Closure(): void */
    private static \Closure $between;

    /** @var resource|null set by PHP */
    public $context;

    private int $next = 0;

    /**
     * @param \Closure(): void $between
     * @return resource
     */
    public static function open(string $first, \Closure $between, string $second)
    {
        self::$parts = [$first, $second];
        self::$between = $between;
        if (!in_array('interrupted', stream_get_wrappers(), true)) {
            stream_wrapper_register('interrupted', self::class);
        }
        $stream = fopen('interrupted://', 'rb');
        assert($stream !== false);

        return $stream;
    }

    public function stream_open(): bool
    {
        return true;
    }

    public function stream_seek(): bool
    {
        return $this->next === 0;
    }

    public function stream_tell(): int
    {
        return 0;
    }

    public function stream_read(): string
    {
        if ($this->next === 1) {
            (self::$between)();
        }

        return self::$parts[$this->next++] ?? '';
    }

    public function stream_eof(): bool
    {
        return $this->next >= count(self::$parts);
    }

    /** @return array<string, int> */
    public function stream_stat(): array
    {
        return [];
    }
}
