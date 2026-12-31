<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Validation;

use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\GenerateDocumentRequest;
use Epistola\Client\Tests\Support\FakeTransport;
use Epistola\Client\Validation\ServerTemplateDataValidator;
use Epistola\Client\Validation\ValidationFailure;
use PHPUnit\Framework\TestCase;

final class ServerTemplateDataValidatorTest extends TestCase
{
    private const string FIELDS = '"missingFields":[{"path":"/number","required":true,"schema":{}},{"path":"/phone","required":false,"schema":{}}],'
        . '"invalidFields":[{"path":"/email","keyword":"format","message":"must be an email address","schema":{}}]';

    public function testDataThatFitsHasNoFailures(): void
    {
        $transport = new FakeTransport(body: '{"valid":true,"errors":[],"missingFields":[{"path":"/phone","required":false,"schema":{}}]}');

        self::assertSame([], $this->validate($transport));
        self::assertSame('{"versionRange":"^1.0.0","data":{"a":1}}', $transport->sentBody());
    }

    public function testReportsTheFieldsAndNotTheOptionalOnes(): void
    {
        $this->assertFailures(['/email' => 'format', '/number' => 'required'], $this->validate(new FakeTransport(body: '{"valid":false,"errors":[],' . self::FIELDS . '}')));
    }

    public function testFallsBackOnTheErrors(): void
    {
        $this->assertFailures(['/a' => 'type'], $this->validate(new FakeTransport(body: '{"valid":false,"errors":[{"path":"/a","message":"wrong","keyword":"type"}]}')));
    }

    public function testARefusalWithoutAFieldIsNotAnApproval(): void
    {
        $failures = $this->validate(new FakeTransport(body: '{"valid":false,"errors":[],"missingFields":[{"path":"/phone","required":false,"schema":{}}]}'));

        self::assertCount(1, $failures);
        self::assertSame('', $failures[0]->path);
    }

    public function testAGenerationRequestThatIsRefusedReadsTheSame(): void
    {
        foreach (['template-data-invalid' => 2, 'bad-request' => 0] as $slug => $count) {
            $client = $this->client(FakeTransport::problem(400, '{"type":"https://epistola.app/errors/' . $slug . '",' . self::FIELDS . '}'));
            try {
                $client->generation()->generateDocument('acme', new GenerateDocumentRequest('ns', 'cat', 'tpl', []));
                self::fail('no exception');
            } catch (ProblemDetailException $e) {
                self::assertCount($count, ValidationFailure::fromProblem($e));
            }
        }
    }

    /** @return list<ValidationFailure> */
    private function validate(FakeTransport $transport): array
    {
        return new ServerTemplateDataValidator($this->client($transport), versionRange: '^1.0.0')->validate('acme', '~', 'ns', 'cat', 'tpl', ['a' => 1]);
    }

    private function client(FakeTransport $transport): EpistolaClient
    {
        return new EpistolaClient('https://e.example/api', new ClientIdentity('n'), transport: $transport);
    }

    /**
     * @param array<string, string> $expected keyword by path
     * @param list<ValidationFailure> $failures
     */
    private function assertFailures(array $expected, array $failures): void
    {
        self::assertSame($expected, array_column($failures, 'keyword', 'path'));
    }
}
