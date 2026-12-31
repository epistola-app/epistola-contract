<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Auth;

/**
 * An API key, sent as `Authorization: ApiKey <key>`. The key does not show in `var_dump()`, `print_r()`,
 * traces or errors. `var_export()` and a cast to an array do show it: PHP lets no class prevent that.
 */
final readonly class ApiKey implements Credentials
{
    private string $key;

    /** @throws \InvalidArgumentException when the key is blank or holds a character a header cannot */
    public function __construct(#[\SensitiveParameter] string $key)
    {
        $key = trim($key);
        if ($key === '') {
            throw new \InvalidArgumentException('The API key must not be blank');
        }
        if (preg_match('/^[\x21-\x7e]+$/D', $key) !== 1) {
            throw new \InvalidArgumentException('The API key holds a character that cannot be sent');
        }
        $this->key = $key;
    }

    public function authorization(): string
    {
        return 'ApiKey ' . $this->key;
    }

    /** @return array<string, string> */
    public function __debugInfo(): array
    {
        return ['key' => '(hidden)'];
    }

    /** A key is not written to a session or cache by accident, along with what holds it. */
    public function __serialize(): never
    {
        throw new \LogicException('An API key is not serialized');
    }
}
