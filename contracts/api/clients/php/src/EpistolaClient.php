<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client;

use Epistola\Client\Api\ApiGroups;
use Epistola\Client\Auth\Credentials;
use Epistola\Client\Http\CurlTransport;
use Epistola\Client\Http\Transport;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Internal\ApiClient;

/**
 * The Epistola API, one group of operations per method:
 *
 *     $client = new EpistolaClient(
 *         baseUrl: 'https://epistola.example.com/api',
 *         identity: new ClientIdentity(nodeId: 'my-app', products: ['my-app' => '1.4.0']),
 *         credentials: new ApiKey($key),
 *     );
 *     $tenants = $client->tenants()->listTenants();
 *
 * Every error answer is thrown as an exception; see {@see Exception\EpistolaException}.
 */
final readonly class EpistolaClient
{
    use ApiGroups;

    private ApiClient $apiClient;

    /**
     * @param string $baseUrl where the API is, including its `/api` base path
     * @param ClientIdentity $identity who is calling; the API requires it on every request
     * @param Credentials|null $credentials null sends none, which only `ping` accepts
     * @param Transport|null $transport what sends the requests; null uses the curl extension
     *
     * @throws \InvalidArgumentException when the base URL is not an absolute http(s) URL
     */
    public function __construct(
        string $baseUrl,
        ClientIdentity $identity,
        #[\SensitiveParameter] ?Credentials $credentials = null,
        ?Transport $transport = null,
    ) {
        $this->apiClient = new ApiClient($baseUrl, $identity, $credentials, $transport ?? new CurlTransport());
    }

    private function apiClient(): ApiClient
    {
        return $this->apiClient;
    }
}
