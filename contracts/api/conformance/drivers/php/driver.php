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
use Epistola\Client\Auth\SelfSignedJwt;
use Epistola\Client\EpistolaClient;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Http\ApiResponse;
use Epistola\Client\Http\Download;
use Epistola\Client\Http\FileUpload;
use Epistola\Client\Http\PsrTransport;
use Epistola\Client\Http\Transport;
use Epistola\Client\Identity\ClientIdentity;
use Epistola\Client\Model;
use Epistola\Client\Model\ServerFeature;
use Epistola\Client\Validation\ServerTemplateDataValidator;
use GuzzleHttp\Psr7\HttpFactory;
use Symfony\Component\HttpClient\HttpClient;
use Symfony\Component\HttpClient\Psr18Client;

require __DIR__ . '/../../../clients/php/vendor/autoload.php';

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
    // `list-templates` is done by listTemplates().
    $action = lcfirst(str_replace('-', '', ucwords($instruction->action, '-')));
    if (!function_exists($action)) {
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
    $pong = client($baseUrl, $config)->system()->ping(new Model\PingRequest(
        name: 'Conformance Driver',
        description: 'Drives the PHP client through one conformance scenario',
        contact: 'conformance@epistola.app',
    ));

    if (isset($config->feature)) {
        $origins = $pong->details?->formEmbedOrigins;
        report($baseUrl, [
            'supported' => show(in_array(ServerFeature::from($config->feature), $pong->details->features ?? [], true)),
            'formEmbedOrigins' => $origins === null ? 'null' : implode(',', $origins),
        ]);
    }
}

/** Reports what the client made of the last listing. */
function listTemplates(string $baseUrl, stdClass $config): void
{
    $templates = client($baseUrl, $config)->templates();
    for ($i = 0; $i < ($config->repeat ?? 1); $i++) {
        $response = $templates->listTemplates(...release($config));
    }
    report($baseUrl, [
        'templateKeys' => join_($response->items, fn ($t) => $t->key),
        'templateDescriptions' => join_($response->items, fn ($t) => $t->description, '|'),
    ]);
}

function problem(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        client($baseUrl, $config)->templates()->listTemplates(...release($config));

        return ['problemTypeSlug' => '<no exception was thrown>'];
    }, fn (ProblemDetailException $e) => [
        'problemTitle' => $e->title,
        'problemFieldErrors' => join_($e->errors, fn ($f) => "$f->field:$f->message"),
        'problemFieldCodes' => join_($e->errors, fn ($f) => "$f->field:" . show($f->code)),
        'problemMissingFields' => join_($e->missingFields, fn ($f) => "$f->path:" . show($f->required)),
        'problemInvalidFields' => join_($e->invalidFields, fn ($f) => "$f->path:" . show($f->keyword)),
        'problemRequiredPermission' => show($e->requiredPermission),
        'problemRefusedTenantKey' => show($e->refusedTenantKey),
        'problemRequiredPlatformRole' => show($e->requiredPlatformRole),
        'problemRefusalReason' => show($e->refusalReason),
        'problemHelp' => show($e->help),
    ]);
}

function validateTemplateData(string $baseUrl, stdClass $config): void
{
    $failures = new ServerTemplateDataValidator(client($baseUrl, $config))
        ->validate($config->tenantKey, $config->registry, $config->namespace, $config->catalogKey, $config->templateKey, $config->data ?? []);
    report($baseUrl, [
        'validationFailurePaths' => $failures === [] ? '<accepted>' : join_($failures, fn ($f) => $f->path),
        'validationFailureKeywords' => $failures === [] ? '<accepted>' : join_($failures, fn ($f) => $f->keyword),
    ]);
}

// --- Collecting ---

function collect(string $baseUrl, stdClass $config): void
{
    $handled = [];
    $collector = client($baseUrl, $config)->resultCollector($config->tenantKey, function (Model\GenerationResult $result) use (&$handled, $config) {
        $handled[] = $result;
        if ($result->sequence === ($config->failHandlerOnSequence ?? null)) {
            throw new RuntimeException('conformance: deliberate handler failure');
        }
    }, $config->batchSize);
    $collector->run(
        // Otherwise a poll that fails would reach the harness as one the client chose not to make.
        onError: fn (Throwable $e) => fwrite(STDERR, "$e\n"),
        maxSeconds: $config->runForMs / 1000,
        minIntervalMs: $config->minIntervalMs,
        maxIntervalMs: $config->maxIntervalMs,
        backoffMultiplier: $config->multiplier,
    );
    report($baseUrl, [
        'resultsHandled' => count($handled),
        'statuses' => join_($handled, fn ($r) => $r->status),
        'correlationIds' => join_($handled, fn ($r) => $r->correlationId ?? ''),
        'handledSequences' => join_($handled, fn ($r) => $r->sequence),
        'partitionTotal' => $collector->partitionAssignment->total ?? -1,
        'releases' => join_($handled, fn ($r) => catalog($r) . '@' . show($r->version) . '#' . show($r->releaseId) . ':' . show($r->releaseName)),
        ...enteredDataFields($handled),
        'contexts' => join_($handled, fn ($r) => contextOf($r->context), ';'),
    ]);
}

/** One poll to learn the partitions, then what the client says of each key. The harness knows the answers. */
function routing(string $baseUrl, stdClass $config): void
{
    $collector = client($baseUrl, $config)->resultCollector($config->tenantKey, fn () => null);
    $collector->collectOnce();
    $routed = array_map($collector->routingKeyToMe(...), $config->keys);
    report($baseUrl, [
        'partitionTotal' => $collector->partitionAssignment->total ?? -1,
        'partitions' => join_($config->keys, fn ($key) => "$key:" . show($collector->partitionFor($key))),
        'routed' => join_($config->keys, fn ($key) => "$key=" . show($collector->routingKeyToMe($key))),
        'routedPartitions' => join_($routed, fn ($key) => $key === null ? null : $collector->partitionFor($key)),
        'mineFlags' => join_($config->keys, $collector->isMyPartition(...)),
    ]);
}

// --- Generation ---

/** What the scenario does not set stays null, which must stay off the wire. */
function generateDocument(string $baseUrl, stdClass $config): void
{
    sendGeneration($baseUrl, $config, new Model\GenerateDocumentRequest(
        namespace: $config->namespace,
        catalogKey: $config->catalogKey,
        templateKey: $config->templateKey,
        data: $config->data,
        registry: $config->registry ?? null,
        variantKey: $config->variantKey ?? null,
        attributes: isset($config->attributes) ? array_map(Model\VariantSelectionAttribute::fromJson(...), $config->attributes) : null,
        versionRange: $config->versionRange ?? null,
        environmentKey: $config->environmentKey ?? null,
        correlationId: $config->correlationId ?? null,
        routingKey: $config->routingKey ?? null,
        interactive: interactive($config),
        context: isset($config->context) ? (array) $config->context : null,
    ));
}

/** Asks for an item's document again, with the `data` exactly as the item's model holds it. */
function regenerateFromItem(string $baseUrl, stdClass $config): void
{
    $item = client($baseUrl, $config)->generation()->listGenerationJobItems($config->tenantKey, $config->requestId)->items[0];
    sendGeneration($baseUrl, $config, new Model\GenerateDocumentRequest(
        namespace: $config->namespace,
        catalogKey: $config->catalogKey,
        templateKey: $config->templateKey,
        data: $item->data,
        variantKey: $item->variantKey,
        versionRange: $config->versionRange ?? null,
        interactive: interactive($config),
    ));
}

function interactive(stdClass $config): ?Model\InteractiveGenerationRequest
{
    return isset($config->interactive) ? Model\InteractiveGenerationRequest::fromJson($config->interactive) : null;
}

function sendGeneration(string $baseUrl, stdClass $config, Model\GenerateDocumentRequest $request): void
{
    reporting($baseUrl, function () use ($baseUrl, $config, $request) {
        $response = client($baseUrl, $config)->generation()->generateDocumentWithHttpInfo($config->tenantKey, $request);
        $job = $response->data;

        return [
            'requestId' => show($job->requestId),
            'status' => show($job->status),
            'jobType' => show($job->jobType),
            'total' => $job->total,
            'location' => show($response->location()),
            'cancelReason' => show($job->cancelReason),
            ...interactiveFields($job->interactive),
            'interactiveMissingFields' => $job->interactive === null ? 'null' : join_($job->interactive->missingFields, fn ($f) => $f->path),
        ];
    }, fn (ProblemDetailException $e) => [
        'problemTiedVariants' => join_($e->tiedVariants),
        'problemFieldCodes' => join_($e->errors, fn ($f) => "$f->field:" . show($f->code)),
    ]);
}

/** The form a job echoes back, each member `null` when the job has none. */
function interactiveFields(?object $interactive): array
{
    return [
        'interactiveTrigger' => show($interactive?->trigger),
        'interactiveUrl' => show($interactive?->url),
        'interactiveExpiresAt' => show($interactive?->expiresAt),
        'interactiveUrlExpiresAt' => show($interactive?->urlExpiresAt),
    ];
}

/** What items say about a job created with `interactive`: why it was cancelled, and what the person entered. */
function enteredDataFields(array $entries): array
{
    return [
        'cancelReasons' => join_($entries, fn ($e) => $e->cancelReason),
        'dataMembers' => join_($entries, fn ($e) => $e->data === null ? null : members($e->data, '+'), ';'),
        'editedFields' => join_($entries, fn ($e) => $e->editedFields === null ? null : join_($e->editedFields, separator: '+'), ';'),
    ];
}

/** A `context` as `key=value` joined by `&`, by key, so every language spells it alike. */
function contextOf(?array $context): string
{
    if ($context === null) {
        return 'null';
    }
    ksort($context, SORT_STRING);

    return implode('&', array_map(fn ($key, $value) => "$key=$value", array_keys($context), $context));
}

function downloadDocument(string $baseUrl, stdClass $config): void
{
    reportBytes($baseUrl, client($baseUrl, $config)->generation()->downloadDocument($config->tenantKey, $config->documentId));
}

function previewDocument(string $baseUrl, stdClass $config): void
{
    reportBytes($baseUrl, client($baseUrl, $config)->generation()->previewDocument($config->tenantKey, new Model\PreviewDocumentRequest(
        namespace: $config->namespace,
        catalogKey: $config->catalogKey,
        templateKey: $config->templateKey,
        data: $config->data,
        registry: $config->registry ?? null,
        releaseId: $config->releaseId ?? null,
        dataHandling: isset($config->dataHandling) ? Model\PreviewDataHandling::fromJson($config->dataHandling) : null,
    )));
}

/** Asks for the texts a field offers, sending only the members the scenario sets. */
function getTextOptions(string $baseUrl, stdClass $config): void
{
    $answer = client($baseUrl, $config)->generation()->getTextOptions($config->tenantKey, new Model\TextOptionsRequest(
        $config->namespace,
        $config->catalogKey,
        $config->templateKey,
        $config->field,
        ...given($config, 'versionRange', 'data', 'tags', 'query', 'limit'),
    ));
    $values = [];
    $blanks = [];
    foreach ($answer->texts as $text) {
        foreach ($text->content as $node) {
            textNodes($node, $values, $blanks);
        }
    }
    $placeholders = [];
    foreach ($answer->texts as $text) {
        foreach ($text->placeholders as $placeholder) {
            $placeholders[] = [$text, $placeholder];
        }
    }
    report($baseUrl, [
        'release' => show($answer->release),
        'variant' => show($answer->variant),
        'language' => show($answer->language),
        'total' => $answer->total,
        'textKeys' => join_($answer->texts, fn ($t) => $t->key),
        'textCatalogs' => join_($answer->texts, fn ($t) => $t->catalog),
        'textDescriptions' => join_($answer->texts, fn ($t) => $t->description, '|'),
        'placeholders' => join_($placeholders, fn ($p) => $p[0]->key . '/' . $p[1]->id . ':' . show($p[1]->status)),
        'placeholderValues' => join_($placeholders, fn ($p) => $p[1]->value, '|'),
        'summaries' => join_($answer->texts, fn ($t) => "$t->key={$t->summary->found}+{$t->summary->missing}+{$t->summary->blanks}"),
        'references' => join_($answer->texts, fn ($t) => $t->reference->text . '@' . show($t->reference->catalog)),
        'contentValues' => implode(',', $values),
        'contentBlanks' => implode('|', $blanks),
    ]);
}

/**
 * Walks rich text depth first: each `value` node as `text/id:marks`, each `blank` node's label.
 *
 * @param list<string> $values
 * @param list<string> $blanks
 */
function textNodes(mixed $node, array &$values, array &$blanks): void
{
    if (is_array($node)) {
        $node = (object) $node;
    }
    if (!$node instanceof stdClass) {
        return;
    }
    $attrs = (object) ($node->attrs ?? []);
    $type = $node->type ?? null;
    if ($type === 'value') {
        $marks = implode('+', array_map(fn ($mark) => ((object) $mark)->type, $node->marks ?? [])) ?: 'none';
        $values[] = show($attrs->text ?? null) . '/' . show($attrs->id ?? null) . ":$marks";
    } elseif ($type === 'blank') {
        $blanks[] = show($attrs->label ?? null);
    }
    foreach ($node->content ?? [] as $child) {
        textNodes($child, $values, $blanks);
    }
}

function getGenerationJobStatus(string $baseUrl, stdClass $config): void
{
    $job = client($baseUrl, $config)->generation()->getGenerationJobStatus($config->tenantKey, $config->requestId);
    report($baseUrl, [
        'requestId' => show($job->requestId),
        'status' => show($job->status),
        'jobType' => show($job->jobType),
        'total' => $job->total,
        'completedCount' => $job->completedCount,
        'failedCount' => $job->failedCount,
        'cancelReason' => show($job->cancelReason),
        ...interactiveFields($job->interactive),
    ]);
}

function listGenerationJobItems(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->generation()
        ->listGenerationJobItems($config->tenantKey, $config->requestId, ...given($config, 'status', 'page', 'size'));
    report($baseUrl, [
        'itemIds' => join_($response->items, fn ($i) => $i->itemId),
        'statuses' => join_($response->items, fn ($i) => $i->status),
        'documentIds' => join_($response->items, fn ($i) => $i->documentId),
        'correlationIds' => join_($response->items, fn ($i) => $i->correlationId),
        ...enteredDataFields($response->items),
        'contexts' => join_($response->items, fn ($i) => contextOf($i->context), ';'),
        'total' => show($response->page->total),
    ]);
}

function listDocuments(string $baseUrl, stdClass $config): void
{
    $items = client($baseUrl, $config)->generation()
        ->listDocuments($config->tenantKey, ...given($config, 'templateKey', 'registry', 'namespace', 'catalogKey'))->items;
    report($baseUrl, [
        'catalogs' => join_($items, catalog(...)),
        'templateKeys' => join_($items, fn ($d) => $d->templateKey),
        'variantKeys' => join_($items, fn ($d) => $d->variantKey),
    ]);
}

function searchTenant(string $baseUrl, stdClass $config): void
{
    $results = client($baseUrl, $config)->search()->searchTenant(
        $config->tenantKey,
        ...given($config, 'q', 'kind', 'registry', 'namespace', 'catalogKey', 'supplied', 'changed', 'sort', 'page', 'size'),
    );
    report($baseUrl, [
        'kinds' => join_($results->items, fn ($hit) => $hit->kind),
        'keys' => join_($results->items, fn ($hit) => $hit->key),
        'names' => join_($results->items, fn ($hit) => $hit->name, '|'),
        'catalogs' => join_($results->items, fn ($hit) => join_($hit->catalogs, fn ($c) => catalog($c) . "#$c->releaseId@" . show($c->version), '+'), ';'),
        'catalogStates' => join_($results->items, fn ($hit) => join_($hit->catalogs, fn ($c) => show($c->editable) . ':' . show($c->readOnlyReason) . ':' . show($c->status), '+'), ';'),
        'variants' => join_($results->items, fn ($hit) => join_($hit->variants, fn ($v) => $v->key, '+'), ';'),
        'counts' => join_($results->counts, fn ($c) => show($c->kind) . "=$c->total"),
        'total' => show($results->page->total),
    ]);
}

// --- Images and archives ---

function listImages(string $baseUrl, stdClass $config): void
{
    $items = client($baseUrl, $config)->images()->listImages(...release($config), ...given($config, 'q'))->items;
    report($baseUrl, [
        'imageKeys' => join_($items, fn ($i) => $i->key),
        'widths' => join_($items, fn ($i) => $i->width),
        'heights' => join_($items, fn ($i) => $i->height),
        'mediaTypes' => join_($items, fn ($i) => $i->mediaType),
    ]);
}

function uploadImage(string $baseUrl, stdClass $config): void
{
    $image = client($baseUrl, $config)->images()->uploadImage(...release($config), file: upload($config), name: $config->name ?? null);
    report($baseUrl, ['imageKey' => $image->key, 'imageName' => $image->name]);
}

function upload(stdClass $config): FileUpload
{
    return new FileUpload(base64_decode($config->fileBase64, true), $config->filename, $config->fileContentType);
}

function downloadImage(string $baseUrl, stdClass $config): void
{
    reportBytes($baseUrl, client($baseUrl, $config)->images()->downloadImageContent(...release($config), imageKey: $config->imageKey));
}

function deleteImage(string $baseUrl, stdClass $config): void
{
    client($baseUrl, $config)->images()->deleteImage(...release($config), imageKey: $config->imageKey, force: $config->force ?? null);
}

function importCatalog(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, fn () => installedFields(
        client($baseUrl, $config)->catalogs()->importCatalog($config->tenantKey, upload($config), ...given($config, 'registry', 'namespace')),
    ));
}

function installCatalogRelease(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $installed = client($baseUrl, $config)->catalogs()->installCatalogRelease(...catalogAddress($config), version: $config->version);
        $release = fn ($r) => catalog($r) . "@$r->version#$r->releaseId";

        return [
            ...installedFields($installed),
            'installedDependencies' => join_($installed->installedDependencies ?? [], $release),
            'presentDependencies' => join_($installed->presentDependencies ?? [], $release),
        ];
    }, fn (ProblemDetailException $e) => [
        'problemMissingDependencies' => missingDependencies($e),
        'problemRequiredPermission' => show($e->requiredPermission),
    ]);
}

function installedFields(object $installed): array
{
    return [
        ...catalogFields($installed),
        'version' => show($installed->version),
        'newlyInstalled' => show($installed->newlyInstalled),
        'total' => show($installed->total),
    ];
}

function missingDependencies(ProblemDetailException $e): string
{
    return join_($e->missingDependencies, fn ($d) => catalog($d) . "@$d->version:" . show($d->reason));
}

function listAvailableCatalogReleases(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $releases = client($baseUrl, $config)->catalogs()->listAvailableCatalogReleases(...catalogAddress($config), ...given($config, 'page', 'size'));

        return [
            ...catalogFields($releases),
            'total' => show($releases->page->total),
            'availableComparedTo' => join_($releases->available, fn ($r) => "$r->version=" . show($r->comparedTo), ';'),
            'availableChanges' => join_($releases->available, fn ($r) => "$r->version=" . join_($r->changes, change(...), '+'), ';'),
            'availableDependencies' => join_(
                $releases->available,
                fn ($r) => "$r->version=" . join_($r->dependencies, fn ($d) => catalog($d) . "@$d->version:" . show($d->present), '+'),
                ';',
            ),
        ];
    });
}

// --- Catalogs and releases ---

function listCatalogDependencies(string $baseUrl, stdClass $config): void
{
    report($baseUrl, dependencyFields(client($baseUrl, $config)->catalogs()->listCatalogDependencies(...release($config))));
}

function updateCatalogDependencies(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->catalogs()->updateCatalogDependenciesWithHttpInfo(
        ...release($config),
        updateCatalogDependenciesRequest: Model\UpdateCatalogDependenciesRequest::fromJson((object) ['dependencies' => $config->dependencies]),
        ifMatch: $config->ifMatch ?? null,
    ), dependencyFields(...));
}

function dependencyFields(object $response): array
{
    $items = $response->items;

    return [
        'aliases' => join_($items, fn ($d) => $d->alias),
        'registries' => join_($items, fn ($d) => $d->registry),
        'namespaces' => join_($items, fn ($d) => $d->namespace),
        'catalogKeys' => join_($items, fn ($d) => $d->catalogKey),
        'versions' => join_($items, fn ($d) => $d->version),
        'releaseIds' => join_($items, fn ($d) => $d->releaseId),
        'contentHashes' => join_($items, fn ($d) => $d->contentHash),
    ];
}

function createCatalogRelease(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->catalogs()->createCatalogReleaseWithHttpInfo(
        ...catalogAddress($config),
        createCatalogReleaseRequest: new Model\CreateCatalogReleaseRequest(name: $config->name, from: $config->from ?? null),
    );
    $release = $response->data;
    report($baseUrl, [
        'version' => show($release->version),
        'releaseId' => show($release->releaseId),
        'name' => show($release->name),
        'status' => show($release->status),
        'base' => show($release->base),
        'createdFrom' => show($release->createdFrom),
        'releasedAt' => show($release->releasedAt),
        'location' => show($response->location()),
    ]);
}

function listCatalogReleases(string $baseUrl, stdClass $config): void
{
    $items = client($baseUrl, $config)->catalogs()->listCatalogReleases(...catalogAddress($config), ...given($config, 'status', 'contentHash'))->items;
    report($baseUrl, [
        'versions' => join_($items, fn ($r) => $r->version),
        'releaseIds' => join_($items, fn ($r) => $r->releaseId),
        'names' => join_($items, fn ($r) => $r->name, '|'),
        'statuses' => join_($items, fn ($r) => $r->status),
        'bases' => join_($items, fn ($r) => $r->base),
        'createdFrom' => join_($items, fn ($r) => $r->createdFrom),
        'behindCounts' => join_($items, fn ($r) => count($r->behind)),
        'contentHashes' => join_($items, fn ($r) => $r->contentHash),
    ]);
}

function getCatalogRelease(string $baseUrl, stdClass $config): void
{
    $release = client($baseUrl, $config)->catalogs()->getCatalogRelease(...release($config));
    $dependencies = $release->dependencies ?? [];
    report($baseUrl, [
        'version' => show($release->version),
        'releaseId' => show($release->releaseId),
        'name' => show($release->name),
        'status' => show($release->status),
        'releasedAt' => show($release->releasedAt),
        'fingerprint' => show($release->fingerprint),
        'contentHash' => show($release->contentHash),
        'dependencies' => join_($dependencies, fn ($d) => catalog($d) . '@' . show($d->version)),
        'dependencyAliases' => join_($dependencies, fn ($d) => $d->alias),
        'dependencyContentHashes' => join_($dependencies, fn ($d) => $d->contentHash),
        'deployedTo' => join_($release->deployedTo ?? []),
        'behind' => join_($release->behind, fn ($r) => "$r->version=" . join_($r->changes, change(...), '+'), ';'),
    ]);
}

function updateCatalogRelease(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->catalogs()->updateCatalogReleaseWithHttpInfo(
        ...release($config),
        updateCatalogReleaseRequest: new Model\UpdateCatalogReleaseRequest(name: $config->name),
        ifMatch: $config->ifMatch ?? null,
    ), fn ($release) => [
        'version' => show($release->version),
        'releaseId' => show($release->releaseId),
        'name' => show($release->name),
        'status' => show($release->status),
        'base' => show($release->base),
    ]);
}

function setCatalogReleaseThemeSettings(string $baseUrl, stdClass $config): void
{
    $release = client($baseUrl, $config)->catalogs()->updateCatalogRelease(...release($config), updateCatalogReleaseRequest: new Model\UpdateCatalogReleaseRequest(
        defaultTheme: isset($config->defaultThemeKey) ? new Model\CatalogThemeReference($config->defaultThemeKey, $config->defaultThemeCatalogKey ?? null) : null,
        clearDefaultTheme: $config->clearDefaultTheme ?? null,
        presets: isset($config->presets) ? array_map(Model\CatalogPresetDto::fromJson(...), $config->presets) : null,
    ));
    $presets = $release->presets ?? [];
    report($baseUrl, [
        'releaseId' => show($release->releaseId),
        'name' => show($release->name),
        'defaultThemeKey' => show($release->defaultTheme?->key),
        'defaultThemeCatalogKey' => show($release->defaultTheme?->catalogKey),
        'presetKeys' => join_($presets, fn ($p) => $p->key),
        'presetNames' => join_($presets, fn ($p) => $p->name, '|'),
        'presetDescriptions' => join_($presets, fn ($p) => $p->description, '|'),
    ]);
}

function previewCatalogDraftRelease(string $baseUrl, stdClass $config): void
{
    $preview = client($baseUrl, $config)->catalogs()->previewCatalogDraftRelease(...release($config));
    report($baseUrl, [
        'base' => show($preview->base),
        'changeKind' => show($preview->changeKind),
        'reasons' => join_($preview->reasons, separator: '|'),
        'needed' => show($preview->needed),
        'suggested' => show($preview->suggested),
    ]);
}

function deleteCatalogRelease(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, fn () => client($baseUrl, $config)->catalogs()->deleteCatalogRelease(...release($config)), fn (ProblemDetailException $e) => [
        'problemDependents' => join_($e->dependents, draftRef(...), '|'),
        'problemHeldResources' => join_($e->heldResources),
    ]);
}

function releaseCatalogDraft(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $response = client($baseUrl, $config)->catalogs()->releaseCatalogDraft(...release($config), releaseCatalogDraftRequest: new Model\ReleaseCatalogDraftRequest(
            ...given($config, 'version', 'notes', 'acknowledgedBehind', 'releaseDependencies'),
        ));

        return [
            'version' => show($response->release->version),
            'status' => show($response->release->status),
            'releaseId' => show($response->release->releaseId),
            'contentHash' => show($response->release->contentHash),
            'unchangedContent' => show($response->unchangedContent),
            'draftsBehind' => join_($response->draftsBehind, draftRef(...), '|'),
            'releasedDependencies' => join_($response->releasedDependencies, fn ($d) => catalog($d) . "@$d->version"),
        ];
    }, fn (ProblemDetailException $e) => [
        'problemUnreleasedDependencies' => join_($e->unreleasedDependencies, draftRef(...), '|'),
        'problemBehind' => join_($e->behind),
    ]);
}

function previewCatalogDraftMerge(string $baseUrl, stdClass $config): void
{
    $preview = client($baseUrl, $config)->catalogs()->previewCatalogDraftMerge(...release($config), version: $config->version);
    $address = fn ($r) => show($r->resourceType) . "/$r->resourceKey";
    report($baseUrl, [
        'draft' => show($preview->draft),
        'base' => show($preview->base),
        'release' => show($preview->release),
        'alreadyMerged' => show($preview->alreadyMerged),
        'resources' => join_($preview->resources, fn ($r) => $address($r) . ':' . show($r->outcome) . ':' . show($r->draftChange) . ':' . show($r->releaseChange)),
        'resourceNames' => join_($preview->resources, fn ($r) => $r->name, '|'),
        'resourceNeeds' => join_(array_filter($preview->resources, fn ($r) => ($r->needs ?? []) !== []), fn ($r) => $address($r) . '=' . join_($r->needs, separator: '+'), ';'),
        'unchanged' => show($preview->unchanged),
        'token' => show($preview->token),
        'missingBase' => $preview->missingBase === null ? 'null' : "{$preview->missingBase->version}@{$preview->missingBase->fingerprint}",
        'missingBaseContentHash' => show($preview->missingBase?->contentHash),
    ]);
}

function getCatalogDraftMergeSides(string $baseUrl, stdClass $config): void
{
    $sides = client($baseUrl, $config)->catalogs()->getCatalogDraftMergeSides(...release($config), version: $config->version, entry: $config->entry);
    $side = fn ($content) => $content === null ? 'null' : show($content->type ?? null) . '/' . show($content->key ?? null) . ':' . show($content->name ?? null);
    report($baseUrl, [
        'entry' => show($sides->entry),
        'mergeBase' => show($sides->mergeBase),
        'token' => show($sides->token),
        'base' => $side($sides->base),
        'draft' => $side($sides->draft),
        'release' => $side($sides->release),
        'draftMembers' => $sides->draft === null ? 'null' : members($sides->draft),
    ]);
}

function mergeIntoCatalogDraft(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $merged = client($baseUrl, $config)->catalogs()->mergeIntoCatalogDraft(...release($config), mergeIntoCatalogDraftRequest: Model\MergeIntoCatalogDraftRequest::fromJson(
            (object) ['release' => $config->version, ...given($config, 'resolutions', 'mergedContent', 'expectedToken')],
        ));

        return [
            'release' => show($merged->release),
            'taken' => join_($merged->taken),
            'removed' => join_($merged->removed),
            'kept' => join_($merged->kept),
            'merged' => join_($merged->merged ?? []),
        ];
    }, fn (ProblemDetailException $e) => [
        'problemUnresolvedConflicts' => join_($e->unresolvedConflicts),
        'problemReadOnlyReason' => show($e->readOnlyReason),
        'problemMissingBase' => $e->missingBaseVersion === null ? 'null' : "$e->missingBaseVersion@$e->missingBaseFingerprint",
    ]);
}

function getCatalogChanges(string $baseUrl, stdClass $config): void
{
    report($baseUrl, changeFields(client($baseUrl, $config)->catalogs()->getCatalogChanges(...release($config))));
}

function markCatalogReady(string $baseUrl, stdClass $config): void
{
    report($baseUrl, changeFields(client($baseUrl, $config)->catalogs()->markCatalogReady(...release($config))));
}

function changeFields(object $changes): array
{
    return [
        'base' => show($changes->base),
        'releasable' => show($changes->releasable),
        'dependenciesChanged' => show($changes->dependenciesChanged),
        'changes' => join_($changes->changes, change(...)),
        'mergedForReview' => join_(array_filter($changes->changes, fn ($c) => $c->mergedForReview === true), fn ($c) => show($c->type) . "/$c->key"),
        'catalogChanges' => join_($changes->catalogChanges, change(...)),
    ];
}

// --- Release registries ---

function listReleaseRegistries(string $baseUrl, stdClass $config): void
{
    $registries = client($baseUrl, $config)->catalogs()->listReleaseRegistries($config->tenantKey);
    report($baseUrl, ['registries' => join_($registries->items, fn ($r) => "$r->name:" . show($r->kind))]);
}

function listRegistryReleases(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $releases = client($baseUrl, $config)->catalogs()->listRegistryReleases(...catalogAddress($config), name: $config->name);

        return [
            'releaseRegistry' => show($releases->releaseRegistry),
            ...catalogFields($releases),
            'releases' => join_($releases->items, fn ($r) => "$r->version:" . show($r->fingerprint) . ':' . show($r->releaseId) . ':'
                . ($r->base === null ? 'null' : "{$r->base->version}@" . show($r->base->fingerprint))),
            'contentHashes' => join_($releases->items, fn ($r) => $r->contentHash),
            'baseContentHashes' => join_($releases->items, fn ($r) => $r->base?->contentHash),
        ];
    });
}

function installRegistryRelease(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, fn () => installedFields(
        client($baseUrl, $config)->catalogs()->installRegistryRelease(...catalogAddress($config), name: $config->name, version: $config->version),
    ));
}

function publishReleaseToRegistry(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $published = client($baseUrl, $config)->catalogs()
            ->publishReleaseToRegistry(...release($config), publishReleaseToRegistryRequest: new Model\PublishReleaseToRegistryRequest(to: $config->to));

        return [
            'status' => show($published->status),
            'releaseRegistry' => show($published->releaseRegistry),
            'version' => show($published->version),
            'digest' => show($published->digest),
        ];
    });
}

// --- Tenants and environments ---

function updateTenant(string $baseUrl, stdClass $config): void
{
    conditionalUpdate(
        $baseUrl,
        fn () => client($baseUrl, $config)->tenants()->updateTenantWithHttpInfo($config->tenantKey, new Model\UpdateTenantRequest(name: $config->name), $config->ifMatch ?? null),
        fn ($tenant) => ['key' => show($tenant->key), 'name' => show($tenant->name)],
    );
}

function createEnvironment(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->environments()
        ->createEnvironmentWithHttpInfo($config->tenantKey, new Model\CreateEnvironmentRequest(...given($config, 'key', 'name', 'production')));
    report($baseUrl, [...environmentFields($response->data), 'location' => show($response->location())]);
}

function updateEnvironment(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->environments()->updateEnvironmentWithHttpInfo(
        $config->tenantKey,
        $config->environmentKey,
        new Model\UpdateEnvironmentRequest(...given($config, 'name', 'production')),
        $config->ifMatch ?? null,
    ), environmentFields(...));
}

function environmentFields(object $environment): array
{
    return ['key' => show($environment->key), 'name' => show($environment->name), 'production' => show($environment->production)];
}

function deployCatalogRelease(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, function () use ($baseUrl, $config) {
        $deployment = client($baseUrl, $config)->environments()
            ->deployCatalogRelease(...release($config), ...given($config, 'includeDependencies', 'replace'), environmentKey: $config->environmentKey);

        return [
            ...catalogFields($deployment),
            'releaseId' => show($deployment->releaseId),
            'status' => show($deployment->status),
            'version' => show($deployment->version),
            'releaseName' => show($deployment->releaseName),
            'lastUsedAt' => show($deployment->lastUsedAt),
            'documentsRequested' => show($deployment->documentsRequested),
        ];
    }, fn (ProblemDetailException $e) => ['problemMissingDependencies' => missingDependencies($e)]);
}

function undeployCatalogRelease(string $baseUrl, stdClass $config): void
{
    client($baseUrl, $config)->environments()->undeployCatalogRelease(...release($config), environmentKey: $config->environmentKey);
}

function listEnvironmentDeployments(string $baseUrl, stdClass $config): void
{
    $items = client($baseUrl, $config)->environments()->listEnvironmentDeployments($config->tenantKey, $config->environmentKey)->items;
    report($baseUrl, [
        'registries' => join_($items, fn ($d) => $d->registry),
        'catalogKeys' => join_($items, fn ($d) => $d->catalogKey),
        'releaseIds' => join_($items, fn ($d) => $d->releaseId),
        'statuses' => join_($items, fn ($d) => $d->status),
        'versions' => join_($items, fn ($d) => $d->version),
        'releaseNames' => join_($items, fn ($d) => $d->releaseName, '|'),
        'deployedAt' => join_($items, fn ($d) => $d->deployedAt),
        'lastUsedAt' => join_($items, fn ($d) => $d->lastUsedAt),
        'documentsRequested' => join_($items, fn ($d) => $d->documentsRequested),
    ]);
}

function listDeploymentHistory(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->environments()->listDeploymentHistory($config->tenantKey, $config->environmentKey, ...given($config, 'page', 'size'));
    report($baseUrl, [
        'catalogKeys' => join_($response->items, fn ($e) => $e->catalogKey),
        'actions' => join_($response->items, fn ($e) => $e->action),
        'releaseIds' => join_($response->items, fn ($e) => $e->releaseId),
        'statuses' => join_($response->items, fn ($e) => $e->status),
        'versions' => join_($response->items, fn ($e) => $e->version),
        'releaseNames' => join_($response->items, fn ($e) => $e->releaseName, '|'),
        'changedAt' => join_($response->items, fn ($e) => $e->changedAt),
        'changedBy' => join_($response->items, fn ($e) => $e->changedBy, '|'),
        'total' => show($response->page->total),
    ]);
}

// --- Templates, variants and stencils ---

function getTemplate(string $baseUrl, stdClass $config): void
{
    $template = client($baseUrl, $config)->templates()->getTemplate(...release($config), templateKey: $config->templateKey);
    report($baseUrl, [
        'key' => show($template->key),
        'themeKey' => show($template->theme?->key),
        'themeCatalogKey' => show($template->theme?->catalogKey),
    ]);
}

function createTemplate(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->templates()->createTemplateWithHttpInfo(...release($config), createTemplateRequest: new Model\CreateTemplateRequest(
        ...given($config, 'key', 'name', 'description'),
        ...dataContract($config),
    ));
    report($baseUrl, [...templateFields($response->data), 'location' => show($response->location())]);
}

function updateTemplate(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->templates()->updateTemplateWithHttpInfo(
        ...release($config),
        templateKey: $config->templateKey,
        updateTemplateRequest: new Model\UpdateTemplateRequest(...dataContract($config)),
        ifMatch: $config->ifMatch ?? null,
    ), templateFields(...));
}

/** The data model is free-form JSON, passed as a caller holding that JSON would. */
function dataContract(stdClass $config): array
{
    $contract = given($config, 'dataModel', 'checkFormats');
    if (isset($config->dataExamples)) {
        $contract['dataExamples'] = array_map(Model\DataExampleDto::fromJson(...), $config->dataExamples);
    }

    return $contract;
}

/** `dataModelMembers` tells `{}` from null. */
function templateFields(object $template): array
{
    $dataModel = $template->dataModel;

    return [
        'key' => show($template->key),
        'dataModelMembers' => $dataModel === null ? 'null' : members($dataModel),
        'dataModelType' => show($dataModel->type ?? null),
        'dataModelRequired' => is_array($dataModel->required ?? null) ? join_($dataModel->required) : 'null',
        'dataExampleKeys' => join_($template->dataExamples ?? [], fn ($e) => $e->key),
        'checkFormats' => show($template->checkFormats),
    ];
}

function markTemplateReady(string $baseUrl, stdClass $config): void
{
    $template = client($baseUrl, $config)->templates()->markTemplateReady(...release($config), templateKey: $config->templateKey);
    report($baseUrl, [
        'key' => show($template->key),
        'name' => show($template->name),
        'variantKeys' => join_($template->variants, fn ($v) => $v->key),
        'variantStatuses' => join_($template->variants, fn ($v) => $v->status),
    ]);
}

function getTemplateDataContract(string $baseUrl, stdClass $config): void
{
    $schema = client($baseUrl, $config)->templates()->getTemplateDataContract(...release($config), templateKey: $config->templateKey);
    report($baseUrl, [
        'members' => members($schema),
        'defs' => ($schema->{'$defs'} ?? null) instanceof stdClass ? members($schema->{'$defs'}) : 'null',
        'schemaDialect' => show($schema->{'$schema'} ?? null),
    ]);
}

function getVariantContent(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->variants()
        ->getVariantContentWithHttpInfo(...release($config), templateKey: $config->templateKey, variantKey: $config->variantKey);
    $content = $response->data;
    report($baseUrl, [
        'variantKey' => show($content->variantKey),
        'templateModelRoot' => show($content->templateModel->root),
        'status' => show($content->status),
        'lastModified' => show($content->lastModified),
        'readyAt' => show($content->readyAt),
        'etag' => show($response->etag()),
    ]);
}

function updateVariantContent(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, fn () => ['variantKey' => show(client($baseUrl, $config)->variants()->updateVariantContent(
        ...release($config),
        templateKey: $config->templateKey,
        variantKey: $config->variantKey,
        updateVariantContentRequest: new Model\UpdateVariantContentRequest(oneNodeModel()),
        ifMatch: $config->ifMatch ?? null,
    )->variantKey)]);
}

function oneNodeModel(): Model\TemplateDocument
{
    return new Model\TemplateDocument(
        modelVersion: 1,
        root: 'root',
        nodes: ['root' => new Model\Node(id: 'root', type: 'root', slots: [])],
        slots: [],
        themeRef: new Model\ThemeRef(type: 'inherit'),
    );
}

function markVariantReady(string $baseUrl, stdClass $config): void
{
    $content = client($baseUrl, $config)->variants()->markVariantReady(...release($config), templateKey: $config->templateKey, variantKey: $config->variantKey);
    report($baseUrl, [
        'variantKey' => show($content->variantKey),
        'status' => show($content->status),
        'lastModified' => show($content->lastModified),
        'readyAt' => show($content->readyAt),
    ]);
}

function getStencilContent(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->stencils()->getStencilContentWithHttpInfo(...release($config), stencilKey: $config->stencilKey);
    $content = $response->data;
    report($baseUrl, [
        'stencilKey' => show($content->stencilKey),
        'contentRoot' => show($content->content->root),
        'parameterSchemaType' => show($content->parameterSchema->type ?? null),
        'status' => show($content->status),
        'lastModified' => show($content->lastModified),
        'readyAt' => show($content->readyAt),
        'etag' => show($response->etag()),
    ]);
}

function updateStencilContent(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->stencils()->updateStencilContentWithHttpInfo(
        ...release($config),
        stencilKey: $config->stencilKey,
        updateStencilContentRequest: new Model\UpdateStencilContentRequest(content: oneNodeModel(), parameterSchema: $config->parameterSchema ?? null),
        ifMatch: $config->ifMatch ?? null,
    );
    report($baseUrl, [
        'stencilKey' => show($response->data->stencilKey),
        'status' => show($response->data->status),
        'readyAt' => show($response->data->readyAt),
        'etag' => show($response->etag()),
    ]);
}

function markStencilReady(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->stencils()->markStencilReady(...release($config), stencilKey: $config->stencilKey);
    report($baseUrl, [
        'stencilKey' => show($response->stencil->stencilKey),
        'status' => show($response->stencil->status),
        'readyAt' => show($response->stencil->readyAt),
        'parameterSchemaType' => show($response->stencil->parameterSchema->type ?? null),
        'notFitting' => join_($response->notFitting, fn ($u) => "$u->templateKey/$u->variantKey:" . show($u->fits)),
        'notFittingProblems' => join_($response->notFitting, fn ($u) => join_($u->problems, separator: '|'), ';'),
    ]);
}

function listStencilUsage(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->stencils()->listStencilUsage(...release($config), ...given($config, 'page', 'size'), stencilKey: $config->stencilKey);
    report($baseUrl, [
        'templateKeys' => join_($response->items, fn ($u) => $u->templateKey),
        'templateNames' => join_($response->items, fn ($u) => $u->templateName, '|'),
        'variantKeys' => join_($response->items, fn ($u) => $u->variantKey),
        'fits' => join_($response->items, fn ($u) => $u->fits),
        'problems' => join_($response->items, fn ($u) => join_($u->problems, separator: '|'), ';'),
        'pageNumber' => show($response->page->number),
        'total' => show($response->page->total),
    ]);
}

// --- Themes ---

function createTheme(string $baseUrl, stdClass $config): void
{
    reportTheme($baseUrl, client($baseUrl, $config)->themes()->createTheme(...release($config), createThemeRequest: new Model\CreateThemeRequest(
        key: $config->themeKey,
        name: $config->name,
        documentStyles: isset($config->color) ? ['color' => $config->color] : null,
        inheritsFrom: inheritsFrom($config),
    )));
}

function updateThemeInheritance(string $baseUrl, stdClass $config): void
{
    reportTheme($baseUrl, client($baseUrl, $config)->themes()->updateTheme(
        ...release($config),
        themeKey: $config->themeKey,
        updateThemeRequest: new Model\UpdateThemeRequest(...given($config, 'clearPageSettings', 'clearSpacingUnit'), inheritsFrom: inheritsFrom($config)),
    ));
}

function inheritsFrom(stdClass $config): ?array
{
    return isset($config->inheritsFrom) ? array_map(Model\CatalogThemeReference::fromJson(...), $config->inheritsFrom) : null;
}

function reportTheme(string $baseUrl, object $theme): void
{
    report($baseUrl, [
        'key' => show($theme->key),
        'inheritsFrom' => join_($theme->inheritsFrom ?? [], fn ($base) => $base->catalogKey === null ? $base->key : "$base->catalogKey/$base->key"),
    ]);
}

function getResolvedTheme(string $baseUrl, stdClass $config): void
{
    $resolved = client($baseUrl, $config)->themes()->getResolvedTheme(...release($config), themeKey: $config->themeKey);
    $sources = array_map(fn ($pointer, $index) => "$pointer=$index", array_keys($resolved->sources), $resolved->sources);
    sort($sources, SORT_STRING);
    report($baseUrl, [
        'key' => show($resolved->theme->key),
        'color' => show($resolved->theme->documentStyles->color ?? null),
        'chain' => join_($resolved->chain, fn ($t) => catalog($t) . '@' . show($t->version) . "/$t->themeKey"),
        'sources' => join_($sources),
    ]);
}

// --- Data types ---

function listDataTypes(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->dataTypes()->listDataTypes(...release($config), ...given($config, 'q', 'tag', 'page', 'size'));
    report($baseUrl, [
        'keys' => join_($response->items, fn ($d) => $d->key),
        'names' => join_($response->items, fn ($d) => $d->name, '|'),
        'descriptions' => join_($response->items, fn ($d) => $d->description, '|'),
        'statuses' => join_($response->items, fn ($d) => $d->status),
        'pageNumber' => show($response->page->number),
        'total' => show($response->page->total),
    ]);
}

function createDataType(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->dataTypes()->createDataTypeWithHttpInfo(...release($config), createDataTypeRequest: new Model\CreateDataTypeRequest(
        ...given($config, 'key', 'name', 'schema', 'description'),
        dataExamples: dataTypeExamples($config),
    ));
    report($baseUrl, [...dataTypeFields($response->data), 'location' => show($response->location())]);
}

function getDataType(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->dataTypes()->getDataTypeWithHttpInfo(...release($config), dataTypeKey: $config->dataTypeKey);
    report($baseUrl, [...dataTypeFields($response->data), 'etag' => show($response->etag())]);
}

function updateDataType(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->dataTypes()->updateDataTypeWithHttpInfo(
        ...release($config),
        dataTypeKey: $config->dataTypeKey,
        updateDataTypeRequest: new Model\UpdateDataTypeRequest(...given($config, 'name', 'schema'), dataExamples: dataTypeExamples($config)),
        ifMatch: $config->ifMatch ?? null,
    ), dataTypeFields(...));
}

function deleteDataType(string $baseUrl, stdClass $config): void
{
    reporting($baseUrl, fn () => client($baseUrl, $config)->dataTypes()->deleteDataType(...release($config), dataTypeKey: $config->dataTypeKey));
}

function markDataTypeReady(string $baseUrl, stdClass $config): void
{
    report($baseUrl, dataTypeFields(client($baseUrl, $config)->dataTypes()->markDataTypeReady(...release($config), dataTypeKey: $config->dataTypeKey)));
}

function listDataTypeUsage(string $baseUrl, stdClass $config): void
{
    $response = client($baseUrl, $config)->dataTypes()->listDataTypeUsage(...release($config), ...given($config, 'page', 'size'), dataTypeKey: $config->dataTypeKey);
    report($baseUrl, [
        'resourceTypes' => join_($response->items, fn ($u) => $u->resourceType),
        'resourceKeys' => join_($response->items, fn ($u) => $u->resourceKey),
        'resourceNames' => join_($response->items, fn ($u) => $u->resourceName, '|'),
        'narrowed' => join_($response->items, fn ($u) => $u->narrowed),
        'pageNumber' => show($response->page->number),
        'total' => show($response->page->total),
    ]);
}

/** @return list<Model\DataTypeExampleDto>|null */
function dataTypeExamples(stdClass $config): ?array
{
    return isset($config->dataExamples)
        ? array_map(fn ($e) => new Model\DataTypeExampleDto(key: $e->key, name: $e->name, data: $e->data), $config->dataExamples)
        : null;
}

/** Each example's data by its JSON kind, as the client typed it. */
function dataTypeFields(object $dataType): array
{
    $examples = $dataType->dataExamples ?? [];

    return [
        'key' => show($dataType->key),
        'name' => show($dataType->name),
        'status' => show($dataType->status),
        'schemaMembers' => members($dataType->schema),
        'schemaType' => show($dataType->schema->type ?? null),
        'dataExampleKeys' => join_($examples, fn ($e) => $e->key),
        'dataExampleKinds' => join_($examples, fn ($e) => match (get_debug_type($e->data)) {
            'null' => 'null',
            'array' => 'array',
            'stdClass' => 'object',
            'int', 'float' => 'number',
            'bool' => 'boolean',
            'string' => 'string',
        }),
    ];
}

// --- Attributes, code lists and consumers ---

function updateCodeListEntryHidden(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->codeLists()->updateCodeListEntryHiddenWithHttpInfo(
        ...release($config),
        codeListKey: $config->codeListKey,
        code: $config->code,
        updateCodeListEntryHiddenRequest: new Model\UpdateCodeListEntryHiddenRequest(hidden: $config->hidden),
        ifMatch: $config->ifMatch ?? null,
    ), fn ($entry) => ['code' => show($entry->code), 'hidden' => show($entry->hidden)]);
}

function updateAttribute(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->attributes()->updateAttributeWithHttpInfo(
        ...release($config),
        attributeKey: $config->attributeKey,
        updateAttributeRequest: Model\UpdateAttributeRequest::fromJson((object) given($config, 'allowedValues', 'codeListBinding', 'clearCodeListBinding')),
        ifMatch: $config->ifMatch ?? null,
    ), fn ($attribute) => [
        'key' => show($attribute->key),
        'allowedValues' => join_($attribute->allowedValues ?? []),
        'codeListBinding' => $attribute->codeListBinding === null ? 'null' : show($attribute->codeListBinding->catalogKey) . "/{$attribute->codeListBinding->key}",
    ]);
}

function updateConsumer(string $baseUrl, stdClass $config): void
{
    conditionalUpdate($baseUrl, fn () => client($baseUrl, $config)->consumers()->updateConsumerWithHttpInfo(
        $config->tenantKey,
        $config->consumerId,
        Model\UpdateConsumerRequest::fromJson((object) given($config, 'name', 'description', 'clearExpiresAt', 'grantedPermissions')),
        $config->ifMatch ?? null,
    ), fn ($consumer) => [
        'id' => show($consumer->id),
        'name' => show($consumer->name),
        'lastModified' => show($consumer->lastModified),
    ]);
}

// --- What the actions share ---

/** The parameters that address a catalog, by name. */
function catalogAddress(stdClass $config): array
{
    return ['tenantKey' => $config->tenantKey, 'registry' => $config->registry, 'namespace' => $config->namespace, 'catalogKey' => $config->catalogKey];
}

/** The parameters that address a release, by name. */
function release(stdClass $config): array
{
    return [...catalogAddress($config), 'release' => $config->release];
}

/** The arguments the scenario sets, by name. The others are not passed at all. */
function given(stdClass $config, string ...$names): array
{
    return array_filter(array_intersect_key((array) $config, array_flip($names)), fn ($value) => $value !== null);
}

/**
 * Reports what the call returns, or the problem the server answered with. Any other failure is the
 * scenario's.
 *
 * @param callable(): ?array $call null reports nothing
 * @param (callable(ProblemDetailException): array)|null $extra what else to report about a problem
 */
function reporting(string $baseUrl, callable $call, ?callable $extra = null): void
{
    try {
        $values = $call();
    } catch (ProblemDetailException $e) {
        $values = ['problemTypeSlug' => $e->typeSlug ?? '<null>', 'problemStatus' => $e->statusCode, ...($extra === null ? [] : $extra($e))];
    }
    if ($values !== null) {
        report($baseUrl, $values);
    }
}

/**
 * Reports what an update answered, with its `ETag` exactly as received.
 *
 * @param callable(): ApiResponse $call
 */
function conditionalUpdate(string $baseUrl, callable $call, callable $fields): void
{
    reporting($baseUrl, function () use ($call, $fields) {
        $response = $call();

        return [...$fields($response->data), 'etag' => show($response->etag())];
    });
}

function reportBytes(string $baseUrl, Download $download): void
{
    $bytes = $download->contents();
    report($baseUrl, ['byteLength' => strlen($bytes), 'sha256' => hash('sha256', $bytes)]);
}

function catalog(object $of): string
{
    return show($of->registry) . '/' . show($of->namespace) . '/' . show($of->catalogKey);
}

function catalogFields(object $of): array
{
    return ['registry' => show($of->registry), 'namespace' => show($of->namespace), 'catalogKey' => show($of->catalogKey)];
}

function draftRef(object $draft): string
{
    return catalog($draft) . '#' . show($draft->releaseId) . '=' . show($draft->releaseName);
}

function change(object $change): string
{
    return show($change->type) . '/' . show($change->key) . ':' . show($change->change);
}

/** The names of an object's members, sorted. */
function members(array|stdClass $object, string $separator = ','): string
{
    $names = array_keys((array) $object);
    sort($names, SORT_STRING);

    return implode($separator, $names);
}

// --- Client assembly ---

/** Builds the client the way the README tells callers to. */
function client(string $baseUrl, stdClass $config): EpistolaClient
{
    $auth = $config->auth ?? 'none';

    return new EpistolaClient(
        baseUrl: "$baseUrl/api",
        identity: new ClientIdentity($config->nodeId, array_column($config->products ?? [], 'version', 'name')),
        transport: transport(),
        credentials: match ($auth) {
            'none' => null,
            'api-key' => new ApiKey($config->apiKey),
            'jwt' => new SelfSignedJwt($config->consumerId, $config->privateKeyPem, $config->tokenLifetimeSeconds),
        },
    );
}

/** EPISTOLA_TRANSPORT runs the suite over another HTTP client: a host's own must send the same requests. */
function transport(): ?Transport
{
    $factory = new HttpFactory();

    return match ($name = getenv('EPISTOLA_TRANSPORT') ?: 'curl') {
        'curl' => null,
        'guzzle' => new PsrTransport(new GuzzleHttp\Client(), $factory, $factory),
        'symfony' => new PsrTransport(new Psr18Client(HttpClient::create(['max_redirects' => 0]), $factory, $factory), $factory, $factory),
        default => throw new InvalidArgumentException("Unknown transport $name"),
    };
}

// --- Reporting ---

/** Each item's value as text, joined. */
function join_(array $items, ?callable $value = null, string $separator = ','): string
{
    return implode($separator, array_map(fn ($item) => show($value === null ? $item : $value($item)), array_values($items)));
}

/** A missing value, a boolean, an enum and a moment the way every driver prints them. */
function show(mixed $value): string
{
    return match (true) {
        $value === null => 'null',
        is_bool($value) => $value ? 'true' : 'false',
        $value instanceof BackedEnum => (string) $value->value,
        $value instanceof DateTimeImmutable => str_replace('.000Z', 'Z', $value->setTimezone(new DateTimeZone('UTC'))->format('Y-m-d\TH:i:s.v\Z')),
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
