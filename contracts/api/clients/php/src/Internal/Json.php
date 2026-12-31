<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Internal;

/**
 * Between JSON and PHP values, for the generated models.
 *
 * Objects are decoded to \stdClass, never to arrays: PHP cannot tell an empty array that was `{}` from
 * one that was `[]`, so reading a template document and writing it back would change it.
 *
 * @internal
 */
final class Json
{
    /** RFC 3339, as the contract's `date-time`. */
    private const string DATE_TIME = '/^\d{4}-\d{2}-\d{2}[Tt]\d{2}:\d{2}:\d{2}(\.\d+)?([Zz]|[+-]\d{2}:\d{2})$/D';

    /** @throws \JsonException */
    public static function encode(#[\SensitiveParameter] mixed $value): string
    {
        return json_encode($value, JSON_THROW_ON_ERROR | JSON_PRESERVE_ZERO_FRACTION | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    }

    /** @throws \JsonException */
    public static function decode(#[\SensitiveParameter] string $json): mixed
    {
        return json_decode($json, flags: JSON_THROW_ON_ERROR);
    }

    /** @throws \UnexpectedValueException when the text is not a date and time; PHP itself would accept `tomorrow` */
    public static function toDateTime(string $value): \DateTimeImmutable
    {
        if (preg_match(self::DATE_TIME, $value) !== 1) {
            throw new \UnexpectedValueException('a date-time is not in RFC 3339 form');
        }
        try {
            return new \DateTimeImmutable($value);
        } catch (\DateMalformedStringException) {
            throw new \UnexpectedValueException('a date-time does not exist');
        }
    }

    public static function dateTime(\DateTimeImmutable $value): string
    {
        return $value->format('Y-m-d\TH:i:s.uP');
    }

    /** @return array<string, mixed> */
    public static function toMap(#[\SensitiveParameter] \stdClass $object): array
    {
        return (array) $object;
    }

    /**
     * @template T
     * @param array<array-key, mixed> $items
     * @param callable(mixed): T $read
     * @return list<T>
     */
    public static function toList(#[\SensitiveParameter] array $items, callable $read): array
    {
        return array_values(array_map($read, $items));
    }

    /**
     * A list with its keys in order. After an `array_filter` they are not, and PHP would write an object.
     *
     * @template T
     * @param array<array-key, T> $items
     * @return list<T>
     */
    public static function list(#[\SensitiveParameter] array $items): array
    {
        return array_values($items);
    }
}
