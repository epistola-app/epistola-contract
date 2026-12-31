<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Validation;

use Epistola\Client\EpistolaClient;
use Epistola\Client\Model\ValidateTemplateDataRequest;

/**
 * Asks Epistola whether data fits, so the answer is the one a generation request would get.
 *
 * There is no need to ask before every document: the server checks the data of a generation request too,
 * and {@see ValidationFailure::fromProblem()} reads its refusal.
 */
final readonly class ServerTemplateDataValidator implements TemplateDataValidator
{
    /**
     * @param string|null $variantKey null checks the template's default variant
     * @param string|null $versionRange which releases to check against, such as `^1.4.0`; null is the latest
     * @param string|null $environmentKey checks against what this environment deploys
     */
    public function __construct(
        private EpistolaClient $client,
        private ?string $variantKey = null,
        private ?string $versionRange = null,
        private ?string $environmentKey = null,
    ) {
    }

    public function validate(
        string $tenantKey,
        string $registry,
        string $namespace,
        string $catalogKey,
        string $templateKey,
        #[\SensitiveParameter] array|\stdClass $data,
    ): array {
        $result = $this->client->templates()->validateTemplateData($tenantKey, $registry, $namespace, $catalogKey, $templateKey, new ValidateTemplateDataRequest(
            data: $data,
            variantKey: $this->variantKey,
            versionRange: $this->versionRange,
            environmentKey: $this->environmentKey,
        ));

        return $result->valid ? [] : ValidationFailure::from($result->invalidFields ?? [], $result->missingFields ?? [], $result->errors ?? []);
    }
}
