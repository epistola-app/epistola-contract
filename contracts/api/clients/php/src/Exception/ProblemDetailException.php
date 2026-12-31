<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Exception;

use Epistola\Client\Contract\KnownProblemSlugs;
use Epistola\Client\Contract\ProblemExtensionMembers;
use Epistola\Client\Model\CatalogDraftRefDto;
use Epistola\Client\Model\CatalogReadOnlyReason;
use Epistola\Client\Model\CatalogReleaseRefDto;
use Epistola\Client\Model\DataModelValidationError;
use Epistola\Client\Model\InvalidDataField;
use Epistola\Client\Model\MissingDataField;
use Epistola\Client\Model\MissingReleaseDependency;
use Epistola\Client\Model\UnreleasedCatalogDependency;
use Epistola\Client\Model\ValidationError;

/**
 * Epistola refused a request, or failed, and says why: a problem as RFC 9457 describes it.
 *
 *     match ($e->typeSlug) {
 *         KnownProblemSlugs::NOT_FOUND => …,
 *         KnownProblemSlugs::VALIDATION_ERROR => …, // $e->errors
 *         default => …,
 *     }
 *
 * What a problem type adds has a property of its own, which is empty or null for every other type.
 * Entries of an unexpected shape are left out rather than guessed at. Anything the contract adds later
 * is in {@see $extensions}.
 */
final class ProblemDetailException extends ApiException
{
    private const array BASE_MEMBERS = ['type', 'title', 'status', 'detail', 'instance', 'help'];

    /** The problem type's URI; `about:blank` when the server named none. */
    public readonly string $type;

    /** The part of {@see $type} that names an Epistola problem, such as `not-found`; null for any other type. */
    public readonly ?string $typeSlug;

    /** A short summary of the problem type. */
    public readonly string $title;

    /** The status in the problem itself, which is normally {@see $statusCode}. */
    public readonly int $problemStatus;

    /** What went wrong this time. */
    public readonly ?string $detail;

    /** A URI that identifies this occurrence. */
    public readonly ?string $instance;

    /**
     * A page that explains the problem for this operation. It names contract terms only, never a value, so
     * it can be logged or shown.
     */
    public readonly ?string $help;

    /**
     * Every member the base problem does not have, as decoded JSON, by name.
     *
     * @var array<string, mixed>
     */
    public readonly array $extensions;

    /**
     * The fields of a `validation-error`.
     *
     * @var list<ValidationError>
     */
    public array $errors {
        get => $this->entries(ProblemExtensionMembers::ERRORS, ValidationError::fromJson(...));
    }

    /**
     * The failures of a `data-model-validation-error`, by data example.
     *
     * @var array<string, list<DataModelValidationError>>
     */
    public array $validationErrors {
        get {
            $examples = $this->extensions[ProblemExtensionMembers::VALIDATION_ERRORS] ?? null;

            return $examples instanceof \stdClass
                ? array_map(static fn (mixed $failures): array => self::read($failures, DataModelValidationError::fromJson(...)), array_filter((array) $examples, is_array(...)))
                : [];
        }
    }

    /**
     * The fields a `template-data-invalid` problem misses in the data. One that is not `required` is only
     * mentioned: the template reads it, but the data is valid without it.
     *
     * @var list<MissingDataField>
     */
    public array $missingFields {
        get => $this->entries(ProblemExtensionMembers::MISSING_FIELDS, MissingDataField::fromJson(...));
    }

    /**
     * The values a `template-data-invalid` problem refuses.
     *
     * @var list<InvalidDataField>
     */
    public array $invalidFields {
        get => $this->entries(ProblemExtensionMembers::INVALID_FIELDS, InvalidDataField::fromJson(...));
    }

    /**
     * The releases a deployment lacks (`release-dependencies-missing`).
     *
     * @var list<MissingReleaseDependency>
     */
    public array $missingDependencies {
        get => $this->entries(ProblemExtensionMembers::MISSING_DEPENDENCIES, MissingReleaseDependency::fromJson(...));
    }

    /**
     * The drafts of other catalogs to release first (`release-dependencies-unreleased`).
     *
     * @var list<UnreleasedCatalogDependency>
     */
    public array $unreleasedDependencies {
        get => $this->entries(ProblemExtensionMembers::UNRELEASED_DEPENDENCIES, UnreleasedCatalogDependency::fromJson(...));
    }

    /** Why the catalog cannot be changed (`catalog-read-only`). */
    public CatalogReadOnlyReason|string|null $readOnlyReason {
        get {
            $reason = self::string($this->extensions, ProblemExtensionMembers::READ_ONLY_REASON);

            return $reason === null ? null : CatalogReadOnlyReason::tryFrom($reason) ?? $reason;
        }
    }

    /**
     * The conflicts a merge left open, each as `resourceType/resourceKey` (`merge-conflicts-unresolved`).
     *
     * @var list<string>
     */
    public array $unresolvedConflicts {
        get => $this->strings(ProblemExtensionMembers::UNRESOLVED_CONFLICTS);
    }

    /** The version of the release to get first (`merge-base-missing`). */
    public ?string $missingBaseVersion {
        get => $this->memberOf(KnownProblemSlugs::MERGE_BASE_MISSING, ProblemExtensionMembers::VERSION);
    }

    /** The fingerprint of the release to get first (`merge-base-missing`). */
    public ?string $missingBaseFingerprint {
        get => $this->memberOf(KnownProblemSlugs::MERGE_BASE_MISSING, ProblemExtensionMembers::FINGERPRINT);
    }

    /**
     * The versions a draft is behind and the request did not acknowledge (`catalog-version-behind`).
     *
     * @var list<string>
     */
    public array $behind {
        get => $this->strings(ProblemExtensionMembers::BEHIND);
    }

    /**
     * The environments that deploy the release (`release-in-use`).
     *
     * @var list<string>
     */
    public array $environments {
        get => $this->strings(ProblemExtensionMembers::ENVIRONMENTS);
    }

    /**
     * The releases of other catalogs that pin the release (`release-in-use`).
     *
     * @var list<CatalogReleaseRefDto>
     */
    public array $pinnedBy {
        get => $this->entries(ProblemExtensionMembers::PINNED_BY, CatalogReleaseRefDto::fromJson(...));
    }

    /**
     * The drafts of other catalogs that depend on the draft (`catalog-draft-in-use`).
     *
     * @var list<CatalogDraftRefDto>
     */
    public array $dependents {
        get => $this->entries(ProblemExtensionMembers::DEPENDENTS, CatalogDraftRefDto::fromJson(...));
    }

    /**
     * What only the draft holds and something else uses, as `resourceType/resourceKey` (`catalog-draft-in-use`).
     *
     * @var list<string>
     */
    public array $heldResources {
        get => $this->strings(ProblemExtensionMembers::HELD_RESOURCES);
    }

    /**
     * The variants that match the request equally well (`ambiguous-variant`).
     *
     * @var list<string>
     */
    public array $tiedVariants {
        get => $this->strings(ProblemExtensionMembers::TIED_VARIANTS);
    }

    /** The permission the caller lacks, such as `TEMPLATE_EDIT` (`forbidden`). */
    public ?string $requiredPermission {
        get => $this->memberOf(KnownProblemSlugs::FORBIDDEN, ProblemExtensionMembers::REQUIRED_PERMISSION);
    }

    /** The platform role the caller lacks, such as `TENANT_MANAGER` (`forbidden`). */
    public ?string $requiredPlatformRole {
        get => $this->memberOf(KnownProblemSlugs::FORBIDDEN, ProblemExtensionMembers::REQUIRED_PLATFORM_ROLE);
    }

    /** The tenant the refusal is about (`forbidden`). Without a required permission, the caller has no access to it at all. */
    public ?string $refusedTenantKey {
        get => $this->memberOf(KnownProblemSlugs::FORBIDDEN, ProblemExtensionMembers::TENANT_KEY);
    }

    /** Why a policy refused the request, as text for a person (`forbidden`). */
    public ?string $refusalReason {
        get => $this->memberOf(KnownProblemSlugs::FORBIDDEN, ProblemExtensionMembers::REASON);
    }

    /** @param array<string, string> $headers by lowercase name */
    private function __construct(int $statusCode, array $headers, #[\SensitiveParameter] string $rawBody, #[\SensitiveParameter] \stdClass $problem)
    {
        $members = (array) $problem;
        $this->type = self::string($members, 'type') ?: 'about:blank';
        $slug = str_starts_with($this->type, KnownProblemSlugs::TYPE_BASE) ? substr($this->type, strlen(KnownProblemSlugs::TYPE_BASE)) : '';
        $this->typeSlug = $slug === '' ? null : $slug;
        $this->title = self::string($members, 'title') ?? '';
        $this->problemStatus = is_int($members['status'] ?? null) ? $members['status'] : $statusCode;
        $this->detail = self::string($members, 'detail');
        $this->instance = self::string($members, 'instance');
        $this->help = self::string($members, 'help');
        $this->extensions = array_diff_key($members, array_flip(self::BASE_MEMBERS));

        $message = $statusCode . ' ' . ($this->title !== '' ? $this->title : 'Problem') . ($this->detail !== null ? ": $this->detail" : '');
        parent::__construct($statusCode, $headers, $rawBody, $message);
    }

    /**
     * The problem in an error response, or null when it holds none that can be read.
     *
     * @internal
     *
     * @param array<string, string> $headers by lowercase name
     */
    public static function tryParse(int $statusCode, array $headers, #[\SensitiveParameter] string $body): ?self
    {
        $mediaType = strtolower(trim(explode(';', $headers['content-type'] ?? '', 2)[0]));
        if ($mediaType !== 'application/problem+json') {
            return null;
        }
        $problem = json_decode($body);

        return $problem instanceof \stdClass ? new self($statusCode, $headers, $body, $problem) : null;
    }

    /** One member, of one problem type only: another type may use the name for something else. */
    private function memberOf(string $slug, string $member): ?string
    {
        return $this->typeSlug === $slug ? self::string($this->extensions, $member) : null;
    }

    /** @return list<string> */
    private function strings(string $member): array
    {
        $values = $this->extensions[$member] ?? null;

        return is_array($values) ? array_values(array_filter($values, is_string(...))) : [];
    }

    /**
     * @template T
     * @param callable(\stdClass): T $read
     * @return list<T>
     */
    private function entries(string $member, callable $read): array
    {
        return self::read($this->extensions[$member] ?? null, $read);
    }

    /**
     * @template T
     * @param callable(\stdClass): T $read
     * @return list<T>
     */
    private static function read(#[\SensitiveParameter] mixed $entries, callable $read): array
    {
        $result = [];
        foreach (is_array($entries) ? $entries : [] as $entry) {
            if ($entry instanceof \stdClass) {
                try {
                    $result[] = $read($entry);
                } catch (\TypeError | \UnexpectedValueException) {
                    // A malformed entry should not hide the problem it belongs to.
                }
            }
        }

        return $result;
    }

    /** @param array<array-key, mixed> $members */
    private static function string(#[\SensitiveParameter] array $members, string $name): ?string
    {
        return is_string($members[$name] ?? null) ? $members[$name] : null;
    }
}
