<?php

// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

declare(strict_types=1);

namespace Epistola\Client\Validation;

use Epistola\Client\Exception\EpistolaException;

/**
 * Tells whether data fits a template before a document is asked for. {@see ServerTemplateDataValidator}
 * asks Epistola. Implement this to check in your own process, with a JSON Schema library of your choice.
 *
 * An implementation reports each path as a JSON Pointer, whatever its library reports, and leaves the
 * data's values out of its messages, because they are shown and logged.
 */
interface TemplateDataValidator
{
    /**
     * @param string $registry the registry of the template's catalog, or `~` for the server's default
     * @param array<string, mixed>|\stdClass $data
     * @return list<ValidationFailure> empty when the data fits
     *
     * @throws EpistolaException when Epistola was asked and could not answer
     */
    public function validate(
        string $tenantKey,
        string $registry,
        string $namespace,
        string $catalogKey,
        string $templateKey,
        #[\SensitiveParameter] array|\stdClass $data,
    ): array;
}
