<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Identity;

use Epistola\Client\Contract\ContractVersion;
use Epistola\Client\Identity\ClientIdentity;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class ClientIdentityTest extends TestCase
{
    public function testTheUserAgentStartsWithTheContractAndKeepsTheProductsInOrder(): void
    {
        $identity = new ClientIdentity('node-1', ['my-app' => '1.4.0', 'nextcloud' => '35.0.4']);

        self::assertSame([
            'User-Agent' => 'epistola-contract/' . ContractVersion::VERSION . ' my-app/1.4.0 nextcloud/35.0.4',
            'X-EP-Node-Id' => 'node-1',
        ], $identity->headers());
    }

    /** @param array<string, string> $products */
    #[DataProvider('unusable')]
    public function testRefusesWhatCannotBeSent(string $nodeId, array $products): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new ClientIdentity($nodeId, $products);
    }

    /** @return iterable<string, array{string, array<string, string>}> */
    public static function unusable(): iterable
    {
        yield 'blank node id' => [' ', []];
        yield 'line break in the node id' => ["n\r\nX-Evil: 1", []];
        yield 'separator in a name' => ['n', ['a/b' => '1']];
        yield 'space in a name' => ['n', ['a b' => '1']];
        yield 'blank version' => ['n', ['a' => '']];
        yield 'line break in a version' => ['n', ['a' => "1\n"]];
    }
}
