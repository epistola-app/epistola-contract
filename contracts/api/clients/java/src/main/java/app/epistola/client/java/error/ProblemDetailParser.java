// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.error;

import app.epistola.client.java.EpistolaJson;
import app.epistola.client.java.model.DataModelValidationError;
import app.epistola.client.java.model.InvalidDataField;
import app.epistola.client.java.model.MissingDataField;
import app.epistola.client.java.model.ProblemDetail;
import app.epistola.client.java.model.ValidationError;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads an {@code application/problem+json} body into the pieces {@link ProblemDetailException}
 * carries.
 *
 * <p>The generated {@code ProblemDetail}, {@code ValidationProblemDetail} and
 * {@code DataModelValidationProblemDetail} are independent classes, so the base problem and each
 * extension member are read separately from the one parsed tree. Members the contract does not model
 * are ignored, as RFC 9457 requires.
 */
public final class ProblemDetailParser {

    /** The RFC 9457 problem media type. */
    public static final String PROBLEM_JSON = "application/problem+json";

    /**
     * A parsed problem body: the base problem plus each extension member the contract models.
     *
     * @param problem the RFC 9457 base
     * @param errors field-level failures from a {@code ValidationProblemDetail}; empty when absent.
     * @param validationErrors per-example failures from a {@code DataModelValidationProblemDetail};
     *     empty when absent.
     * @param missingFields absent fields from a {@code TemplateDataValidationProblemDetail}; empty
     *     when absent. An entry with {@code required} false is informational: the template reads
     *     the field, but leaving it out does not make the data invalid.
     * @param invalidFields supplied values that break the contract, from the same problem; empty
     *     when absent.
     * @param missingDependencies the releases a {@code release-dependencies-missing} problem lists,
     *     in the order sent; empty when absent.
     * @param unreleasedDependencies the drafts a {@code release-dependencies-unreleased} problem
     *     lists, in the order sent; empty when absent.
     * @param readOnlyReason why a {@code catalog-read-only} problem refused a write, as sent;
     *     {@code null} when absent or not a string.
     * @param unresolvedConflicts the conflicts a {@code merge-conflicts-unresolved} problem lists,
     *     in the order sent; empty when absent. An entry that is not a string is skipped.
     * @param missingBaseVersion the version a {@code merge-base-missing} problem names as the
     *     release to get first; {@code null} for any other problem, and when absent or not a
     *     string.
     * @param missingBaseFingerprint that release's fingerprint, as the same problem names it;
     *     {@code null} otherwise.
     * @param behind the versions a {@code catalog-version-behind} problem lists; empty when absent.
     * @param environments the environments a {@code release-in-use} problem lists; empty when
     *     absent.
     * @param pinnedBy the releases a {@code release-in-use} problem says pin the release; empty
     *     when absent.
     * @param tiedVariants the variant keys an {@code ambiguous-variant} problem lists; empty when
     *     absent.
     * @param requiredPermission the permission a {@code forbidden} problem names; {@code null} for
     *     any other problem.
     * @param refusedTenantKey the tenant a {@code forbidden} problem is about; {@code null} for any
     *     other problem.
     * @param requiredPlatformRole the platform role a {@code forbidden} problem names; {@code null}
     *     for any other problem.
     * @param refusalReason why a policy refused a {@code forbidden} problem's request; {@code null}
     *     for any other problem.
     * @param dependents the drafts a {@code catalog-draft-in-use} problem says depend on the draft;
     *     empty when absent.
     * @param heldResources the resources a {@code catalog-draft-in-use} problem says the draft
     *     holds; empty when absent.
     */
    public record ParsedProblem(
            ProblemDetail problem,
            List<ValidationError> errors,
            Map<String, List<DataModelValidationError>> validationErrors,
            List<MissingDataField> missingFields,
            List<InvalidDataField> invalidFields,
            List<MissingDependency> missingDependencies,
            List<UnreleasedDependency> unreleasedDependencies,
            String readOnlyReason,
            List<String> unresolvedConflicts,
            String missingBaseVersion,
            String missingBaseFingerprint,
            List<String> behind,
            List<String> environments,
            List<CatalogReleaseRef> pinnedBy,
            List<String> tiedVariants,
            String requiredPermission,
            String refusedTenantKey,
            String requiredPlatformRole,
            String refusalReason,
            List<CatalogDraftRef> dependents,
            List<String> heldResources) {
    }

    /** Whether a {@code Content-Type} names {@link #PROBLEM_JSON}, with or without parameters. */
    public static boolean isProblemJson(String contentType) {
        return contentType != null
                && PROBLEM_JSON.equals(contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Parses {@code body} into a {@link ParsedProblem}, or returns {@code null} when it is not a
     * usable problem document (empty, not an object, or malformed JSON). Callers fall back to the
     * untyped {@code ApiException} in that case, so behaviour is never worse than the generated
     * default.
     */
    public static ParsedProblem parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            ObjectMapper mapper = EpistolaJson.objectMapper();
            JsonNode root = mapper.readTree(body);
            if (root == null || !root.isObject()) {
                return null;
            }
            ProblemDetail problem = mapper.treeToValue(root, ProblemDetail.class);

            // `version`, `fingerprint`, `tenantKey` and `reason` are generic names that other problems
            // use for other things, so they are read for the problem that means them only.
            String slug = ProblemTypes.slugFor(problem.getType());
            boolean mergeBaseMissing = KnownProblemSlugs.MERGE_BASE_MISSING.equals(slug);
            boolean forbidden = KnownProblemSlugs.FORBIDDEN.equals(slug);
            return new ParsedProblem(
                    problem,
                    bind(root, ProblemExtensionMembers.ERRORS, ValidationError.class),
                    validationErrors(root),
                    bind(root, ProblemExtensionMembers.MISSING_FIELDS, MissingDataField.class),
                    bind(root, ProblemExtensionMembers.INVALID_FIELDS, InvalidDataField.class),
                    objects(root, ProblemExtensionMembers.MISSING_DEPENDENCIES, entry -> new MissingDependency(
                            text(entry, "registry"),
                            text(entry, "namespace"),
                            text(entry, "catalogKey"),
                            text(entry, "version"),
                            text(entry, "reason"))),
                    objects(root, ProblemExtensionMembers.UNRELEASED_DEPENDENCIES, entry -> new UnreleasedDependency(
                            text(entry, "registry"),
                            text(entry, "namespace"),
                            text(entry, "catalogKey"),
                            text(entry, "releaseId"),
                            text(entry, "releaseName"))),
                    text(root, ProblemExtensionMembers.READ_ONLY_REASON),
                    texts(root, ProblemExtensionMembers.UNRESOLVED_CONFLICTS),
                    mergeBaseMissing ? text(root, ProblemExtensionMembers.VERSION) : null,
                    mergeBaseMissing ? text(root, ProblemExtensionMembers.FINGERPRINT) : null,
                    texts(root, ProblemExtensionMembers.BEHIND),
                    texts(root, ProblemExtensionMembers.ENVIRONMENTS),
                    objects(root, ProblemExtensionMembers.PINNED_BY, entry -> new CatalogReleaseRef(
                            text(entry, "registry"),
                            text(entry, "namespace"),
                            text(entry, "catalogKey"),
                            text(entry, "version"),
                            text(entry, "releaseId"))),
                    texts(root, ProblemExtensionMembers.TIED_VARIANTS),
                    forbidden ? text(root, ProblemExtensionMembers.REQUIRED_PERMISSION) : null,
                    forbidden ? text(root, ProblemExtensionMembers.TENANT_KEY) : null,
                    forbidden ? text(root, ProblemExtensionMembers.REQUIRED_PLATFORM_ROLE) : null,
                    forbidden ? text(root, ProblemExtensionMembers.REASON) : null,
                    objects(root, ProblemExtensionMembers.DEPENDENTS, entry -> new CatalogDraftRef(
                            text(entry, "registry"),
                            text(entry, "namespace"),
                            text(entry, "catalogKey"),
                            text(entry, "releaseId"),
                            text(entry, "releaseName"))),
                    texts(root, ProblemExtensionMembers.HELD_RESOURCES));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null;
        }
    }

    /** An array member bound to generated models; empty when absent or not an array. */
    private static <T> List<T> bind(JsonNode root, String member, Class<T> type) throws JsonProcessingException {
        return bindAll(root.path(member), type);
    }

    private static <T> List<T> bindAll(JsonNode array, Class<T> type) throws JsonProcessingException {
        List<T> bound = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode entry : array) {
                bound.add(EpistolaJson.objectMapper().treeToValue(entry, type));
            }
        }
        return Collections.unmodifiableList(bound);
    }

    /** Per-example failures: an object whose members are arrays; one that is not an array is skipped. */
    private static Map<String, List<DataModelValidationError>> validationErrors(JsonNode root)
            throws JsonProcessingException {
        Map<String, List<DataModelValidationError>> byExample = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> example : root.path(ProblemExtensionMembers.VALIDATION_ERRORS).properties()) {
            if (example.getValue().isArray()) {
                byExample.put(example.getKey(), bindAll(example.getValue(), DataModelValidationError.class));
            }
        }
        return Collections.unmodifiableMap(byExample);
    }

    /**
     * An array member read by hand rather than bound, so that one malformed entry, or a reason added
     * after this client was built, does not cost the caller the whole problem. An entry that is not an
     * object is skipped.
     */
    private static <T> List<T> objects(JsonNode root, String member, Function<JsonNode, T> read) {
        List<T> objects = new ArrayList<>();
        JsonNode array = root.path(member);
        if (array.isArray()) {
            for (JsonNode entry : array) {
                if (entry.isObject()) {
                    objects.add(read.apply(entry));
                }
            }
        }
        return Collections.unmodifiableList(objects);
    }

    /** An array member of strings; an entry that is not a string is skipped. */
    private static List<String> texts(JsonNode root, String member) {
        List<String> texts = new ArrayList<>();
        JsonNode array = root.path(member);
        if (array.isArray()) {
            for (JsonNode entry : array) {
                if (entry.isTextual()) {
                    texts.add(entry.textValue());
                }
            }
        }
        return Collections.unmodifiableList(texts);
    }

    /** A string member; {@code null} when absent or not a string. */
    private static String text(JsonNode object, String member) {
        return object.path(member).textValue();
    }

    private ProblemDetailParser() {
    }
}
