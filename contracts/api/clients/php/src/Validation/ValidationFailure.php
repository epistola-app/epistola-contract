<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Validation;

use Epistola\Client\Contract\KnownProblemSlugs;
use Epistola\Client\Exception\ProblemDetailException;
use Epistola\Client\Model\InvalidDataField;
use Epistola\Client\Model\MissingDataField;
use Epistola\Client\Model\TemplateDataValidationError;

/** One reason why data does not fit a template. */
final readonly class ValidationFailure
{
    /**
     * @param string $path a JSON Pointer (RFC 6901) into the data, such as `/customer/email`; empty for all of it
     * @param string $message text for a person
     * @param string|null $keyword the JSON Schema keyword that failed, such as `required`
     */
    public function __construct(public string $path, public string $message, public ?string $keyword = null)
    {
    }

    /**
     * The same failures from a generation request the server refused (`template-data-invalid`), so an
     * application handles both alike. Empty for any other problem.
     *
     * @return list<self>
     */
    public static function fromProblem(ProblemDetailException $problem): array
    {
        return $problem->typeSlug === KnownProblemSlugs::TEMPLATE_DATA_INVALID
            ? self::from($problem->invalidFields, $problem->missingFields, [])
            : [];
    }

    /**
     * What the server reports, as failures. The fields come first, because their path is always a JSON
     * Pointer. A field that is missing but not required is no failure. Never empty: a refusal that names no
     * field must not look like an approval.
     *
     * @internal
     *
     * @param list<InvalidDataField> $invalid
     * @param list<MissingDataField> $missing
     * @param list<TemplateDataValidationError> $errors
     * @return non-empty-list<self>
     */
    public static function from(array $invalid, array $missing, array $errors): array
    {
        $failures = [];
        foreach ($invalid as $field) {
            $failures[] = new self($field->path, $field->message, $field->keyword);
        }
        foreach ($missing as $field) {
            if ($field->required) {
                $failures[] = new self($field->path, 'is required but was not supplied', 'required');
            }
        }
        if ($failures === []) {
            foreach ($errors as $error) {
                $failures[] = new self($error->path, $error->message, $error->keyword);
            }
        }

        return $failures !== [] ? $failures : [new self('', 'does not fit the template, which gave no further detail')];
    }
}
