<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Http;

use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\UnexpectedResponseException;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\PingRequest;
use Epistola\Client\Model\UpdateConsumerRequest;
use Epistola\Client\Tests\Support\FakeTransport;
use PHPUnit\Framework\Attributes\TestWith;
use PHPUnit\Framework\TestCase;

final class ApiClientTest extends TestCase
{
    private const string TENANT = '{"key":"acme","name":"Acme","createdAt":"2026-04-21T10:30:00Z"}';

    #[TestWith(['https://e.example/api'])]
    #[TestWith(['https://e.example/api/'])]
    #[TestWith(['HTTPS://e.example/api//'])]
    public function testKeepsTheBasePath(string $baseUrl): void
    {
        $transport = new FakeTransport(body: '{"items":[],"page":{"number":0,"size":20,"total":0,"totalPages":0}}');
        $this->client($transport, $baseUrl)->tenants()->listTenants();

        self::assertSame('https://e.example/api/tenants', $transport->requests[0]->url);
        self::assertSame('GET', $transport->requests[0]->method);
        self::assertNull($transport->requests[0]->body);
    }

    #[TestWith(['e.example/api'])]
    #[TestWith(['ftp://e.example/api'])]
    #[TestWith(['https:///api'])]
    #[TestWith(['https://user:secret@e.example/api'])]
    #[TestWith(['https://e.example/api?x=1'])]
    #[TestWith(["https://e.example/api\n"])]
    public function testRefusesABaseUrlThatIsNotOne(string $baseUrl): void
    {
        $this->expectException(\InvalidArgumentException::class);
        $this->client(new FakeTransport(), $baseUrl);
    }

    public function testEncodesPathAndQueryValues(): void
    {
        $transport = new FakeTransport(body: '{"items":[],"page":{"number":0,"size":20,"total":0,"totalPages":0}}');
        $this->client($transport)->templates()->listTemplates('a/b', '~', 'n s', 'cat', '1.0.0', q: 'a&b=ü', page: 0);

        self::assertSame('https://e.example/api/tenants/a%2Fb/catalogs/~/n%20s/cat/releases/1.0.0/templates?q=a%26b%3D%C3%BC&page=0', $transport->requests[0]->url);
    }

    #[TestWith([''])]
    #[TestWith(['.'])]
    #[TestWith(['..'])]
    public function testRefusesAPathValueThatWouldAddressSomethingElse(string $tenantKey): void
    {
        $transport = new FakeTransport();
        try {
            $this->client($transport)->tenants()->deleteTenant($tenantKey);
            self::fail('no exception');
        } catch (\InvalidArgumentException) {
            self::assertSame([], $transport->requests);
        }
    }

    public function testRefusesAHeaderValueThatWouldAddAHeader(): void
    {
        $this->expectException(\InvalidArgumentException::class);
        $this->client(new FakeTransport())->consumers()->updateConsumer('acme', 'c', new UpdateConsumerRequest(name: 'x'), ifMatch: "\"1\"\r\nX-Evil: 1");
    }

    public function testAnUpdateSendsOnlyWhatIsSetAndTheEtagItWasGiven(): void
    {
        $transport = new FakeTransport(500);
        try {
            $this->client($transport)->consumers()->updateConsumer('acme', 'c', new UpdateConsumerRequest(name: 'Billing'), ifMatch: '"7"');
        } catch (ApiException $e) {
            self::assertTrue($e->isTransient());
        }

        self::assertSame('PATCH', $transport->requests[0]->method);
        self::assertSame('{"name":"Billing"}', $transport->sentBody());
        self::assertSame('"7"', $transport->requests[0]->headers['If-Match']);
        self::assertSame('application/vnd.epistola.v2+json', $transport->requests[0]->headers['Content-Type']);
    }

    public function testAnOptionalBodyIsLeftOutAndAnEmptyOneIsAnObject(): void
    {
        $transport = new FakeTransport(body: '{"status":"up","timestamp":"2026-04-21T10:30:00Z"}');
        $this->client($transport)->system()->ping();
        self::assertNull($transport->requests[0]->body);
        self::assertSame('application/vnd.epistola.v2+json', $transport->requests[0]->headers['Content-Type']);

        $this->client($transport)->system()->ping(new PingRequest());
        self::assertSame('{}', $transport->sentBody());
    }

    public function testReturnsTheHeadersWhenAsked(): void
    {
        $transport = new FakeTransport(200, self::TENANT, ['ETag' => '"3"']);
        $response = $this->client($transport)->tenants()->getTenantWithHttpInfo('acme');

        self::assertSame('"3"', $response->etag());
        self::assertSame('acme', $response->data->key);
        self::assertNull($response->location());
    }

    #[TestWith(['<html>', 'The response to getTenant is not JSON'])]
    #[TestWith(['', 'The response to getTenant is not JSON'])]
    #[TestWith(['[]', 'The response to getTenant is not a JSON object'])]
    #[TestWith(['{"key":"acme","name":"Acme","createdAt":"tomorrow"}', 'The response to getTenant is not what the contract describes: a date-time is not in RFC 3339 form'])]
    public function testAnUnreadableSuccessIsAnException(string $body, string $message): void
    {
        $this->expectException(UnexpectedResponseException::class);
        $this->expectExceptionMessageIs($message);
        $this->client(new FakeTransport(body: $body))->tenants()->getTenant('acme');
    }

    public function testAMissingRequiredMemberIsNamedWithoutAValue(): void
    {
        try {
            $this->client(new FakeTransport(body: '{"key":"acme","secret":"value","createdAt":"2026-04-21T10:30:00Z"}'))->tenants()->getTenant('acme');
            self::fail('no exception');
        } catch (UnexpectedResponseException $e) {
            self::assertStringContainsString('($name) must be of type string, null given', $e->getMessage());
            self::assertStringNotContainsString('.php', $e->getMessage());
            self::assertNull($e->getPrevious());
        }
    }

    public function testARedirectIsNotASuccess(): void
    {
        $this->expectException(ApiException::class);
        $this->client(new FakeTransport(302, ''))->tenants()->listTenants();
    }

    private function client(FakeTransport $transport, string $baseUrl = 'https://e.example/api'): EpistolaClient
    {
        return new EpistolaClient($baseUrl, new ClientIdentity('node-1'), transport: $transport);
    }
}
