<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

/**
 * The PHP client's conformance driver.
 *
 * Asks the conformance server what to do, does it with the client, and reports back. It asserts
 * nothing: the server judges the requests. See ../../README.md for the driver contract.
 */

use Epistola\Client\Auth\ApiKey;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model\InvalidDataField;
use Epistola\Client\Model\MissingDataField;
use Epistola\Client\Model\PingRequest;
use Epistola\Client\Model\ServerFeature;
use Epistola\Client\Model\TemplateListResponse;
use Epistola\Client\Model\TemplateSummaryDto;
use Epistola\Client\Model\ValidationError;

require __DIR__ . '/../../../clients/php/vendor/autoload.php';

// Keep partial.json in step with this list: it tells the harness which scenarios to run.
const ACTIONS = [
    'ping' => 'ping',
    'list-templates' => 'listTemplates',
    'problem' => 'problem',
];

exit(main($argv));

/** @param list<string> $argv */
function main(array $argv): int
{
    if (!isset($argv[1])) {
        fwrite(STDERR, "usage: driver.php <conformance server base url>\n");

        return 2;
    }
    // In a container on macOS the harness is not on the container's own loopback; see php.sh.
    $baseUrl = str_replace('127.0.0.1', getenv('EPISTOLA_LOOPBACK') ?: '127.0.0.1', $argv[1]);

    $instruction = control("$baseUrl/__conformance/action");
    $action = ACTIONS[$instruction->action] ?? null;
    if ($action === null) {
        fwrite(STDERR, "unknown action $instruction->action\n");

        return 2;
    }
    try {
        $action($baseUrl, $instruction->config);
        control("$baseUrl/__conformance/done", new stdClass());

        return 0;
    } catch (Throwable $e) {
        control("$baseUrl/__conformance/done", ['error' => $e::class . ': ' . $e->getMessage()]);
        fwrite(STDERR, "$e\n");

        return 1;
    }
}

// --- Actions ---

function ping(string $baseUrl, stdClass $config): void
{
    $pong = client($baseUrl, $config)->system()->ping(new PingRequest(
        name: 'Conformance Driver',
        description: 'Drives the PHP client through one conformance scenario',
        contact: 'conformance@epistola.app',
    ));

    if (isset($config->feature)) {
        report($baseUrl, ['supported' => show(in_array(ServerFeature::from($config->feature), $pong->details->features ?? [], true))]);
    }
}

function listTemplates(string $baseUrl, stdClass $config): void
{
    $templates = requestTemplates($baseUrl, $config, $config->repeat ?? 1);
    report($baseUrl, [
        'templateKeys' => implode(',', array_map(static fn (TemplateSummaryDto $t) => $t->key, $templates->items)),
        'templateDescriptions' => implode('|', array_map(static fn (TemplateSummaryDto $t) => show($t->description), $templates->items)),
    ]);
}

function requestTemplates(string $baseUrl, stdClass $config, int $times = 1): TemplateListResponse
{
    $templates = client($baseUrl, $config)->templates();
    do {
        $response = $templates->listTemplates($config->tenantKey, $config->registry, $config->namespace, $config->catalogKey, $config->release);
    } while (--$times > 0);

    return $response;
}

function problem(string $baseUrl, stdClass $config): void
{
    try {
        requestTemplates($baseUrl, $config);
        report($baseUrl, ['problemTypeSlug' => '<no exception was thrown>']);
    } catch (ProblemDetailException $e) {
        report($baseUrl, [
            'problemTypeSlug' => $e->typeSlug ?? '<null>',
            'problemStatus' => $e->statusCode,
            'problemTitle' => $e->title,
            'problemFieldErrors' => implode(',', array_map(static fn (ValidationError $f) => "$f->field:$f->message", $e->errors)),
            'problemFieldCodes' => implode(',', array_map(static fn (ValidationError $f) => "$f->field:" . show($f->code), $e->errors)),
            'problemMissingFields' => implode(',', array_map(static fn (MissingDataField $f) => "$f->path:" . show($f->required), $e->missingFields)),
            'problemInvalidFields' => implode(',', array_map(static fn (InvalidDataField $f) => "$f->path:" . show($f->keyword), $e->invalidFields)),
            'problemRequiredPermission' => show($e->requiredPermission),
            'problemRefusedTenantKey' => show($e->refusedTenantKey),
            'problemRequiredPlatformRole' => show($e->requiredPlatformRole),
            'problemRefusalReason' => show($e->refusalReason),
            'problemHelp' => show($e->help),
        ]);
    }
}

// --- Client assembly ---

/** Builds the client the way the README tells callers to. */
function client(string $baseUrl, stdClass $config): EpistolaClient
{
    $auth = $config->auth ?? 'none';

    return new EpistolaClient(
        baseUrl: "$baseUrl/api",
        identity: new ClientIdentity($config->nodeId, array_column($config->products ?? [], 'version', 'name')),
        credentials: match ($auth) {
            'none' => null,
            'api-key' => new ApiKey($config->apiKey),
        },
    );
}

// --- Reporting ---

/** A missing value, a boolean and an enum the way every driver prints them. */
function show(mixed $value): string
{
    return match (true) {
        $value === null => 'null',
        is_bool($value) => $value ? 'true' : 'false',
        $value instanceof BackedEnum => (string) $value->value,
        default => (string) $value,
    };
}

/** @param array<string, string|int> $values */
function report(string $baseUrl, array $values): void
{
    control("$baseUrl/__conformance/report", $values);
}

/** The harness's own endpoints, without the client under test. */
function control(string $url, array|stdClass|null $payload = null): mixed
{
    $options = $payload === null ? [] : ['http' => [
        'method' => 'POST',
        'header' => 'Content-Type: application/json',
        'content' => json_encode($payload, JSON_THROW_ON_ERROR),
    ]];
    $answer = file_get_contents($url, false, stream_context_create($options));
    if ($answer === false) {
        throw new RuntimeException("The conformance server did not answer $url");
    }

    return json_decode($answer);
}
