<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Model;

use Epistola\Client\Internal\Json;
use Epistola\Client\Model\GenerateDocumentRequest;
use Epistola\Client\Model\GenerationJobResponse;
use Epistola\Client\Model\GenerationJobStatus;
use Epistola\Client\Model\TemplateDocument;
use Epistola\Client\Model\UpdateConsumerRequest;
use Epistola\Client\Model\UpdateThemeRequest;
use Epistola\Client\Model\CatalogThemeReference;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class GeneratedModelTest extends TestCase
{
    /** Reading the contract's own example of a schema and writing it back gives the same JSON. */
    #[DataProvider('schemaExamples')]
    public function testAnExampleOfTheContractSurvivesARoundTrip(string $schema, \stdClass $example): void
    {
        $model = "Epistola\\Client\\Model\\$schema";
        $written = Json::decode(Json::encode($model::fromJson($example)));

        self::assertEquals(self::comparable($example), self::comparable($written));
    }

    /** @return iterable<string, array{string, \stdClass}> */
    public static function schemaExamples(): iterable
    {
        $spec = json_decode((string) file_get_contents(__DIR__ . '/../../build/openapi.json'));
        foreach ((array) $spec->components->schemas as $name => $schema) {
            if (($schema->example ?? null) instanceof \stdClass && class_exists("Epistola\\Client\\Model\\$name")) {
                yield $name => [$name, $schema->example];
            }
        }
    }

    public function testThereAreEnoughExamplesToMeanSomething(): void
    {
        self::assertGreaterThan(35, iterator_count((static fn () => yield from self::schemaExamples())()));
    }

    public function testKeepsAnEnumValueItDoesNotKnow(): void
    {
        $json = '{"requestId":"r","status":"%s","jobType":"single","total":1,"createdAt":"2026-04-21T10:30:00Z","added":{"by":"a newer server"}}';

        self::assertSame(GenerationJobStatus::InProgress, $this->job(sprintf($json, 'in-progress'))->status);
        $unknown = $this->job(sprintf($json, 'brand-new'));
        self::assertSame('brand-new', $unknown->status);
        self::assertStringContainsString('"status":"brand-new"', Json::encode($unknown));
    }

    public function testATemplateDocumentKeepsItsEmptyObjectsAndLists(): void
    {
        $document = '{"modelVersion":1,"root":"r","nodes":{"r":{"id":"r","type":"root","slots":[],"styles":{},"props":{"a":{},"b":[],"c":1.0}}},"slots":{},"themeRef":{"type":"inherit"}}';
        $json = Json::decode($document);
        self::assertInstanceOf(\stdClass::class, $json);

        self::assertSame($document, Json::encode(TemplateDocument::fromJson($json)));
    }

    public function testMembersThatAreNotSetAreNotSent(): void
    {
        self::assertSame('{}', Json::encode(new UpdateConsumerRequest()));
        self::assertSame('{"description":"","clearExpiresAt":false}', Json::encode(new UpdateConsumerRequest(description: '', clearExpiresAt: false)));
    }

    public function testEmptyDataIsAnObject(): void
    {
        $request = new GenerateDocumentRequest('ns', 'cat', 'tpl', [], context: []);

        self::assertSame('{"namespace":"ns","catalogKey":"cat","templateKey":"tpl","data":{},"context":{}}', Json::encode($request));
    }

    public function testAFilteredListIsStillAList(): void
    {
        $themes = array_filter([null, new CatalogThemeReference('base')]);

        // @phpstan-ignore argument.type (the point: a caller without static analysis passes this)
        self::assertSame('{"inheritsFrom":[{"key":"base"}]}', Json::encode(new UpdateThemeRequest(inheritsFrom: $themes)));
    }

    public function testKeepsAMomentToTheMicrosecond(): void
    {
        $job = $this->job('{"requestId":"r","status":"pending","jobType":"single","total":1,"createdAt":"2026-04-21T10:30:00.123456789+02:00"}');

        self::assertSame('2026-04-21T10:30:00.123456+02:00', Json::dateTime($job->createdAt));
    }

    private function job(string $json): GenerationJobResponse
    {
        $decoded = Json::decode($json);
        self::assertInstanceOf(\stdClass::class, $decoded);

        return GenerationJobResponse::fromJson($decoded);
    }

    /** Values compared by meaning: moments as moments, and an absent member equal to null. */
    private static function comparable(mixed $value): mixed
    {
        return match (true) {
            $value instanceof \stdClass => (object) array_map(self::comparable(...), array_filter((array) $value, static fn (mixed $v): bool => $v !== null)),
            is_array($value) => array_map(self::comparable(...), $value),
            is_string($value) && preg_match('/^\d{4}-\d\d-\d\dT/', $value) === 1 => new \DateTimeImmutable($value)->format('U.u'),
            default => $value,
        };
    }
}
