<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Exception;

use Epistola\Client\Contract\KnownProblemSlugs;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ApiException;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\CatalogReadOnlyReason;
use Epistola\Client\Tests\Support\FakeTransport;
use PHPUnit\Framework\TestCase;

final class ProblemDetailExceptionTest extends TestCase
{
    public function testReadsTheBaseMembers(): void
    {
        $e = $this->problem(404, ['type' => 'https://epistola.app/errors/not-found', 'title' => 'Not Found', 'status' => 404, 'detail' => 'No tenant acme', 'instance' => '/x', 'help' => 'https://epistola.app/errors/not-found?operation=listTenants']);

        self::assertSame(KnownProblemSlugs::NOT_FOUND, $e->typeSlug);
        self::assertSame('404 Not Found: No tenant acme', $e->getMessage());
        self::assertSame('/x', $e->instance);
        self::assertSame([], $e->extensions);
        self::assertFalse($e->isTransient());
    }

    public function testATypeFromElsewhereHasNoSlug(): void
    {
        self::assertNull($this->problem(400, ['type' => 'https://example.com/errors/not-found'])->typeSlug);
        $blank = $this->problem(503, []);
        self::assertNull($blank->typeSlug);
        self::assertSame('about:blank', $blank->type);
        self::assertSame(503, $blank->problemStatus);
        self::assertTrue($blank->isTransient());
    }

    public function testLeavesOutEntriesOfAnotherShape(): void
    {
        $e = $this->problem(400, [
            'errors' => [['field' => 'name', 'message' => 'too short', 'code' => 'min-length'], 'text', ['field' => 7], null],
            'validationErrors' => ['good' => [['path' => '/a', 'message' => 'wrong']], 'bad' => 'text'],
            'tiedVariants' => ['a', 1, 'b'],
            'missingFields' => 'text',
        ]);

        self::assertSame(['name'], array_column($e->errors, 'field'));
        self::assertSame(['good'], array_keys($e->validationErrors));
        self::assertCount(1, $e->validationErrors['good']);
        self::assertSame(['a', 'b'], $e->tiedVariants);
        self::assertSame([], $e->missingFields);
        self::assertSame([], $e->invalidFields);
    }

    public function testReadsAForbiddenMemberFromAForbiddenProblemOnly(): void
    {
        $members = ['tenantKey' => 'acme', 'reason' => 'policy', 'version' => '1.0.0'];
        $forbidden = $this->problem(403, ['type' => 'https://epistola.app/errors/forbidden'] + $members);
        $other = $this->problem(404, ['type' => 'https://epistola.app/errors/not-found'] + $members);

        self::assertSame('acme', $forbidden->refusedTenantKey);
        self::assertSame('policy', $forbidden->refusalReason);
        self::assertNull($other->refusedTenantKey);
        self::assertNull($other->refusalReason);
        self::assertNull($other->missingBaseVersion);
        self::assertSame('acme', $other->extensions['tenantKey']);
    }

    public function testKeepsAReasonItDoesNotKnow(): void
    {
        self::assertSame(CatalogReadOnlyReason::EditingDisabled, $this->problem(409, ['readOnlyReason' => 'editing-disabled'])->readOnlyReason);
        self::assertSame('archived', $this->problem(409, ['readOnlyReason' => 'archived'])->readOnlyReason);
        self::assertNull($this->problem(409, [])->readOnlyReason);
    }

    public function testAProblemThatIsNotOneIsStillAnApiException(): void
    {
        foreach (['', '<html>', '[]', '"text"'] as $body) {
            try {
                $this->request(FakeTransport::problem(502, $body));
                self::fail('no exception');
            } catch (ApiException $e) {
                self::assertNotInstanceOf(ProblemDetailException::class, $e);
                self::assertSame(502, $e->statusCode);
                self::assertSame($body, $e->rawBody);
            }
        }
    }

    /** @param array<string, mixed> $members */
    private function problem(int $status, array $members): ProblemDetailException
    {
        try {
            $this->request(FakeTransport::problem($status, json_encode((object) $members, JSON_THROW_ON_ERROR)));
        } catch (ProblemDetailException $e) {
            return $e;
        }
        self::fail('no problem was thrown');
    }

    private function request(FakeTransport $transport): void
    {
        new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: $transport)->tenants()->listTenants();
    }
}
