<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Tests\Exception;

use Epistola\Client\Contract\ContractIdentity;
use Epistola\Client\Contract\ContractMediaTypes;
use Epistola\Client\Contract\KnownProblemSlugs;
use Epistola\Client\Contract\KnownValidationCodes;
use Epistola\Client\Contract\ProblemExtensionMembers;
use Epistola\Client\Exception\ProblemDetailException;
use PHPUnit\Framework\TestCase;

/** Pins what is generated from the contract's registries, as the other clients' registry tests do. */
final class ContractRegistryTest extends TestCase
{
    public function testTheConstantsHoldTheDocumentedValues(): void
    {
        self::assertSame('https://epistola.app/errors/', KnownProblemSlugs::TYPE_BASE);
        self::assertSame('validation-error', KnownProblemSlugs::VALIDATION_ERROR);
        self::assertSame('catalog-draft-in-use', KnownProblemSlugs::CATALOG_DRAFT_IN_USE);
        self::assertSame('min-length', KnownValidationCodes::MIN_LENGTH);
        self::assertSame('X-EP-Node-Id', ContractIdentity::NODE_ID_HEADER);
        self::assertSame('epistola-contract', ContractIdentity::CONTRACT_PRODUCT);
        self::assertSame('application/vnd.epistola.v2+json', ContractMediaTypes::VENDOR_JSON);
        self::assertSame('application/vnd.epistola.v2+ndjson', ContractMediaTypes::VENDOR_NDJSON);
        self::assertSame('text-value-missing', KnownValidationCodes::TEXT_VALUE_MISSING);
        self::assertSame('text-value-unknown', KnownValidationCodes::TEXT_VALUE_UNKNOWN);
        self::assertSame('text-blank-unfilled', KnownValidationCodes::TEXT_BLANK_UNFILLED);
        self::assertCount(76, new \ReflectionClass(KnownValidationCodes::class)->getConstants());
        // 41 problem types and the type base.
        self::assertCount(42, new \ReflectionClass(KnownProblemSlugs::class)->getConstants());
    }

    /** A member the contract adds must get a property here, or be named as one that stays in `extensions`. */
    public function testEveryExtensionMemberIsSurfaced(): void
    {
        $renamed = [
            ProblemExtensionMembers::VERSION => 'missingBaseVersion',
            ProblemExtensionMembers::FINGERPRINT => 'missingBaseFingerprint',
            ProblemExtensionMembers::TENANT_KEY => 'refusedTenantKey',
            ProblemExtensionMembers::REASON => 'refusalReason',
        ];
        $inExtensionsOnly = [ProblemExtensionMembers::MISSING, ProblemExtensionMembers::RENDERING_DEFAULTS_VERSION, ProblemExtensionMembers::SUPPORTED_VERSION];

        foreach (new \ReflectionClass(ProblemExtensionMembers::class)->getConstants() as $member) {
            self::assertIsString($member);
            if (!in_array($member, $inExtensionsOnly, true)) {
                self::assertTrue(property_exists(ProblemDetailException::class, $renamed[$member] ?? $member), "$member has no property");
            }
        }
    }
}
