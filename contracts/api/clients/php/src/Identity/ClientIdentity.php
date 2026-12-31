<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Identity;

use Epistola\Client\Contract\ContractIdentity;
use Epistola\Client\Contract\ContractVersion;

/**
 * Who is calling, sent with every request:
 *
 *     new ClientIdentity(nodeId: 'intranet-1', products: ['my-app' => '1.4.0', 'nextcloud' => '35.0.4'])
 *
 *     User-Agent: epistola-contract/2.2.0 my-app/1.4.0 nextcloud/35.0.4
 *     X-EP-Node-Id: intranet-1
 */
final readonly class ClientIdentity
{
    public string $userAgent;

    /**
     * @param string $nodeId names this installation of the application. Keep it the same from one run
     *     to the next: results are divided over the nodes that collect them, and a new id is a new node.
     * @param array<string, string> $products the software that calls, as name => version, most specific first
     *
     * @throws \InvalidArgumentException when a value cannot be sent as a header
     */
    public function __construct(public string $nodeId, array $products = [])
    {
        if (trim($nodeId) === '' || preg_match('/[\x00-\x1f\x7f]/', $nodeId) === 1) {
            throw new \InvalidArgumentException('The node id must not be blank or hold control characters');
        }

        $userAgent = ContractIdentity::CONTRACT_PRODUCT . ContractIdentity::VERSION_SEPARATOR . ContractVersion::VERSION;
        foreach ($products as $name => $version) {
            foreach ([(string) $name, $version] as $part) {
                if (preg_match('~^[^\s\x00-\x1f\x7f]+$~D', $part) !== 1) {
                    throw new \InvalidArgumentException('A product name or version must not be blank or hold whitespace');
                }
            }
            if (str_contains((string) $name, ContractIdentity::VERSION_SEPARATOR)) {
                throw new \InvalidArgumentException("The product name '$name' must not hold '" . ContractIdentity::VERSION_SEPARATOR . "'");
            }
            $userAgent .= ContractIdentity::PRODUCT_SEPARATOR . $name . ContractIdentity::VERSION_SEPARATOR . $version;
        }
        $this->userAgent = $userAgent;
    }

    /** @return array<string, string> */
    public function headers(): array
    {
        return ['User-Agent' => $this->userAgent, ContractIdentity::NODE_ID_HEADER => $this->nodeId];
    }
}
