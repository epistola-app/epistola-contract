// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.error;

import app.epistola.client.java.ApiException;
import app.epistola.client.java.model.DataModelValidationError;
import app.epistola.client.java.model.InvalidDataField;
import app.epistola.client.java.model.MissingDataField;
import app.epistola.client.java.model.ProblemDetail;
import app.epistola.client.java.model.ValidationError;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

/**
 * An {@link ApiException} carrying a parsed
 * <a href="https://www.rfc-editor.org/rfc/rfc9457">RFC 9457</a> {@link ProblemDetail}
 * ({@code application/problem+json}) body.
 *
 * <p>Every operation of this client raises it, with nothing to register. It extends the generated
 * {@link ApiException} on purpose: {@code catch (ApiException e)} catches both, and error responses
 * that are <em>not</em> parseable problem+json still surface as a plain {@link ApiException}.
 *
 * <p>The machine-readable discriminator is the problem {@link #getType() type} URI; switch on
 * {@link #getTypeSlug()} and compare against {@code KnownProblemSlugs}. The members some problems add
 * to the base have a getter each, which is empty or {@code null} for every other problem.
 */
public class ProblemDetailException extends ApiException {

    private static final long serialVersionUID = 1L;

    private final ProblemDetailParser.ParsedProblem problem;

    ProblemDetailException(
            int statusCode, HttpHeaders headers, String responseBody, ProblemDetailParser.ParsedProblem problem) {
        super(statusCode, message(statusCode, problem.problem()), headers, responseBody);
        this.problem = problem;
    }

    /** The parsed base problem ({@code type}, {@code title}, {@code status}, {@code detail}, {@code instance}). */
    public ProblemDetail getProblem() {
        return problem.problem();
    }

    /** The HTTP status of the response that carried this problem, as {@link #getCode()} is. */
    public int getStatusCode() {
        return getCode();
    }

    /** The problem {@code type} URI ({@code about:blank} when unspecified). */
    public URI getType() {
        return problem.problem().getType();
    }

    /**
     * Kebab-case slug derived from {@link #getType()} by stripping {@link ProblemTypes#TYPE_BASE},
     * or {@code null} for {@code about:blank} and non-Epistola types. Compare against
     * {@code KnownProblemSlugs}.
     */
    public String getTypeSlug() {
        return ProblemTypes.slugFor(problem.problem().getType());
    }

    /** Short human-readable summary of the problem type (RFC 9457 {@code title}). */
    public String getTitle() {
        return problem.problem().getTitle();
    }

    /**
     * The HTTP status carried in the problem body. Usually equal to {@link #getStatusCode()}, but
     * named distinctly because the two come from different places.
     */
    public Integer getProblemStatus() {
        return problem.problem().getStatus();
    }

    /** Occurrence-specific explanation (RFC 9457 {@code detail}), if the server provided one. */
    public String getDetail() {
        return problem.problem().getDetail();
    }

    /**
     * The problem type's page with this request's context in its query, such as
     * {@code https://epistola.app/errors/not-found?operation=getTemplate}, or {@code null} when the
     * server sent none. Switch on the type ({@link #getTypeSlug()}), not on this; open it for hints
     * on what to do. It names contract terms only, never a value, so it can be logged or shared.
     */
    public String getHelp() {
        return problem.problem().getHelp() == null ? null : problem.problem().getHelp().toString();
    }

    /** Field-level validation errors when the body was a {@code ValidationProblemDetail}, else empty. */
    public List<ValidationError> getErrors() {
        return problem.errors();
    }

    /**
     * Per-example data-model validation failures (example name → failures) when the body was a
     * {@code DataModelValidationProblemDetail} ({@code data-model-validation-error}, 422), else empty.
     */
    public Map<String, List<DataModelValidationError>> getValidationErrors() {
        return problem.validationErrors();
    }

    /** True when this problem carried field-level validation errors. */
    public boolean isValidationProblem() {
        return !problem.errors().isEmpty();
    }

    /**
     * Absent fields reported by a {@code template-data-invalid} problem; empty for any other.
     *
     * <p>Each path is a JSON Pointer into the request's {@code data}. An entry whose
     * {@code required} is false is informational rather than a failure.
     */
    public List<MissingDataField> getMissingFields() {
        return problem.missingFields();
    }

    /** Supplied values the template's data contract rejected; empty for any other problem. */
    public List<InvalidDataField> getInvalidFields() {
        return problem.invalidFields();
    }

    /** True when this problem described template data field by field. */
    public boolean isTemplateDataProblem() {
        return !problem.missingFields().isEmpty() || !problem.invalidFields().isEmpty();
    }

    /** True when this problem carried per-example data-model validation failures. */
    public boolean isDataModelValidationProblem() {
        return !problem.validationErrors().isEmpty();
    }

    /**
     * The releases of other catalogs a {@code release-dependencies-missing} problem (409, from
     * {@code deployCatalogRelease}) lists, in the order sent: each one the deployed release pins that
     * cannot be had, and why. Empty for any other problem.
     */
    public List<MissingDependency> getMissingDependencies() {
        return problem.missingDependencies();
    }

    /** True when this problem listed missing release dependencies. */
    public boolean isReleaseDependenciesMissingProblem() {
        return !problem.missingDependencies().isEmpty();
    }

    /**
     * The drafts of other catalogs a {@code release-dependencies-unreleased} problem (409, from
     * {@code releaseCatalogDraft}) lists, in the order sent: each one the draft's dependency
     * declarations name, which a release cannot pin. Release them first, or along with it
     * ({@code releaseDependencies}). Empty for any other problem.
     */
    public List<UnreleasedDependency> getUnreleasedDependencies() {
        return problem.unreleasedDependencies();
    }

    /** True when this problem listed unreleased dependency drafts. */
    public boolean isReleaseDependenciesUnreleasedProblem() {
        return !problem.unreleasedDependencies().isEmpty();
    }

    /**
     * Why the catalog cannot be changed, from a {@code catalog-read-only} problem (409, from any
     * write to a catalog whose {@code CatalogDto.editable} is false): {@code editing-disabled} (the
     * installation only receives and runs releases) or {@code supplied-by-epistola} (the server
     * supplies the catalog). Kept as the string the server sent, so a reason a later contract adds
     * is surfaced; {@code null} for any other problem, and when the member is not a string.
     */
    public String getReadOnlyReason() {
        return problem.readOnlyReason();
    }

    /** True when this problem said the catalog cannot be changed, and why. */
    public boolean isCatalogReadOnlyProblem() {
        return problem.readOnlyReason() != null;
    }

    /**
     * The conflicts a {@code merge-conflicts-unresolved} problem (409, from
     * {@code mergeIntoCatalogDraft}, alpha) lists without a resolution, each as
     * {@code resourceType/resourceKey}, in the order sent. Empty for any other problem.
     */
    public List<String> getUnresolvedConflicts() {
        return problem.unresolvedConflicts();
    }

    /** True when this problem listed merge conflicts that need a resolution. */
    public boolean isMergeConflictsUnresolvedProblem() {
        return !problem.unresolvedConflicts().isEmpty();
    }

    /**
     * The version of the release a {@code merge-base-missing} problem (409, from
     * {@code mergeIntoCatalogDraft}, alpha) asks to get first: the merge base, which this
     * installation does not have. Read from the {@code version} member of that problem only, since
     * other problems use the name for other things; {@code null} for any other problem, and when the
     * member is not a string.
     */
    public String getMissingBaseVersion() {
        return problem.missingBaseVersion();
    }

    /**
     * That release's catalog fingerprint ({@code v5:<hex>}), from the {@code fingerprint} member of
     * a {@code merge-base-missing} problem; {@code null} for any other problem.
     */
    public String getMissingBaseFingerprint() {
        return problem.missingBaseFingerprint();
    }

    /** True when this problem named a merge base this installation does not have. */
    public boolean isMergeBaseMissingProblem() {
        return problem.missingBaseVersion() != null;
    }

    /**
     * The versions of the releases a {@code catalog-version-behind} problem (409, from
     * {@code releaseCatalogDraft}) says the draft is behind and the request did not acknowledge:
     * name each in {@code acknowledgedBehind} to release it anyway. Empty for any other problem.
     */
    public List<String> getBehind() {
        return problem.behind();
    }

    /** True when this problem said the draft is behind releases the request did not acknowledge. */
    public boolean isCatalogVersionBehindProblem() {
        return KnownProblemSlugs.CATALOG_VERSION_BEHIND.equals(getTypeSlug());
    }

    /**
     * The environments a {@code release-in-use} problem (409) says deploy the release; empty for any
     * other problem, and when none does. No operation deletes a released release yet; discarding a
     * draft is refused with {@code catalog-draft-in-use} ({@link #getDependents()},
     * {@link #getHeldResources()}).
     */
    public List<String> getEnvironments() {
        return problem.environments();
    }

    /**
     * The releases of other catalogs a {@code release-in-use} problem says pin the release, and
     * render with it; empty for any other problem.
     */
    public List<CatalogReleaseRef> getPinnedBy() {
        return problem.pinnedBy();
    }

    /** True when this problem said the release cannot be deleted while something uses it. */
    public boolean isReleaseInUseProblem() {
        return KnownProblemSlugs.RELEASE_IN_USE.equals(getTypeSlug());
    }

    /**
     * The drafts of other catalogs a {@code catalog-draft-in-use} problem (409, from
     * {@code deleteCatalogRelease}) says name the draft in their dependency declarations, in the
     * order the server listed them; empty for any other problem, and when none does. Change their
     * declarations, or discard them, first.
     */
    public List<CatalogDraftRef> getDependents() {
        return problem.dependents();
    }

    /**
     * The resources a {@code catalog-draft-in-use} problem says only the draft holds while
     * something outside it still uses them, each as {@code resourceType/resourceKey}
     * ({@code theme/house-style}); empty for any other problem, and when none.
     */
    public List<String> getHeldResources() {
        return problem.heldResources();
    }

    /** True when this problem said the draft cannot be discarded while something relies on it. */
    public boolean isCatalogDraftInUseProblem() {
        return KnownProblemSlugs.CATALOG_DRAFT_IN_USE.equals(getTypeSlug());
    }

    /**
     * The keys of the variants an {@code ambiguous-variant} problem (409, from generating or
     * previewing a document) says match the request's attributes equally well: name one by
     * {@code variantKey}, or send attributes that tell them apart. Empty for any other problem.
     */
    public List<String> getTiedVariants() {
        return problem.tiedVariants();
    }

    /** True when this problem said several variants match equally well. */
    public boolean isAmbiguousVariantProblem() {
        return KnownProblemSlugs.AMBIGUOUS_VARIANT.equals(getTypeSlug());
    }

    /** True when this problem is a refused authorization ({@code forbidden}, 403). */
    public boolean isForbiddenProblem() {
        return KnownProblemSlugs.FORBIDDEN.equals(getTypeSlug());
    }

    /**
     * The permission a {@code forbidden} problem says the caller lacks, as the operation's
     * {@code x-required-permissions} names it ({@code TEMPLATE_EDIT}): grant the caller, or the API
     * key, a role that carries it. {@code null} for any other problem, and when absent.
     */
    public String getRequiredPermission() {
        return problem.requiredPermission();
    }

    /**
     * The tenant a {@code forbidden} problem is about, from its {@code tenantKey} member. Without a
     * required permission, the caller has no access to that tenant at all. {@code null} for any
     * other problem.
     */
    public String getRefusedTenantKey() {
        return problem.refusedTenantKey();
    }

    /**
     * The platform role a {@code forbidden} problem says the caller lacks ({@code TENANT_MANAGER});
     * {@code null} for any other problem, and when absent.
     */
    public String getRequiredPlatformRole() {
        return problem.requiredPlatformRole();
    }

    /**
     * Why a policy refused the request, from the {@code reason} member of a {@code forbidden}
     * problem: text for a person, sent when there is no single permission to grant. {@code null}
     * for any other problem.
     */
    public String getRefusalReason() {
        return problem.refusalReason();
    }

    private static String message(int statusCode, ProblemDetail problem) {
        String title = statusCode + " " + problem.getTitle();
        return problem.getDetail() == null ? title : title + ": " + problem.getDetail();
    }
}
