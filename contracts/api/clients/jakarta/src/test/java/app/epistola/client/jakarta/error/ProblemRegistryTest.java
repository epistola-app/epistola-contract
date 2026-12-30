// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.jakarta.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Guards the generated {@link KnownProblemSlugs} (from the spec's {@code x-problem-types}
 * extension) against the hand-written {@link ProblemTypes}. Generation makes drift from the spec
 * impossible; these tests catch the remaining hand-written pieces drifting from the generated data.
 */
class ProblemRegistryTest {

    @Test
    void generated_registry_base_matches_the_hand_written_type_base() {
        assertEquals(ProblemTypes.TYPE_BASE, KnownProblemSlugs.GENERATED_PROBLEM_TYPE_BASE);
    }

    @Test
    void the_canonical_slugs_are_present_with_their_documented_values() {
        assertEquals("validation-error", KnownProblemSlugs.VALIDATION_ERROR);
        assertEquals("bad-request", KnownProblemSlugs.BAD_REQUEST);
        assertEquals("catalog-rendering-defaults-too-new", KnownProblemSlugs.CATALOG_RENDERING_DEFAULTS_TOO_NEW);
        assertEquals("unauthorized", KnownProblemSlugs.UNAUTHORIZED);
        assertEquals("api-key-auth-disabled", KnownProblemSlugs.API_KEY_AUTH_DISABLED);
        assertEquals("forbidden", KnownProblemSlugs.FORBIDDEN);
        assertEquals("not-found", KnownProblemSlugs.NOT_FOUND);
        assertEquals("conflict", KnownProblemSlugs.CONFLICT);
        assertEquals("release-registry-not-found", KnownProblemSlugs.RELEASE_REGISTRY_NOT_FOUND);
        assertEquals("release-number-taken", KnownProblemSlugs.RELEASE_NUMBER_TAKEN);
        assertEquals("namespace-not-granted", KnownProblemSlugs.NAMESPACE_NOT_GRANTED);
        assertEquals("data-model-validation-error", KnownProblemSlugs.DATA_MODEL_VALIDATION_ERROR);
        assertEquals("rate-limited", KnownProblemSlugs.RATE_LIMITED);
        assertEquals("method-not-allowed", KnownProblemSlugs.METHOD_NOT_ALLOWED);
        assertEquals("not-acceptable", KnownProblemSlugs.NOT_ACCEPTABLE);
        assertEquals("content-too-large", KnownProblemSlugs.CONTENT_TOO_LARGE);
        assertEquals("unsupported-media-type", KnownProblemSlugs.UNSUPPORTED_MEDIA_TYPE);
        assertEquals("internal-error", KnownProblemSlugs.INTERNAL_ERROR);
        assertEquals("release-dependencies-missing", KnownProblemSlugs.RELEASE_DEPENDENCIES_MISSING);
        assertEquals("release-dependencies-unreleased", KnownProblemSlugs.RELEASE_DEPENDENCIES_UNRELEASED);
        assertEquals("catalog-read-only", KnownProblemSlugs.CATALOG_READ_ONLY);
        assertEquals("merge-conflicts-unresolved", KnownProblemSlugs.MERGE_CONFLICTS_UNRESOLVED);
        assertEquals("merge-refused", KnownProblemSlugs.MERGE_REFUSED);
        assertEquals("merge-preview-outdated", KnownProblemSlugs.MERGE_PREVIEW_OUTDATED);
        assertEquals("merge-base-missing", KnownProblemSlugs.MERGE_BASE_MISSING);
        assertEquals("merge-not-applicable", KnownProblemSlugs.MERGE_NOT_APPLICABLE);
        assertEquals("environment-deployment-refused", KnownProblemSlugs.ENVIRONMENT_DEPLOYMENT_REFUSED);
        assertEquals("resource-modified", KnownProblemSlugs.RESOURCE_MODIFIED);
        assertEquals("catalog-source-unavailable", KnownProblemSlugs.CATALOG_SOURCE_UNAVAILABLE);
        assertEquals("release-in-use", KnownProblemSlugs.RELEASE_IN_USE);
        assertEquals("catalog-draft-in-use", KnownProblemSlugs.CATALOG_DRAFT_IN_USE);
    }

    @Test
    void the_validation_codes_are_generated_from_the_contract_with_their_documented_values() {
        assertEquals("pattern", KnownValidationCodes.PATTERN);
        assertEquals("stencil-recursion", KnownValidationCodes.STENCIL_RECURSION);
        assertEquals("catalog-resources-not-ready", KnownValidationCodes.CATALOG_RESOURCES_NOT_READY);
        assertEquals("url-not-allowed", KnownValidationCodes.URL_NOT_ALLOWED);
        assertEquals("catalog-data-type-missing", KnownValidationCodes.CATALOG_DATA_TYPE_MISSING);
        assertEquals("context-too-large", KnownValidationCodes.CONTEXT_TOO_LARGE);
        assertEquals("interactive-generation-unavailable", KnownValidationCodes.INTERACTIVE_GENERATION_UNAVAILABLE);
        assertEquals("text-value-missing", KnownValidationCodes.TEXT_VALUE_MISSING);
        assertEquals("text-value-unknown", KnownValidationCodes.TEXT_VALUE_UNKNOWN);
        assertEquals("text-blank-unfilled", KnownValidationCodes.TEXT_BLANK_UNFILLED);
        assertEquals(76, KnownValidationCodes.ALL.size());
        assertEquals(
                KnownValidationCodes.ALL.size(),
                new java.util.LinkedHashSet<>(KnownValidationCodes.ALL).size(),
                "x-validation-codes should not register a code twice");
    }

    @Test
    void every_registered_slug_round_trips_through_the_type_uri() {
        assertTrue(KnownProblemSlugs.ALL.size() >= 9, "the registry should list every problem type");
        for (String slug : KnownProblemSlugs.ALL) {
            assertEquals(
                    slug,
                    ProblemTypes.slugFor(java.net.URI.create(ProblemTypes.TYPE_BASE + slug)),
                    "slugFor should recover '" + slug + "' from its type URI");
        }
    }

    @Test
    void non_epistola_types_have_no_slug() {
        assertEquals(null, ProblemTypes.slugFor(ProblemTypes.BLANK_TYPE));
        assertEquals(null, ProblemTypes.slugFor(java.net.URI.create("https://example.com/errors/not-found")));
        assertEquals(null, ProblemTypes.slugFor(java.net.URI.create(ProblemTypes.TYPE_BASE)));
        assertEquals(null, ProblemTypes.slugFor(null));
    }

    @Test
    void the_registry_lists_each_slug_once() {
        assertEquals(
                KnownProblemSlugs.ALL.size(),
                List.copyOf(new java.util.LinkedHashSet<>(KnownProblemSlugs.ALL)).size(),
                "x-problem-types should not register a slug twice");
    }
}
