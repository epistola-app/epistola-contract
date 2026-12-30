// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.conformance;

import app.epistola.client.jakarta.EpistolaRestClients;
import app.epistola.client.jakarta.api.AttributesApi;
import app.epistola.client.jakarta.api.CatalogsApi;
import app.epistola.client.jakarta.api.ConsumersApi;
import app.epistola.client.jakarta.api.EnvironmentsApi;
import app.epistola.client.jakarta.api.GenerationApi;
import app.epistola.client.jakarta.api.ImagesApi;
import app.epistola.client.jakarta.api.StencilsApi;
import app.epistola.client.jakarta.api.DataTypesApi;
import app.epistola.client.jakarta.api.SystemApi;
import app.epistola.client.jakarta.api.TemplatesApi;
import app.epistola.client.jakarta.api.ThemesApi;
import app.epistola.client.jakarta.api.VariantsApi;
import app.epistola.client.jakarta.auth.JwtSigner;
import app.epistola.client.jakarta.collect.GenerationCollectApi;
import app.epistola.client.jakarta.collect.ResultCollector;
import app.epistola.client.jakarta.error.MissingDependency;
import app.epistola.client.jakarta.error.ProblemDetailException;
import app.epistola.client.jakarta.identity.ClientIdentity;
import app.epistola.client.jakarta.api.CodeListsApi;
import app.epistola.client.jakarta.api.TenantsApi;
import app.epistola.client.jakarta.api.SearchApi;
import app.epistola.client.jakarta.model.CreateThemeRequest;
import app.epistola.client.jakarta.model.ResolvedThemeDto;
import app.epistola.client.jakarta.model.SearchHit;
import app.epistola.client.jakarta.model.SearchResults;
import app.epistola.client.jakarta.model.DocumentGenerationItemDto;
import app.epistola.client.jakarta.model.GenerationItemStatus;
import app.epistola.client.jakarta.model.GenerationJobItemListResponse;
import app.epistola.client.jakarta.model.DocumentGenerationJobDto;
import app.epistola.client.jakarta.model.AttributeDto;
import app.epistola.client.jakarta.model.CodeListBindingRef;
import app.epistola.client.jakarta.model.AvailableCatalogReleases;
import app.epistola.client.jakarta.model.AvailableReleaseDependencyDto;
import app.epistola.client.jakarta.model.AvailableReleaseDto;
import app.epistola.client.jakarta.model.BehindReleaseDto;
import app.epistola.client.jakarta.model.CatalogChangesDto;
import app.epistola.client.jakarta.model.CatalogDependencyDto;
import app.epistola.client.jakarta.model.CatalogDependencyListResponse;
import app.epistola.client.jakarta.model.CatalogDependencyRequirement;
import app.epistola.client.jakarta.model.CatalogDraftMergePreview;
import app.epistola.client.jakarta.model.CatalogDraftMergeResource;
import app.epistola.client.jakarta.model.CatalogDraftMergeSides;
import app.epistola.client.jakarta.model.CatalogDraftReleasePreview;
import app.epistola.client.jakarta.model.CatalogMergeSide;
import app.epistola.client.jakarta.model.CatalogPresetDto;
import app.epistola.client.jakarta.model.CatalogReleaseDto;
import app.epistola.client.jakarta.model.CatalogReleaseStatus;
import app.epistola.client.jakarta.model.CatalogThemeReference;
import app.epistola.client.jakarta.model.CodeListEntryDto;
import app.epistola.client.jakarta.model.ConsumerDto;
import app.epistola.client.jakarta.model.CreateCatalogReleaseRequest;
import app.epistola.client.jakarta.model.CreateEnvironmentRequest;
import app.epistola.client.jakarta.model.CreateTemplateRequest;
import app.epistola.client.jakarta.model.DataExampleDto;
import app.epistola.client.jakarta.model.DeploymentDto;
import app.epistola.client.jakarta.model.DeploymentEventDto;
import app.epistola.client.jakarta.model.DeploymentHistoryResponse;
import app.epistola.client.jakarta.model.DocumentDto;
import app.epistola.client.jakarta.model.EnvironmentDto;
import app.epistola.client.jakarta.model.CatalogDraftRefDto;
import app.epistola.client.jakarta.model.GenerateDocumentRequest;
import app.epistola.client.jakarta.model.GenerationJobResponse;
import app.epistola.client.jakarta.model.GenerationResult;
import app.epistola.client.jakarta.model.InteractiveGenerationDto;
import app.epistola.client.jakarta.model.InteractiveGenerationLink;
import app.epistola.client.jakarta.model.InteractiveGenerationRequest;
import app.epistola.client.jakarta.model.InteractiveGenerationTrigger;
import app.epistola.client.jakarta.model.ImageDto;
import app.epistola.client.jakarta.model.ImportCatalogResponse;
import app.epistola.client.jakarta.model.InstallCatalogReleaseResponse;
import app.epistola.client.jakarta.model.MarkStencilReadyResponse;
import app.epistola.client.jakarta.model.MergeIntoCatalogDraftRequest;
import app.epistola.client.jakarta.model.MergeIntoCatalogDraftResponse;
import app.epistola.client.jakarta.model.Node;
import app.epistola.client.jakarta.model.PartitionAssignment;
import app.epistola.client.jakarta.model.PingRequest;
import app.epistola.client.jakarta.model.PongResponse;
import app.epistola.client.jakarta.model.PreviewDataHandling;
import app.epistola.client.jakarta.model.PreviewDocumentRequest;
import app.epistola.client.jakarta.model.PreviewFaultHandling;
import app.epistola.client.jakarta.model.PreviewUsageHandling;
import app.epistola.client.jakarta.model.PublishReleaseToRegistryRequest;
import app.epistola.client.jakarta.model.RegistryReleaseDto;
import app.epistola.client.jakarta.model.RegistryReleaseListResponse;
import app.epistola.client.jakarta.model.ReleasePublicationDto;
import app.epistola.client.jakarta.model.ReleaseRegistryListResponse;
import app.epistola.client.jakarta.model.ReleaseCatalogDraftRequest;
import app.epistola.client.jakarta.model.ReleaseCatalogDraftResponse;
import app.epistola.client.jakarta.model.ReleaseDependencyDto;
import app.epistola.client.jakarta.model.ReleasedChangeDto;
import app.epistola.client.jakarta.model.ReleasedDependencyDto;
import app.epistola.client.jakarta.model.ServerFeature;
import app.epistola.client.jakarta.model.StencilContentDto;
import app.epistola.client.jakarta.model.StencilUsageDto;
import app.epistola.client.jakarta.model.CreateDataTypeRequest;
import app.epistola.client.jakarta.model.DataTypeDto;
import app.epistola.client.jakarta.model.DataTypeExampleDto;
import app.epistola.client.jakarta.model.DataTypeListResponse;
import app.epistola.client.jakarta.model.DataTypeSummaryDto;
import app.epistola.client.jakarta.model.DataTypeUsageDto;
import app.epistola.client.jakarta.model.DataTypeUsageListResponse;
import app.epistola.client.jakarta.model.ThemeDto;
import app.epistola.client.jakarta.model.UpdateDataTypeRequest;
import app.epistola.client.jakarta.model.StencilUsageListResponse;
import app.epistola.client.jakarta.model.CatalogReleaseRefDto;
import app.epistola.client.jakarta.model.TemplateDocument;
import app.epistola.client.jakarta.model.TemplateDto;
import app.epistola.client.jakarta.model.TemplateListResponse;
import app.epistola.client.jakarta.model.TemplateSummaryDto;
import app.epistola.client.jakarta.model.TenantDto;
import app.epistola.client.jakarta.model.TextOption;
import app.epistola.client.jakarta.model.TextOptionPlaceholder;
import app.epistola.client.jakarta.model.TextOptionsRequest;
import app.epistola.client.jakarta.model.TextOptionsResponse;
import app.epistola.client.jakarta.model.ThemeRef;
import app.epistola.client.jakarta.model.UpdateCatalogDependenciesRequest;
import app.epistola.client.jakarta.model.UpdateAttributeRequest;
import app.epistola.client.jakarta.model.UpdateCatalogReleaseRequest;
import app.epistola.client.jakarta.model.UpdateCodeListEntryHiddenRequest;
import app.epistola.client.jakarta.model.UpdateConsumerRequest;
import app.epistola.client.jakarta.model.ConsumerPermissions;
import app.epistola.client.jakarta.model.UpdateEnvironmentRequest;
import app.epistola.client.jakarta.model.UpdateStencilContentRequest;
import app.epistola.client.jakarta.model.UpdateTemplateRequest;
import app.epistola.client.jakarta.model.UpdateTenantRequest;
import app.epistola.client.jakarta.model.UpdateThemeRequest;
import app.epistola.client.jakarta.model.UpdateVariantContentRequest;
import app.epistola.client.jakarta.model.VariantContentDto;
import app.epistola.client.jakarta.model.VariantSelectionAttribute;
import app.epistola.client.jakarta.validation.schema.TemplateDataValidationException;
import app.epistola.client.jakarta.validation.schema.TemplateSchemaValidator;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.json.bind.JsonbBuilder;
import jakarta.ws.rs.core.Response;
import java.io.File;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * The Jakarta EE client's conformance driver.
 *
 * <p>Asks the conformance server what to do, does it with the published client, and reports back.
 * It asserts nothing — the server judges the requests, so the four clients are held to one set of
 * expectations rather than four that drift. See ../../README.md for the driver contract.
 */
public final class Driver {

    private static final HttpClient CONTROL = HttpClient.newHttpClient();

    public static void main(String[] args) {
        if (args.length < 1) {
            throw new IllegalArgumentException("usage: driver <conformance server base url>");
        }
        String baseUrl = args[0];
        JsonObject instruction = get(baseUrl + "/__conformance/action");
        JsonObject config = instruction.getJsonObject("config");

        try {
            switch (instruction.getString("action")) {
                case "ping" -> ping(baseUrl, config);
                case "list-templates" -> listTemplates(baseUrl, config);
                case "collect" -> collect(baseUrl, config);
                case "problem" -> problem(baseUrl, config);
                case "validate-template-data" -> validateTemplateData(baseUrl, config);
                case "routing" -> routing(baseUrl, config);
                case "generate-document" -> generateDocument(baseUrl, config);
                case "update-consumer" -> updateConsumer(baseUrl, config);
                case "download-document" -> downloadDocument(baseUrl, config);
                case "preview-document" -> previewDocument(baseUrl, config);
                case "get-text-options" -> getTextOptions(baseUrl, config);
                case "list-documents" -> listDocuments(baseUrl, config);
                case "get-generation-job-status" -> getGenerationJobStatus(baseUrl, config);
                case "list-generation-job-items" -> listGenerationJobItems(baseUrl, config);
                case "regenerate-from-item" -> regenerateFromItem(baseUrl, config);
                case "search-tenant" -> searchTenant(baseUrl, config);
                case "list-images" -> listImages(baseUrl, config);
                case "upload-image" -> uploadImage(baseUrl, config);
                case "import-catalog" -> importCatalog(baseUrl, config);
                case "install-catalog-release" -> installCatalogRelease(baseUrl, config);
                case "list-available-catalog-releases" -> listAvailableCatalogReleases(baseUrl, config);
                case "download-image" -> downloadImage(baseUrl, config);
                case "delete-image" -> deleteImage(baseUrl, config);
                case "list-catalog-dependencies" -> listCatalogDependencies(baseUrl, config);
                case "update-catalog-dependencies" -> updateCatalogDependencies(baseUrl, config);
                case "create-catalog-release" -> createCatalogRelease(baseUrl, config);
                case "list-catalog-releases" -> listCatalogReleases(baseUrl, config);
                case "get-catalog-release" -> getCatalogRelease(baseUrl, config);
                case "get-template" -> getTemplate(baseUrl, config);
                case "update-catalog-release" -> updateCatalogRelease(baseUrl, config);
                case "set-catalog-release-theme-settings" -> setCatalogReleaseThemeSettings(baseUrl, config);
                case "create-theme" -> createTheme(baseUrl, config);
                case "update-theme-inheritance" -> updateThemeInheritance(baseUrl, config);
                case "get-resolved-theme" -> getResolvedTheme(baseUrl, config);
                case "preview-catalog-draft-release" -> previewCatalogDraftRelease(baseUrl, config);
                case "delete-catalog-release" -> deleteCatalogRelease(baseUrl, config);
                case "release-catalog-draft" -> releaseCatalogDraft(baseUrl, config);
                case "preview-catalog-draft-merge" -> previewCatalogDraftMerge(baseUrl, config);
                case "get-catalog-draft-merge-sides" -> getCatalogDraftMergeSides(baseUrl, config);
                case "merge-into-catalog-draft" -> mergeIntoCatalogDraft(baseUrl, config);
                case "list-release-registries" -> listReleaseRegistries(baseUrl, config);
                case "list-registry-releases" -> listRegistryReleases(baseUrl, config);
                case "install-registry-release" -> installRegistryRelease(baseUrl, config);
                case "publish-release-to-registry" -> publishReleaseToRegistry(baseUrl, config);
                case "deploy-catalog-release" -> deployCatalogRelease(baseUrl, config);
                case "undeploy-catalog-release" -> undeployCatalogRelease(baseUrl, config);
                case "create-environment" -> createEnvironment(baseUrl, config);
                case "create-template" -> createTemplate(baseUrl, config);
                case "update-environment" -> updateEnvironment(baseUrl, config);
                case "update-tenant" -> updateTenant(baseUrl, config);
                case "update-template" -> updateTemplate(baseUrl, config);
                case "update-code-list-entry-hidden" -> updateCodeListEntryHidden(baseUrl, config);
                case "update-attribute" -> updateAttribute(baseUrl, config);
                case "update-variant-content" -> updateVariantContent(baseUrl, config);
                case "get-variant-content" -> getVariantContent(baseUrl, config);
                case "mark-variant-ready" -> markVariantReady(baseUrl, config);
                case "mark-template-ready" -> markTemplateReady(baseUrl, config);
                case "get-stencil-content" -> getStencilContent(baseUrl, config);
                case "update-stencil-content" -> updateStencilContent(baseUrl, config);
                case "mark-stencil-ready" -> markStencilReady(baseUrl, config);
                case "list-stencil-usage" -> listStencilUsage(baseUrl, config);
                case "list-data-types" -> listDataTypes(baseUrl, config);
                case "create-data-type" -> createDataType(baseUrl, config);
                case "get-data-type" -> getDataType(baseUrl, config);
                case "update-data-type" -> updateDataType(baseUrl, config);
                case "delete-data-type" -> deleteDataType(baseUrl, config);
                case "mark-data-type-ready" -> markDataTypeReady(baseUrl, config);
                case "list-data-type-usage" -> listDataTypeUsage(baseUrl, config);
                case "get-template-data-contract" -> getTemplateDataContract(baseUrl, config);
                case "get-catalog-changes" -> getCatalogChanges(baseUrl, config);
                case "mark-catalog-ready" -> markCatalogReady(baseUrl, config);
                case "list-environment-deployments" -> listEnvironmentDeployments(baseUrl, config);
                case "list-deployment-history" -> listDeploymentHistory(baseUrl, config);
                default -> throw new IllegalArgumentException("unknown action " + instruction.getString("action"));
            }
            done(baseUrl, null);
        } catch (Exception e) {
            done(baseUrl, e.getClass().getSimpleName() + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    // --- Actions ---

    private static void ping(String baseUrl, JsonObject config) {
        PongResponse pong = clients(baseUrl, config)
                .api(SystemApi.class)
                .ping(new PingRequest()
                        .name("Conformance Driver")
                        .description("Drives the Jakarta client through one conformance scenario")
                        .contact("conformance@epistola.app"));

        if (config.containsKey("feature")) {
            List<ServerFeature> features = pong.getDetails() == null ? null : pong.getDetails().getFeatures();
            boolean supported = features != null && features.contains(ServerFeature.fromValue(config.getString("feature")));
            report(baseUrl, Map.of("supported", String.valueOf(supported)));
        }
    }

    /** Reports what the client made of the last listing, {@code id} included while it is still served. */
    @SuppressWarnings("deprecation")
    private static void listTemplates(String baseUrl, JsonObject config) {
        TemplatesApi api = clients(baseUrl, config).api(TemplatesApi.class);
        TemplateListResponse response = null;
        for (int i = 0; i < config.getInt("repeat", 1); i++) {
            response = api.listTemplates(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), null, 0, 20, null, "desc");
        }
        List<TemplateSummaryDto> templates = response.getItems();

        report(
                baseUrl,
                Map.of(
                        "templateKeys", templates.stream().map(template -> String.valueOf(template.getKey())).collect(Collectors.joining(",")),
                        "templateDescriptions", templates.stream().map(template -> String.valueOf(template.getDescription())).collect(Collectors.joining("|"))));
    }

    private static void problem(String baseUrl, JsonObject config) {
        try {
            clients(baseUrl, config)
                    .api(TemplatesApi.class)
                    .listTemplates(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), null, 0, 20, null, "desc");
            report(baseUrl, Map.of("problemTypeSlug", "<no exception was thrown>"));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.ofEntries(
                            Map.entry("problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug()),
                            Map.entry("problemStatus", e.getStatusCode()),
                            Map.entry("problemTitle", e.getTitle() == null ? "<null>" : e.getTitle()),
                            Map.entry(
                                    "problemFieldErrors",
                                    e.getErrors().stream()
                                            .map(error -> error.getField() + ":" + error.getMessage())
                                            .collect(Collectors.joining(","))),
                            Map.entry(
                                    "problemFieldCodes",
                                    e.getErrors().stream()
                                            .map(error -> error.getField() + ":"
                                                    + (error.getCode() == null ? "null" : error.getCode()))
                                            .collect(Collectors.joining(","))),
                            Map.entry(
                                    "problemMissingFields",
                                    e.getMissingFields().stream()
                                            .map(field -> field.getPath() + ":" + field.getRequired())
                                            .collect(Collectors.joining(","))),
                            Map.entry(
                                    "problemInvalidFields",
                                    e.getInvalidFields().stream()
                                            .map(field -> field.getPath() + ":" + field.getKeyword())
                                            .collect(Collectors.joining(","))),
                            Map.entry(
                                    "problemRequiredPermission",
                                    e.getRequiredPermission() == null ? "null" : e.getRequiredPermission()),
                            Map.entry(
                                    "problemRefusedTenantKey",
                                    e.getRefusedTenantKey() == null ? "null" : e.getRefusedTenantKey()),
                            Map.entry(
                                    "problemRequiredPlatformRole",
                                    e.getRequiredPlatformRole() == null ? "null" : e.getRequiredPlatformRole()),
                            Map.entry(
                                    "problemRefusalReason",
                                    e.getRefusalReason() == null ? "null" : e.getRefusalReason()),
                            Map.entry("problemHelp", e.getHelp() == null ? "null" : e.getHelp())));
        }
    }

    /** Reports the failures the client surfaced, which is the shape every client owes its callers. */
    private static void validateTemplateData(String baseUrl, JsonObject config) {
        TemplateSchemaValidator validator =
                new TemplateSchemaValidator(clients(baseUrl, config).api(TemplatesApi.class));
        try {
            validator.validate(
                    config.getString("tenantKey"),
                    config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"),
                    config.getString("templateKey"),
                    config.containsKey("data") ? config.getJsonObject("data") : JsonValue.EMPTY_JSON_OBJECT);
            report(
                    baseUrl,
                    Map.of(
                            "validationFailurePaths", "<accepted>",
                            "validationFailureKeywords", "<accepted>"));
        } catch (TemplateDataValidationException e) {
            report(
                    baseUrl,
                    Map.of(
                            "validationFailurePaths",
                                    e.getErrors().stream()
                                            .map(TemplateDataValidationException.ValidationError::getPath)
                                            .collect(Collectors.joining(",")),
                            "validationFailureKeywords",
                                    e.getErrors().stream()
                                            .map(error -> error.getKeyword() == null ? "<null>" : error.getKeyword())
                                            .collect(Collectors.joining(","))));
        }
    }

    private static void collect(String baseUrl, JsonObject config) throws InterruptedException {
        List<GenerationResult> handled = new CopyOnWriteArrayList<>();
        long failOnSequence = config.containsKey("failHandlerOnSequence") ? config.getInt("failHandlerOnSequence") : -1;

        ResultCollector collector = ResultCollector.builder()
                .collectApi(clients(baseUrl, config).api(GenerationCollectApi.class))
                .tenantKey(config.getString("tenantKey"))
                .batchSize(config.getInt("batchSize"))
                .minInterval(Duration.ofMillis(config.getInt("minIntervalMs")))
                .maxInterval(Duration.ofMillis(config.getInt("maxIntervalMs")))
                .backoffMultiplier(config.getJsonNumber("multiplier").doubleValue())
                .registerShutdownHook(false)
                .handler(result -> {
                    handled.add(result);
                    if (result.getSequence() != null && result.getSequence() == failOnSequence) {
                        throw new IllegalStateException("conformance: deliberate handler failure");
                    }
                })
                // Without this the loop swallows collection failures and simply backs off, which
                // reaches the harness as "the client chose not to poll" rather than as the cause.
                .errorHandler(e -> e.printStackTrace())
                .build();

        Thread thread = new Thread(collector::start, "conformance-collector");
        thread.start();
        Thread.sleep(config.getInt("runForMs"));
        collector.stop();
        thread.join(5_000);

        PartitionAssignment assignment = collector.getPartitionAssignment();
        report(
                baseUrl,
                Map.of(
                        "resultsHandled", handled.size(),
                        "statuses",
                                handled.stream()
                                        .map(result -> result.getStatus().value())
                                        .collect(Collectors.joining(",")),
                        "correlationIds",
                                handled.stream()
                                        .map(result -> result.getCorrelationId() == null ? "" : result.getCorrelationId())
                                        .collect(Collectors.joining(",")),
                        "handledSequences",
                                handled.stream()
                                        .map(result -> String.valueOf(result.getSequence()))
                                        .collect(Collectors.joining(",")),
                        "releases",
                                handled.stream()
                                        .map(result -> result.getRegistry() + "/" + result.getNamespace() + "/"
                                                + result.getCatalogKey() + "@"
                                                + result.getVersion() + "#" + result.getReleaseId() + ":"
                                                + result.getReleaseName())
                                        .collect(Collectors.joining(",")),
                        "partitionTotal", assignment == null ? -1 : assignment.getTotal(),
                        "cancelReasons",
                                handled.stream()
                                        .map(result -> String.valueOf(result.getCancelReason()))
                                        .collect(Collectors.joining(",")),
                        "dataMembers",
                                handled.stream()
                                        .map(result -> dataMembers(result.getData()))
                                        .collect(Collectors.joining(";")),
                        "editedFields",
                                handled.stream()
                                        .map(result -> editedFields(result.getEditedFields()))
                                        .collect(Collectors.joining(";")),
                        "contexts",
                                handled.stream()
                                        .map(result -> context(result.getContext()))
                                        .collect(Collectors.joining(";"))));
    }

    /**
     * A generation {@code context} as its members sorted by key, {@code key=value} joined by
     * {@code &}, so the harness compares one spelling whatever order a language keeps a map in;
     * {@code null} when missing.
     */
    private static String context(Map<String, String> context) {
        if (context == null) {
            return "null";
        }
        return new java.util.TreeMap<>(context).entrySet().stream()
                .map(member -> member.getKey() + "=" + member.getValue())
                .collect(Collectors.joining("&"));
    }

    /** A free-form {@code data} object's top-level member names, sorted and joined with {@code +}; {@code null} for none. */
    private static String dataMembers(Object data) {
        if (data == null) {
            return "null";
        }
        if (!(data instanceof Map<?, ?> members)) {
            throw new IllegalStateException("data is not an object: " + data.getClass());
        }
        return members.keySet().stream().map(String::valueOf).sorted().collect(Collectors.joining("+"));
    }

    /** The JSON Pointers of the fields a person changed, joined with {@code +}; {@code null} when null. */
    private static String editedFields(List<String> fields) {
        return fields == null ? "null" : String.join("+", fields);
    }

    /**
     * A request body with something in it: required fields, two of the optional ones set, the rest
     * left alone, and a free-form {@code data} object carrying every JSON type. What the server
     * receives is the generator's serialization, which is the part no client hand-writes and no
     * client's own tests inspect.
     */
    /** Reports the accepted job as parsed, and the {@code Location} of the job exactly as received. */
    private static void generateDocument(String baseUrl, JsonObject config) {
        GenerateDocumentRequest request = new GenerateDocumentRequest()
                .registry(optional(config, "registry"))
                .namespace(config.getString("namespace"))
                .catalogKey(config.getString("catalogKey"))
                .templateKey(config.getString("templateKey"))
                .variantKey(optional(config, "variantKey"))
                .data(config.getJsonObject("data"))
                .versionRange(optional(config, "versionRange"))
                .environmentKey(optional(config, "environmentKey"))
                .correlationId(optional(config, "correlationId"))
                .routingKey(optional(config, "routingKey"))
                .interactive(interactiveRequest(config));
        // The caller's context, only when the scenario names one: an unset optional stays off the wire.
        if (config.containsKey("context") && !config.isNull("context")) {
            Map<String, String> context = new java.util.LinkedHashMap<>();
            config.getJsonObject("context").forEach((key, value) -> context.put(key, ((jakarta.json.JsonString) value).getString()));
            request.context(context);
        }
        // Attribute criteria, only when the scenario names them: an unset optional stays off the wire.
        if (config.containsKey("attributes") && !config.isNull("attributes")) {
            request.attributes(config.getJsonArray("attributes").getValuesAs(JsonObject.class).stream()
                    .map(attribute -> new VariantSelectionAttribute()
                            .catalogKey(optional(attribute, "catalogKey"))
                            .key(attribute.getString("key"))
                            .value(attribute.getString("value"))
                            .required(attribute.containsKey("required") && !attribute.isNull("required")
                                    ? attribute.getBoolean("required")
                                    : null))
                    .collect(Collectors.toList()));
        }
        reportGeneration(baseUrl, config, request);
    }

    /**
     * Submits a generation request and reports what the client parsed from the job it answered
     * with, or from the problem it raised.
     */
    private static void reportGeneration(String baseUrl, JsonObject config, GenerateDocumentRequest request) {
        try (Response response = clients(baseUrl, config)
                .api(GenerationApi.class)
                .generateDocumentWithHttpInfo(config.getString("tenantKey"), request)) {
            GenerationJobResponse job = response.readEntity(GenerationJobResponse.class);
            Map<String, Object> values = new java.util.LinkedHashMap<>();
            values.put("requestId", String.valueOf(job.getRequestId()));
            values.put("status", String.valueOf(job.getStatus()));
            values.put("jobType", String.valueOf(job.getJobType()));
            values.put("total", job.getTotal() == null ? "null" : job.getTotal());
            values.put("location", String.valueOf(response.getHeaderString("Location")));
            values.put("cancelReason", String.valueOf(job.getCancelReason()));
            values.putAll(interactiveFields(job.getInteractive()));
            values.put(
                    "interactiveMissingFields",
                    job.getInteractive() == null || job.getInteractive().getMissingFields() == null
                            ? "null"
                            : job.getInteractive().getMissingFields().stream()
                                    .map(field -> field.getPath())
                                    .collect(Collectors.joining(",")));
            report(baseUrl, values);
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemTiedVariants", String.join(",", e.getTiedVariants()),
                            "problemFieldCodes",
                                    e.getErrors().stream()
                                            .map(error -> error.getField() + ":"
                                                    + (error.getCode() == null ? "null" : error.getCode()))
                                            .collect(Collectors.joining(","))));
        }
    }

    /** What a job's {@code interactive} echo says, each member {@code null} when the job has none. */
    private static Map<String, Object> interactiveFields(InteractiveGenerationDto interactive) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("interactiveTrigger", interactive == null ? "null" : String.valueOf(interactive.getTrigger()));
        values.put("interactiveUrl", interactive == null ? "null" : String.valueOf(interactive.getUrl()));
        values.put("interactiveExpiresAt", instant(interactive == null ? null : interactive.getExpiresAt()));
        values.put("interactiveUrlExpiresAt", instant(interactive == null ? null : interactive.getUrlExpiresAt()));
        return values;
    }

    /** {@code config.interactive} as the request's {@code interactive}, each member only when the config gives it. */
    private static InteractiveGenerationRequest interactiveRequest(JsonObject config) {
        if (!config.containsKey("interactive") || config.isNull("interactive")) {
            return null;
        }
        JsonObject interactive = config.getJsonObject("interactive");
        InteractiveGenerationRequest request = new InteractiveGenerationRequest()
                .trigger(InteractiveGenerationTrigger.fromValue(interactive.getString("trigger")))
                .expiresInMinutes(interactive.containsKey("expiresInMinutes") && !interactive.isNull("expiresInMinutes")
                        ? interactive.getInt("expiresInMinutes")
                        : null)
                .returnUrl(optional(interactive, "returnUrl"))
                .title(optional(interactive, "title"))
                .instructions(optional(interactive, "instructions"))
                .locale(optional(interactive, "locale"));
        if (interactive.containsKey("links") && !interactive.isNull("links")) {
            request.links(interactive.getJsonArray("links").getValuesAs(JsonObject.class).stream()
                    .map(link -> new InteractiveGenerationLink().label(link.getString("label")).url(link.getString("url")))
                    .collect(Collectors.toList()));
        }
        return request;
    }

    /**
     * Renders again from an earlier item: the first item's {@code variantKey} and {@code data}, the
     * data handed from the response model to the request model as the client returned it, with no
     * conversion. That the generated types allow this, and that the data goes out as it came in, is
     * what the scenario checks.
     */
    private static void regenerateFromItem(String baseUrl, JsonObject config) {
        DocumentGenerationItemDto item = clients(baseUrl, config)
                .api(GenerationApi.class)
                .listGenerationJobItems(
                        config.getString("tenantKey"), UUID.fromString(config.getString("requestId")), null, null, null)
                .getItems()
                .get(0);
        if (item.getData() == null) {
            throw new IllegalStateException("the item carries no data");
        }
        GenerateDocumentRequest request = new GenerateDocumentRequest()
                .namespace(config.getString("namespace"))
                .catalogKey(config.getString("catalogKey"))
                .templateKey(config.getString("templateKey"))
                .variantKey(item.getVariantKey())
                .data(item.getData())
                .versionRange(optional(config, "versionRange"))
                .interactive(interactiveRequest(config));
        reportGeneration(baseUrl, config, request);
    }

    /**
     * A partial update that sets only the members the scenario names. Everything the caller did not
     * name must stay off the wire: a server built to a contract before 2.0 reads a null on these as
     * "clear this", so a serializer that writes nulls for unset properties turns "rename this
     * consumer" into "rename it and erase its description, contact and expiry". An empty
     * {@code description} is a value, and goes out as is.
     */
    private static void updateConsumer(String baseUrl, JsonObject config) {
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(ConsumersApi.class)
                        .updateConsumerWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("consumerId"),
                                new UpdateConsumerRequest()
                                        .name(optional(config, "name"))
                                        .description(optional(config, "description"))
                                        .clearExpiresAt(optionalBoolean(config, "clearExpiresAt"))
                                        .grantedPermissions(grantedPermissions(config)),
                                optional(config, "ifMatch")),
                response -> {
                    ConsumerDto consumer = response.readEntity(ConsumerDto.class);
                    return Map.of(
                            "id", String.valueOf(consumer.getId()),
                            "name", String.valueOf(consumer.getName()),
                            "lastModified", instant(consumer.getLastModified()));
                });
    }

    /** The scenario's {@code grantedPermissions}, bound as the client binds a response, or null. */
    private static ConsumerPermissions grantedPermissions(JsonObject config) {
        if (!config.containsKey("grantedPermissions") || config.isNull("grantedPermissions")) {
            return null;
        }
        try (var jsonb = JsonbBuilder.create()) {
            return jsonb.fromJson(config.get("grantedPermissions").toString(), ConsumerPermissions.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Calls an update through its header-exposing sibling and reports what {@code fields} read from
     * the response plus its {@code ETag} exactly as received ({@code null} when absent). A problem
     * response is reported by its slug and status instead.
     */
    private static void conditionalUpdate(
            String baseUrl,
            java.util.function.Supplier<Response> call,
            java.util.function.Function<Response, Map<String, Object>> fields) {
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        try (Response response = call.get()) {
            values.putAll(fields.apply(response));
            values.put("etag", String.valueOf(response.getHeaderString("ETag")));
        } catch (ProblemDetailException e) {
            values.clear();
            values.put("problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug());
            values.put("problemStatus", e.getStatusCode());
        }
        report(baseUrl, values);
    }

    /**
     * One poll to learn the partition assignment from the {@code _meta} line, then the routing
     * helpers. The values are reported rather than asserted here: the harness holds all four
     * clients to the same answers, which is the only way four independent murmur3 implementations
     * stay in step.
     */
    private static void routing(String baseUrl, JsonObject config) {
        ResultCollector collector = ResultCollector.builder()
                .collectApi(clients(baseUrl, config).api(GenerationCollectApi.class))
                .tenantKey(config.getString("tenantKey"))
                .registerShutdownHook(false)
                .handler(result -> {})
                .build();

        collector.collectOnce();

        List<String> keys = config.getJsonArray("keys").getValuesAs(jakarta.json.JsonString::getString);
        PartitionAssignment assignment = collector.getPartitionAssignment();
        report(
                baseUrl,
                Map.of(
                        "partitionTotal", assignment == null ? -1 : assignment.getTotal(),
                        "partitions",
                                keys.stream()
                                        .map(key -> key + ":" + collector.partitionFor(key))
                                        .collect(Collectors.joining(",")),
                        "routed",
                                keys.stream()
                                        .map(key -> key + "=" + collector.routingKeyToMe(key))
                                        .collect(Collectors.joining(",")),
                        "routedPartitions",
                                keys.stream()
                                        .map(key -> String.valueOf(collector.partitionFor(collector.routingKeyToMe(key))))
                                        .collect(Collectors.joining(",")),
                        "mineFlags",
                                keys.stream()
                                        .map(key -> String.valueOf(collector.isMyPartition(key)))
                                        .collect(Collectors.joining(","))));
    }

    /**
     * Downloads a document and reports what arrived, byte for byte.
     *
     * The four clients return four different things here — a File, a FileParameter, a bytearray —
     * and the only thing that has to be identical is the content. A stack that decodes a PDF as
     * text corrupts every document it fetches, silently and irreversibly, so the fixture is
     * deliberately not valid UTF-8.
     */
    private static void downloadDocument(String baseUrl, JsonObject config) throws Exception {
        File file = clients(baseUrl, config)
                .api(GenerationApi.class)
                .downloadDocument(config.getString("tenantKey"), UUID.fromString(config.getString("documentId")));
        reportBytes(baseUrl, Files.readAllBytes(file.toPath()));
    }

    /**
     * Asks for the standard texts a rich-text field offers, sending only the members the scenario
     * sets, and reports what the client parsed: each text's placeholders and summary, and the
     * {@code value} and {@code blank} nodes it finds anywhere in its free-form {@code content}.
     */
    private static void getTextOptions(String baseUrl, JsonObject config) {
        TextOptionsRequest request = new TextOptionsRequest()
                .namespace(config.getString("namespace"))
                .catalogKey(config.getString("catalogKey"))
                .templateKey(config.getString("templateKey"))
                .field(config.getString("field"))
                .versionRange(optional(config, "versionRange"))
                .data(config.containsKey("data") && !config.isNull("data") ? config.getJsonObject("data") : null)
                .tags(config.containsKey("tags") && !config.isNull("tags")
                        ? config.getJsonArray("tags").getValuesAs(jakarta.json.JsonString.class).stream().map(jakarta.json.JsonString::getString).toList()
                        : null)
                .query(optional(config, "query"))
                .limit(config.containsKey("limit") && !config.isNull("limit") ? config.getInt("limit") : null);
        TextOptionsResponse answer = clients(baseUrl, config)
                .api(GenerationApi.class)
                .getTextOptions(config.getString("tenantKey"), request);
        List<String> values = new java.util.ArrayList<>();
        List<String> blanks = new java.util.ArrayList<>();
        List<String> placeholders = new java.util.ArrayList<>();
        List<String> placeholderValues = new java.util.ArrayList<>();
        for (TextOption text : answer.getTexts()) {
            for (Object node : text.getContent()) {
                textNodes(node, values, blanks);
            }
            for (TextOptionPlaceholder placeholder : text.getPlaceholders()) {
                placeholders.add(text.getKey() + "/" + placeholder.getId() + ":" + placeholder.getStatus().value());
                placeholderValues.add(placeholder.getValue() == null ? "null" : placeholder.getValue());
            }
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("release", answer.getRelease() == null ? "null" : answer.getRelease());
        report.put("variant", answer.getVariant());
        report.put("language", answer.getLanguage());
        report.put("total", answer.getTotal());
        report.put("textKeys", answer.getTexts().stream().map(TextOption::getKey).collect(Collectors.joining(",")));
        report.put("textCatalogs", answer.getTexts().stream().map(t -> t.getCatalog() == null ? "null" : t.getCatalog()).collect(Collectors.joining(",")));
        report.put("textDescriptions", answer.getTexts().stream().map(t -> t.getDescription() == null ? "null" : t.getDescription()).collect(Collectors.joining("|")));
        report.put("placeholders", String.join(",", placeholders));
        report.put("placeholderValues", String.join("|", placeholderValues));
        report.put("summaries", answer.getTexts().stream()
                .map(t -> t.getKey() + "=" + t.getSummary().getFound() + "+" + t.getSummary().getMissing() + "+" + t.getSummary().getBlanks())
                .collect(Collectors.joining(",")));
        report.put("references", answer.getTexts().stream()
                .map(t -> t.getReference().getText() + "@" + (t.getReference().getCatalog() == null ? "null" : t.getReference().getCatalog()))
                .collect(Collectors.joining(",")));
        report.put("contentValues", String.join(",", values));
        report.put("contentBlanks", String.join("|", blanks));
        report(baseUrl, report);
    }

    /** Walks rich text depth first: each {@code value} node as {@code text/id:marks}, each {@code blank} node's label. */
    private static void textNodes(Object node, List<String> values, List<String> blanks) {
        if (!(node instanceof Map<?, ?> map)) {
            return;
        }
        Map<?, ?> attrs = map.get("attrs") instanceof Map<?, ?> a ? a : Map.of();
        String type = plain(map.get("type"));
        if ("value".equals(type)) {
            List<String> marks = new java.util.ArrayList<>();
            if (map.get("marks") instanceof List<?> list) {
                for (Object mark : list) {
                    marks.add(plain(((Map<?, ?>) mark).get("type")));
                }
            }
            values.add(plain(attrs.get("text")) + "/" + plain(attrs.get("id")) + ":" + (marks.isEmpty() ? "none" : String.join("+", marks)));
        } else if ("blank".equals(type)) {
            blanks.add(plain(attrs.get("label")));
        }
        if (map.get("content") instanceof List<?> children) {
            for (Object child : children) {
                textNodes(child, values, blanks);
            }
        }
    }

    /** A free-form value as text, whether the JSON binding gave a Java string or a JSON-P one. */
    private static String plain(Object value) {
        return value instanceof jakarta.json.JsonString string ? string.getString() : String.valueOf(value);
    }

    /**
     * Previews a document of the release {@code config.releaseId}, with {@code config.dataHandling} when
     * present, and reports what arrived, byte for byte. Only the members the scenario sets are sent.
     */
    private static void previewDocument(String baseUrl, JsonObject config) throws Exception {
        PreviewDocumentRequest request = new PreviewDocumentRequest()
                .registry(optional(config, "registry"))
                .namespace(config.getString("namespace"))
                .catalogKey(config.getString("catalogKey"))
                .templateKey(config.getString("templateKey"))
                .releaseId(optional(config, "releaseId"))
                .data(config.getJsonObject("data"));
        JsonObject members = config.getJsonObject("dataHandling");
        if (members != null) {
            PreviewDataHandling handling = new PreviewDataHandling();
            if (members.containsKey("missing")) {
                handling.missing(PreviewFaultHandling.fromValue(members.getString("missing")));
            }
            if (members.containsKey("invalid")) {
                handling.invalid(PreviewFaultHandling.fromValue(members.getString("invalid")));
            }
            if (members.containsKey("used")) {
                handling.used(PreviewUsageHandling.fromValue(members.getString("used")));
            }
            request.dataHandling(handling);
        }
        File file = clients(baseUrl, config)
                .api(GenerationApi.class)
                .previewDocument(config.getString("tenantKey"), request);
        reportBytes(baseUrl, Files.readAllBytes(file.toPath()));
    }

    /**
     * Lists documents with the catalog and template filters the scenario sets, each sent only when
     * set, and reports what the client made of the page.
     */
    /** Reads a generation job's status and reports its counts; the job carries no items. */
    private static void getGenerationJobStatus(String baseUrl, JsonObject config) {
        DocumentGenerationJobDto job = clients(baseUrl, config)
                .api(GenerationApi.class)
                .getGenerationJobStatus(config.getString("tenantKey"), java.util.UUID.fromString(config.getString("requestId")));
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("requestId", String.valueOf(job.getRequestId()));
        values.put("status", String.valueOf(job.getStatus()));
        values.put("jobType", String.valueOf(job.getJobType()));
        values.put("total", job.getTotal());
        values.put("completedCount", job.getCompletedCount());
        values.put("failedCount", job.getFailedCount());
        values.put("cancelReason", String.valueOf(job.getCancelReason()));
        values.putAll(interactiveFields(job.getInteractive()));
        report(baseUrl, values);
    }

    /** Lists a page of a generation job's items, {@code status}, {@code page} and {@code size} each sent only when set. */
    private static void listGenerationJobItems(String baseUrl, JsonObject config) {
        String status = optional(config, "status");
        GenerationJobItemListResponse response = clients(baseUrl, config)
                .api(GenerationApi.class)
                .listGenerationJobItems(
                        config.getString("tenantKey"),
                        java.util.UUID.fromString(config.getString("requestId")),
                        status == null ? null : GenerationItemStatus.fromValue(status),
                        config.containsKey("page") && !config.isNull("page") ? config.getInt("page") : null,
                        config.containsKey("size") && !config.isNull("size") ? config.getInt("size") : null);
        List<DocumentGenerationItemDto> items = response.getItems();
        report(
                baseUrl,
                Map.of(
                        "itemIds", items.stream().map(item -> String.valueOf(item.getItemId())).collect(Collectors.joining(",")),
                        "statuses", items.stream().map(item -> String.valueOf(item.getStatus())).collect(Collectors.joining(",")),
                        "documentIds", items.stream().map(item -> String.valueOf(item.getDocumentId())).collect(Collectors.joining(",")),
                        "correlationIds", items.stream().map(item -> String.valueOf(item.getCorrelationId())).collect(Collectors.joining(",")),
                        "cancelReasons", items.stream().map(item -> String.valueOf(item.getCancelReason())).collect(Collectors.joining(",")),
                        "dataMembers", items.stream().map(item -> dataMembers(item.getData())).collect(Collectors.joining(";")),
                        "editedFields", items.stream().map(item -> editedFields(item.getEditedFields())).collect(Collectors.joining(";")),
                        "contexts", items.stream().map(item -> context(item.getContext())).collect(Collectors.joining(";")),
                        "total", String.valueOf(response.getPage().getTotal())));
    }

    private static void listDocuments(String baseUrl, JsonObject config) {
        List<DocumentDto> documents = clients(baseUrl, config)
                .api(GenerationApi.class)
                .listDocuments(
                        config.getString("tenantKey"),
                        optional(config, "templateKey"),
                        null,
                        null,
                        null,
                        optional(config, "registry"),
                        optional(config, "namespace"),
                        optional(config, "catalogKey"))
                .getItems();

        report(
                baseUrl,
                Map.of(
                        "catalogs", documents.stream()
                                .map(document -> document.getRegistry() + "/" + document.getNamespace() + "/" + document.getCatalogKey())
                                .collect(Collectors.joining(",")),
                        "templateKeys", documents.stream().map(DocumentDto::getTemplateKey).collect(Collectors.joining(",")),
                        "variantKeys", documents.stream().map(DocumentDto::getVariantKey).collect(Collectors.joining(","))));
    }

    /**
     * Searches the tenant (alpha) with the filters the scenario sets, each sent only when set, and
     * reports the grouped hits: per hit its catalogs, their states and the variants that matched.
     */
    private static void searchTenant(String baseUrl, JsonObject config) {
        SearchResults results = clients(baseUrl, config)
                .api(SearchApi.class)
                .searchTenant(
                        config.getString("tenantKey"),
                        optional(config, "q"),
                        optional(config, "kind"),
                        optional(config, "registry"),
                        optional(config, "namespace"),
                        optional(config, "catalogKey"),
                        optionalBoolean(config, "supplied"),
                        optionalBoolean(config, "changed"),
                        optional(config, "sort"),
                        config.containsKey("page") && !config.isNull("page") ? config.getInt("page") : null,
                        config.containsKey("size") && !config.isNull("size") ? config.getInt("size") : null);
        List<SearchHit> hits = results.getItems();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("kinds", hits.stream().map(SearchHit::getKind).collect(Collectors.joining(",")));
        values.put("keys", hits.stream().map(SearchHit::getKey).collect(Collectors.joining(",")));
        values.put("names", hits.stream().map(SearchHit::getName).collect(Collectors.joining("|")));
        values.put("catalogs", hits.stream()
                .map(hit -> hit.getCatalogs().stream()
                        .map(c -> c.getRegistry() + "/" + c.getNamespace() + "/" + c.getCatalogKey() + "#" + c.getReleaseId()
                                + "@" + String.valueOf(c.getVersion()))
                        .collect(Collectors.joining("+")))
                .collect(Collectors.joining(";")));
        values.put("catalogStates", hits.stream()
                .map(hit -> hit.getCatalogs().stream()
                        .map(c -> c.getEditable() + ":" + String.valueOf(c.getReadOnlyReason()) + ":" + String.valueOf(c.getStatus()))
                        .collect(Collectors.joining("+")))
                .collect(Collectors.joining(";")));
        values.put("variants", hits.stream()
                .map(hit -> hit.getVariants().stream().map(v -> v.getKey()).collect(Collectors.joining("+")))
                .collect(Collectors.joining(";")));
        values.put("counts", results.getCounts().stream()
                .map(count -> count.getKind() + "=" + count.getTotal())
                .collect(Collectors.joining(",")));
        values.put("total", String.valueOf(results.getPage().getTotal()));
        report(baseUrl, values);
    }

    /**
     * Lists images and reports what the client made of them. Keys may be UUIDs or readable names, and
     * an SVG's dimensions are null, which must stay null rather than become 0.
     */
    private static void listImages(String baseUrl, JsonObject config) {
        List<ImageDto> images = clients(baseUrl, config)
                .api(ImagesApi.class)
                .listImages(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), config.getString("q"), null, null)
                .getItems();

        report(
                baseUrl,
                Map.of(
                        "imageKeys", images.stream().map(ImageDto::getKey).collect(Collectors.joining(",")),
                        "widths", images.stream().map(image -> String.valueOf(image.getWidth())).collect(Collectors.joining(",")),
                        "heights", images.stream().map(image -> String.valueOf(image.getHeight())).collect(Collectors.joining(",")),
                        "mediaTypes", images.stream().map(ImageDto::getMediaType).collect(Collectors.joining(","))));
    }

    /**
     * Uploads an image. The generated method takes a {@link File}, so the bytes go to a file named the
     * way the caller wants the part named: the part's filename comes from the file.
     */
    private static void uploadImage(String baseUrl, JsonObject config) throws Exception {
        Path directory = Files.createTempDirectory("conformance-upload");
        File file = Files.write(
                        directory.resolve(config.getString("filename")),
                        Base64.getDecoder().decode(config.getString("fileBase64")))
                .toFile();
        try {
            ImageDto image = clients(baseUrl, config)
                    .api(ImagesApi.class)
                    .uploadImage(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), file, config.getString("name"), null);
            report(baseUrl, Map.of("imageKey", image.getKey(), "imageName", image.getName()));
        } finally {
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(directory);
        }
    }

    /**
     * Imports a catalog archive. Like an image upload, the bytes go to a file named the way the part
     * should be named; {@code registry} and {@code namespace} are sent only when the scenario names
     * them (a null field is left out). A refusal is reported by its problem.
     */
    private static void importCatalog(String baseUrl, JsonObject config) throws Exception {
        Path directory = Files.createTempDirectory("conformance-import");
        File file = Files.write(
                        directory.resolve(config.getString("filename")),
                        Base64.getDecoder().decode(config.getString("fileBase64")))
                .toFile();
        try {
            ImportCatalogResponse imported;
            try {
                imported = clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .importCatalog(
                                config.getString("tenantKey"),
                                file,
                                optional(config, "registry"),
                                optional(config, "namespace"));
            } catch (ProblemDetailException e) {
                report(
                        baseUrl,
                        Map.of(
                                "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                                "problemStatus", e.getStatusCode()));
                return;
            }
            report(
                    baseUrl,
                    Map.of(
                            "registry", String.valueOf(imported.getRegistry()),
                            "namespace", String.valueOf(imported.getNamespace()),
                            "catalogKey", String.valueOf(imported.getCatalogKey()),
                            "version", String.valueOf(imported.getVersion()),
                            "newlyInstalled", String.valueOf(imported.getNewlyInstalled()),
                            "total", String.valueOf(imported.getTotal())));
        } finally {
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(directory);
        }
    }

    /**
     * Installs a release a catalog's source offers, named in the path. A refusal or a
     * failing source is reported by its problem, missing dependencies included.
     */
    private static void installCatalogRelease(String baseUrl, JsonObject config) {
        InstallCatalogReleaseResponse installed;
        try {
            installed = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .installCatalogRelease(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("version"));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemMissingDependencies",
                                    joined(
                                            e.getMissingDependencies(),
                                            (MissingDependency dependency) -> dependency.getRegistry() + "/"
                                                    + dependency.getNamespace() + "/" + dependency.getCatalogKey()
                                                    + "@" + dependency.getVersion() + ":"
                                                    + dependency.getReason()),
                            "problemRequiredPermission",
                                    e.getRequiredPermission() == null ? "null" : e.getRequiredPermission()));
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "registry", String.valueOf(installed.getRegistry()),
                        "namespace", String.valueOf(installed.getNamespace()),
                        "catalogKey", String.valueOf(installed.getCatalogKey()),
                        "version", String.valueOf(installed.getVersion()),
                        "newlyInstalled", String.valueOf(installed.getNewlyInstalled()),
                        "total", String.valueOf(installed.getTotal()),
                        "installedDependencies",
                                joined(orEmpty(installed.getInstalledDependencies()), Driver::installedRelease),
                        "presentDependencies",
                                joined(orEmpty(installed.getPresentDependencies()), Driver::installedRelease)));
    }

    /** An installed release as {@code registry/namespace/catalogKey@version#releaseId}. */
    private static String installedRelease(CatalogReleaseRefDto release) {
        return release.getRegistry() + "/" + release.getNamespace() + "/" + release.getCatalogKey()
                + "@" + release.getVersion() + "#" + release.getReleaseId();
    }

    /**
     * Lists the releases a catalog's source offers that the tenant lacks, reporting every
     * one in order. A failing source is reported by its problem.
     */
    private static void listAvailableCatalogReleases(String baseUrl, JsonObject config) {
        AvailableCatalogReleases releases;
        try {
            releases = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .listAvailableCatalogReleases(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.containsKey("page") && !config.isNull("page") ? config.getInt("page") : null,
                            config.containsKey("size") && !config.isNull("size") ? config.getInt("size") : null);
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode()));
            return;
        }
        List<AvailableReleaseDto> available = orEmpty(releases.getAvailable());
        report(
                baseUrl,
                Map.of(
                        "registry", String.valueOf(releases.getRegistry()),
                        "namespace", String.valueOf(releases.getNamespace()),
                        "catalogKey", String.valueOf(releases.getCatalogKey()),
                        "total", String.valueOf(releases.getPage().getTotal()),
                        "availableComparedTo",
                                available.stream()
                                        .map(release -> release.getVersion() + "=" + release.getComparedTo())
                                        .collect(Collectors.joining(";")),
                        "availableChanges",
                                available.stream()
                                        .map(release -> release.getVersion() + "="
                                                + orEmpty(release.getChanges()).stream()
                                                        .map(change -> change.getType() + "/" + change.getKey() + ":"
                                                                + change.getChange())
                                                        .collect(Collectors.joining("+")))
                                        .collect(Collectors.joining(";")),
                        "availableDependencies",
                                available.stream()
                                        .map(release -> release.getVersion() + "="
                                                + orEmpty(release.getDependencies()).stream()
                                                        .map((AvailableReleaseDependencyDto dependency) ->
                                                                dependency.getRegistry() + "/"
                                                                        + dependency.getNamespace() + "/"
                                                                        + dependency.getCatalogKey() + "@"
                                                                        + dependency.getVersion() + ":"
                                                                        + dependency.getPresent())
                                                        .collect(Collectors.joining("+")))
                                        .collect(Collectors.joining(";"))));
    }

    private static <T> List<T> orEmpty(List<T> items) {
        return items == null ? List.of() : items;
    }

    private static void downloadImage(String baseUrl, JsonObject config) throws Exception {
        File file = clients(baseUrl, config)
                .api(ImagesApi.class)
                .downloadImageContent(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), config.getString("imageKey"));
        reportBytes(baseUrl, Files.readAllBytes(file.toPath()));
    }

    private static void deleteImage(String baseUrl, JsonObject config) {
        clients(baseUrl, config)
                .api(ImagesApi.class)
                .deleteImage(config.getString("tenantKey"), config.getString("registry"), config.getString("namespace"), config.getString("catalogKey"), config.getString("release"), config.getString("imageKey"), config.getBoolean("force"));
    }

    private static void listCatalogDependencies(String baseUrl, JsonObject config) {
        reportDependencies(
                baseUrl,
                clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .listCatalogDependencies(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"))
                        .getItems());
    }

    /** Replaces the declared dependencies and reports every field of the answer, a null as {@code null}. */
    private static void updateCatalogDependencies(String baseUrl, JsonObject config) {
        List<CatalogDependencyRequirement> dependencies = config.getJsonArray("dependencies").stream()
                .map(JsonValue::asJsonObject)
                .map(dependency -> new CatalogDependencyRequirement()
                        .alias(optional(dependency, "alias"))
                        .registry(optional(dependency, "registry"))
                        .namespace(dependency.getString("namespace"))
                        .catalogKey(dependency.getString("catalogKey"))
                        .version(optional(dependency, "version"))
                        .releaseId(optional(dependency, "releaseId")))
                .collect(Collectors.toList());

        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .updateCatalogDependenciesWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                new UpdateCatalogDependenciesRequest().dependencies(dependencies),
                                optional(config, "ifMatch")),
                response -> dependencyFields(
                        response.readEntity(CatalogDependencyListResponse.class).getItems()));
    }

    /**
     * Reports declared dependencies as parsed. A declaration that names a draft, or pins no release
     * (migrated from wire v7), has a null {@code version}, and one that pins a release a null
     * {@code releaseId}; each is reported as {@code null} rather than lost.
     */
    private static void reportDependencies(String baseUrl, List<CatalogDependencyDto> items) {
        report(baseUrl, dependencyFields(items));
    }

    private static Map<String, Object> dependencyFields(List<CatalogDependencyDto> items) {
        return Map.of(
                        "aliases", joined(items, CatalogDependencyDto::getAlias),
                        "registries", joined(items, CatalogDependencyDto::getRegistry),
                        "namespaces", joined(items, CatalogDependencyDto::getNamespace),
                        "catalogKeys", joined(items, CatalogDependencyDto::getCatalogKey),
                        "versions", joined(items, CatalogDependencyDto::getVersion),
                        "releaseIds", joined(items, dependency -> String.valueOf(dependency.getReleaseId())),
                        "contentHashes", joined(items, CatalogDependencyDto::getContentHash));
    }

    private static void createCatalogRelease(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(CatalogsApi.class)
                .createCatalogReleaseWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        new CreateCatalogReleaseRequest()
                                .name(config.getString("name"))
                                .from(optional(config, "from")))) {
            CatalogReleaseDto release = response.readEntity(CatalogReleaseDto.class);
            report(
                    baseUrl,
                    Map.of(
                            "version", String.valueOf(release.getVersion()),
                            "releaseId", String.valueOf(release.getReleaseId()),
                            "name", String.valueOf(release.getName()),
                            "status", String.valueOf(release.getStatus()),
                            "base", String.valueOf(release.getBase()),
                            "createdFrom", String.valueOf(release.getCreatedFrom()),
                            "releasedAt", instant(release.getReleasedAt()),
                            "location", String.valueOf(response.getHeaderString("Location"))));
        }
    }

    private static void listCatalogReleases(String baseUrl, JsonObject config) {
        String status = optional(config, "status");
        List<CatalogReleaseDto> releases = clients(baseUrl, config)
                .api(CatalogsApi.class)
                .listCatalogReleases(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        status == null ? null : CatalogReleaseStatus.fromValue(status),
                        optional(config, "contentHash"),
                        null,
                        null)
                .getItems();
        report(
                baseUrl,
                Map.of(
                        "versions", joined(releases, CatalogReleaseDto::getVersion),
                        "releaseIds", joined(releases, release -> String.valueOf(release.getReleaseId())),
                        "names",
                                releases.stream()
                                        .map(release -> String.valueOf(release.getName()))
                                        .collect(Collectors.joining("|")),
                        "statuses", joined(releases, release -> String.valueOf(release.getStatus())),
                        "bases", joined(releases, CatalogReleaseDto::getBase),
                        "createdFrom", joined(releases, release -> String.valueOf(release.getCreatedFrom())),
                        "behindCounts", joined(releases, release -> String.valueOf(behind(release).size())),
                        "contentHashes", joined(releases, CatalogReleaseDto::getContentHash)));
    }

    /** Reads one template ({@code getTemplate}), reporting its key and the theme it names. */
    private static void getTemplate(String baseUrl, JsonObject config) {
        TemplateDto template = clients(baseUrl, config)
                .api(TemplatesApi.class)
                .getTemplate(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("templateKey"));
        CatalogThemeReference theme = template.getTheme();
        report(
                baseUrl,
                Map.of(
                        "key", String.valueOf(template.getKey()),
                        "themeKey", theme == null ? "null" : String.valueOf(theme.getKey()),
                        "themeCatalogKey", theme == null ? "null" : String.valueOf(theme.getCatalogKey())));
    }

    private static void getCatalogRelease(String baseUrl, JsonObject config) {
        CatalogReleaseDto release = clients(baseUrl, config)
                .api(CatalogsApi.class)
                .getCatalogRelease(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"));
        List<ReleaseDependencyDto> dependencies =
                release.getDependencies() == null ? List.of() : release.getDependencies();
        report(
                baseUrl,
                Map.ofEntries(
                        Map.entry("version", String.valueOf(release.getVersion())),
                        Map.entry("releaseId", String.valueOf(release.getReleaseId())),
                        Map.entry("name", String.valueOf(release.getName())),
                        Map.entry("status", String.valueOf(release.getStatus())),
                        Map.entry("releasedAt", instant(release.getReleasedAt())),
                        Map.entry(
                                "fingerprint",
                                release.getFingerprint() == null ? "null" : release.getFingerprint()),
                        Map.entry("contentHash", String.valueOf(release.getContentHash())),
                        Map.entry(
                                "dependencies",
                                joined(
                                        dependencies,
                                        dependency -> dependency.getRegistry() + "/" + dependency.getNamespace() + "/"
                                                + dependency.getCatalogKey() + "@"
                                                + dependency.getVersion())),
                        Map.entry("dependencyAliases", joined(dependencies, ReleaseDependencyDto::getAlias)),
                        Map.entry("dependencyContentHashes", joined(dependencies, ReleaseDependencyDto::getContentHash)),
                        Map.entry(
                                "deployedTo",
                                release.getDeployedTo() == null ? "null" : String.join(",", release.getDeployedTo())),
                        Map.entry(
                                "behind",
                                behind(release).stream()
                                        .map(Driver::behindRelease)
                                        .collect(Collectors.joining(";")))));
    }

    /** One release a draft is behind, as {@code version=type/key:change+type/key:change}. */
    private static String behindRelease(BehindReleaseDto release) {
        List<ReleasedChangeDto> changes = release.getChanges() == null ? List.of() : release.getChanges();
        return release.getVersion() + "="
                + changes.stream()
                        .map(change -> change.getType() + "/" + change.getKey() + ":" + change.getChange())
                        .collect(Collectors.joining("+"));
    }

    private static List<BehindReleaseDto> behind(CatalogReleaseDto release) {
        return release.getBehind() == null ? List.of() : release.getBehind();
    }

    /** Renames a draft; only the name is sent, to its unchanged address. */
    private static void updateCatalogRelease(String baseUrl, JsonObject config) {
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .updateCatalogReleaseWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                new UpdateCatalogReleaseRequest().name(config.getString("name")),
                                optional(config, "ifMatch")),
                response -> {
                    CatalogReleaseDto release = response.readEntity(CatalogReleaseDto.class);
                    return Map.of(
                            "version", String.valueOf(release.getVersion()),
                            "releaseId", String.valueOf(release.getReleaseId()),
                            "name", String.valueOf(release.getName()),
                            "status", String.valueOf(release.getStatus()),
                            "base", String.valueOf(release.getBase()));
                });
    }

    /** Sets a draft's default theme and presets; no name goes out, and an unset qualifier stays off the wire. */
    private static void setCatalogReleaseThemeSettings(String baseUrl, JsonObject config) {
        // Present, an empty array included, goes out as given; absent stays off the wire.
        List<CatalogPresetDto> presets = config.containsKey("presets") && !config.isNull("presets")
                ? config.getJsonArray("presets").stream()
                        .map(JsonValue::asJsonObject)
                        .map(preset -> new CatalogPresetDto()
                                .key(preset.getString("key"))
                                .name(preset.getString("name"))
                                .description(optional(preset, "description")))
                        .collect(Collectors.toList())
                : null;
        String themeKey = optional(config, "defaultThemeKey");
        CatalogReleaseDto release = clients(baseUrl, config)
                .api(CatalogsApi.class)
                .updateCatalogRelease(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        new UpdateCatalogReleaseRequest()
                                .defaultTheme(themeKey == null
                                        ? null
                                        : new CatalogThemeReference()
                                                .key(themeKey)
                                                .catalogKey(optional(config, "defaultThemeCatalogKey")))
                                .clearDefaultTheme(optionalBoolean(config, "clearDefaultTheme"))
                                .presets(presets),
                        null);
        List<CatalogPresetDto> parsed = release.getPresets() == null ? List.of() : release.getPresets();
        CatalogThemeReference defaultTheme = release.getDefaultTheme();
        report(
                baseUrl,
                Map.of(
                        "releaseId", String.valueOf(release.getReleaseId()),
                        "name", String.valueOf(release.getName()),
                        "defaultThemeKey", defaultTheme == null ? "null" : String.valueOf(defaultTheme.getKey()),
                        "defaultThemeCatalogKey", defaultTheme == null ? "null" : String.valueOf(defaultTheme.getCatalogKey()),
                        "presetKeys", parsed.stream().map(CatalogPresetDto::getKey).collect(Collectors.joining(",")),
                        "presetNames", parsed.stream().map(CatalogPresetDto::getName).collect(Collectors.joining("|")),
                        "presetDescriptions", parsed.stream().map(p -> String.valueOf(p.getDescription())).collect(Collectors.joining("|"))));
    }

    private static void reportTheme(String baseUrl, ThemeDto theme) {
        List<CatalogThemeReference> bases = theme.getInheritsFrom() == null ? List.of() : theme.getInheritsFrom();
        report(
                baseUrl,
                Map.of(
                        "key", String.valueOf(theme.getKey()),
                        "inheritsFrom", bases.stream()
                                .map(base -> base.getCatalogKey() == null ? base.getKey() : base.getCatalogKey() + "/" + base.getKey())
                                .collect(Collectors.joining(","))));
    }

    private static List<CatalogThemeReference> inheritsFrom(JsonObject config) {
        return config.getJsonArray("inheritsFrom").stream()
                .map(JsonValue::asJsonObject)
                .map(base -> new CatalogThemeReference()
                        .key(base.getString("key"))
                        .catalogKey(optional(base, "catalogKey")))
                .collect(Collectors.toList());
    }

    /** Creates a theme that inherits from others; only what the scenario sets goes out. */
    private static void createTheme(String baseUrl, JsonObject config) {
        ThemeDto theme = clients(baseUrl, config)
                .api(ThemesApi.class)
                .createTheme(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        new CreateThemeRequest()
                                .key(config.getString("themeKey"))
                                .name(config.getString("name"))
                                .documentStyles(Map.of("color", config.getString("color")))
                                .inheritsFrom(inheritsFrom(config)));
        reportTheme(baseUrl, theme);
    }

    /** Replaces what a theme inherits from and clears its own settings; an empty list goes out as is. */
    private static void updateThemeInheritance(String baseUrl, JsonObject config) {
        ThemeDto theme = clients(baseUrl, config)
                .api(ThemesApi.class)
                .updateTheme(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("themeKey"),
                        new UpdateThemeRequest()
                                .inheritsFrom(inheritsFrom(config))
                                .clearPageSettings(optionalBoolean(config, "clearPageSettings"))
                                .clearSpacingUnit(optionalBoolean(config, "clearSpacingUnit")),
                        null);
        reportTheme(baseUrl, theme);
    }

    /** Reads a theme with what it inherits, and which theme each value came from. */
    private static void getResolvedTheme(String baseUrl, JsonObject config) {
        ResolvedThemeDto resolved = clients(baseUrl, config)
                .api(ThemesApi.class)
                .getResolvedTheme(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("themeKey"));
        Object color = ((Map<?, ?>) resolved.getTheme().getDocumentStyles()).get("color");
        report(
                baseUrl,
                Map.of(
                        "key", String.valueOf(resolved.getTheme().getKey()),
                        "color", String.valueOf(color),
                        "chain", resolved.getChain().stream()
                                .map(t -> t.getRegistry() + "/" + t.getNamespace() + "/" + t.getCatalogKey() + "@" + t.getVersion() + "/" + t.getThemeKey())
                                .collect(Collectors.joining(",")),
                        "sources", resolved.getSources().entrySet().stream()
                                .map(source -> source.getKey() + "=" + source.getValue())
                                .sorted()
                                .collect(Collectors.joining(","))));
    }

    /** The version a draft would be released as, and every reason, in order. */
    private static void previewCatalogDraftRelease(String baseUrl, JsonObject config) {
        CatalogDraftReleasePreview preview = clients(baseUrl, config)
                .api(CatalogsApi.class)
                .previewCatalogDraftRelease(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"));
        List<String> reasons = preview.getReasons() == null ? List.of() : preview.getReasons();
        report(
                baseUrl,
                Map.of(
                        "base", String.valueOf(preview.getBase()),
                        "changeKind", String.valueOf(preview.getChangeKind()),
                        "reasons", String.join("|", reasons),
                        "needed", String.valueOf(preview.getNeeded()),
                        "suggested", String.valueOf(preview.getSuggested())));
    }

    private static void deleteCatalogRelease(String baseUrl, JsonObject config) {
        try {
            clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .deleteCatalogRelease(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemDependents", e.getDependents().stream()
                                    .map(draft -> draft.getRegistry() + "/" + draft.getNamespace() + "/"
                                            + draft.getCatalogKey() + "#" + draft.getReleaseId() + "="
                                            + draft.getReleaseName())
                                    .collect(Collectors.joining("|")),
                            "problemHeldResources", String.join(",", e.getHeldResources())));
        }
    }

    /**
     * Releases a draft; each member is sent only when the scenario names it. A refusal is reported
     * as the problem it carried, with every unreleased dependency draft in order.
     */
    private static void releaseCatalogDraft(String baseUrl, JsonObject config) {
        ReleaseCatalogDraftResponse response;
        try {
            response = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .releaseCatalogDraft(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            new ReleaseCatalogDraftRequest()
                                    .version(optional(config, "version"))
                                    .notes(optional(config, "notes"))
                                    // The generated model leaves the list null until set; null stays off the wire.
                                    .acknowledgedBehind(
                                            config.containsKey("acknowledgedBehind") && !config.isNull("acknowledgedBehind")
                                                    ? config.getJsonArray("acknowledgedBehind")
                                                            .getValuesAs(jakarta.json.JsonString::getString)
                                                    : null)
                                    .releaseDependencies(optionalBoolean(config, "releaseDependencies")));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemUnreleasedDependencies",
                                    e.getUnreleasedDependencies().stream()
                                            .map(dependency -> dependency.getRegistry() + "/"
                                                    + dependency.getNamespace() + "/" + dependency.getCatalogKey()
                                                    + "#" + dependency.getReleaseId() + "=" + dependency.getReleaseName())
                                            .collect(Collectors.joining("|")),
                            "problemBehind", String.join(",", e.getBehind())));
            return;
        }
        List<CatalogDraftRefDto> draftsBehind =
                response.getDraftsBehind() == null ? List.of() : response.getDraftsBehind();
        List<ReleasedDependencyDto> released =
                response.getReleasedDependencies() == null ? List.of() : response.getReleasedDependencies();
        report(
                baseUrl,
                Map.of(
                        "version", String.valueOf(response.getRelease().getVersion()),
                        "status", String.valueOf(response.getRelease().getStatus()),
                        "releaseId", String.valueOf(response.getRelease().getReleaseId()),
                        "contentHash", String.valueOf(response.getRelease().getContentHash()),
                        "unchangedContent", String.valueOf(response.getUnchangedContent()),
                        "draftsBehind", draftsBehind.stream()
                                .map(draft -> draft.getRegistry() + "/" + draft.getNamespace() + "/"
                                        + draft.getCatalogKey() + "#" + draft.getReleaseId() + "="
                                        + draft.getReleaseName())
                                .collect(Collectors.joining("|")),
                        "releasedDependencies",
                                joined(
                                        released,
                                        dependency -> dependency.getRegistry() + "/" + dependency.getNamespace() + "/"
                                                + dependency.getCatalogKey() + "@"
                                                + dependency.getVersion())));
    }

    /** Previews merging the release {@code config.version} into the draft {@code config.release} (alpha). */
    private static void previewCatalogDraftMerge(String baseUrl, JsonObject config) {
        CatalogDraftMergePreview preview = clients(baseUrl, config)
                .api(CatalogsApi.class)
                // The generator puts the operation's own query parameter before the path's parameters.
                .previewCatalogDraftMerge(
                        config.getString("version"),
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"));
        List<CatalogDraftMergeResource> resources =
                preview.getResources() == null ? List.of() : preview.getResources();
        report(
                baseUrl,
                Map.ofEntries(
                        Map.entry("draft", String.valueOf(preview.getDraft())),
                        Map.entry("base", String.valueOf(preview.getBase())),
                        Map.entry("release", String.valueOf(preview.getRelease())),
                        Map.entry("alreadyMerged", String.valueOf(preview.getAlreadyMerged())),
                        Map.entry(
                                "resources",
                                joined(
                                        resources,
                                        r -> r.getResourceType() + "/" + r.getResourceKey() + ":" + r.getOutcome()
                                                + ":" + r.getDraftChange() + ":" + r.getReleaseChange())),
                        Map.entry(
                                "resourceNames",
                                resources.stream()
                                        .map(r -> String.valueOf(r.getName()))
                                        .collect(Collectors.joining("|"))),
                        Map.entry(
                                "resourceNeeds",
                                resources.stream()
                                        .filter(r -> r.getNeeds() != null && !r.getNeeds().isEmpty())
                                        .map(r -> r.getResourceType() + "/" + r.getResourceKey() + "="
                                                + String.join("+", r.getNeeds()))
                                        .collect(Collectors.joining(";"))),
                        Map.entry("unchanged", String.valueOf(preview.getUnchanged())),
                        Map.entry("token", String.valueOf(preview.getToken())),
                        Map.entry(
                                "missingBase",
                                preview.getMissingBase() == null
                                        ? "null"
                                        : preview.getMissingBase().getVersion() + "@"
                                                + preview.getMissingBase().getFingerprint()),
                        Map.entry(
                                "missingBaseContentHash",
                                preview.getMissingBase() == null
                                        ? "null"
                                        : String.valueOf(preview.getMissingBase().getContentHash()))));
    }

    /**
     * Reads the three sides of {@code config.entry} in merging {@code config.version} into the draft
     * {@code config.release} (alpha).
     */
    private static void getCatalogDraftMergeSides(String baseUrl, JsonObject config) {
        CatalogDraftMergeSides sides = clients(baseUrl, config)
                .api(CatalogsApi.class)
                // The generator puts the operation's own query parameters before the path's parameters.
                .getCatalogDraftMergeSides(
                        config.getString("version"),
                        config.getString("entry"),
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"));
        report(
                baseUrl,
                Map.of(
                        "entry", String.valueOf(sides.getEntry()),
                        "mergeBase", String.valueOf(sides.getMergeBase()),
                        "token", String.valueOf(sides.getToken()),
                        "base", mergeSide(sides.getBase()),
                        "draft", mergeSide(sides.getDraft()),
                        "release", mergeSide(sides.getRelease()),
                        "draftMembers",
                                sides.getDraft() == null
                                        ? "null"
                                        : sides.getDraft().keySet().stream().sorted().collect(Collectors.joining(","))));
    }

    /** One side of a merge entry as {@code type/key:name}, or {@code null} when the side lacks it. */
    private static String mergeSide(Map<String, Object> content) {
        return content == null ? "null" : content.get("type") + "/" + content.get("key") + ":" + content.get("name");
    }

    /** Lists the release registries (alpha), each as {@code name:kind}. */
    private static void listReleaseRegistries(String baseUrl, JsonObject config) {
        ReleaseRegistryListResponse registries =
                clients(baseUrl, config).api(CatalogsApi.class).listReleaseRegistries(config.getString("tenantKey"));
        report(baseUrl, Map.of("registries", joined(registries.getItems(), r -> r.getName() + ":" + r.getKind())));
    }

    /**
     * Lists the releases of a catalog in a release registry (alpha), each as
     * {@code version:fingerprint:releaseId:base}, the base as {@code version@fingerprint}, a missing
     * value as {@code null}.
     */
    private static void listRegistryReleases(String baseUrl, JsonObject config) {
        RegistryReleaseListResponse releases;
        try {
            releases = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .listRegistryReleases(
                            config.getString("tenantKey"),
                            config.getString("name"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"));
        } catch (ProblemDetailException e) {
            reportProblemOnly(baseUrl, e);
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "releaseRegistry", String.valueOf(releases.getReleaseRegistry()),
                        "registry", String.valueOf(releases.getRegistry()),
                        "namespace", String.valueOf(releases.getNamespace()),
                        "catalogKey", String.valueOf(releases.getCatalogKey()),
                        "releases",
                                joined(
                                        releases.getItems(),
                                        r -> r.getVersion() + ":" + r.getFingerprint() + ":" + r.getReleaseId() + ":"
                                                + (r.getBase() == null
                                                        ? "null"
                                                        : r.getBase().getVersion() + "@" + r.getBase().getFingerprint())),
                        "contentHashes", joined(releases.getItems(), RegistryReleaseDto::getContentHash),
                        "baseContentHashes",
                                joined(releases.getItems(), r -> r.getBase() == null ? null : r.getBase().getContentHash())));
    }

    /** Installs a release from a release registry (alpha). A refusal is reported by its problem. */
    private static void installRegistryRelease(String baseUrl, JsonObject config) {
        ImportCatalogResponse installed;
        try {
            installed = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .installRegistryRelease(
                            config.getString("tenantKey"),
                            config.getString("name"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("version"));
        } catch (ProblemDetailException e) {
            reportProblemOnly(baseUrl, e);
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "registry", String.valueOf(installed.getRegistry()),
                        "namespace", String.valueOf(installed.getNamespace()),
                        "catalogKey", String.valueOf(installed.getCatalogKey()),
                        "version", String.valueOf(installed.getVersion()),
                        "newlyInstalled", String.valueOf(installed.getNewlyInstalled()),
                        "total", String.valueOf(installed.getTotal())));
    }

    /** Publishes a released release to the release registry {@code config.to} (alpha). */
    private static void publishReleaseToRegistry(String baseUrl, JsonObject config) {
        ReleasePublicationDto published;
        try {
            published = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .publishReleaseToRegistry(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            new PublishReleaseToRegistryRequest().to(config.getString("to")));
        } catch (ProblemDetailException e) {
            reportProblemOnly(baseUrl, e);
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "status", String.valueOf(published.getStatus()),
                        "releaseRegistry", String.valueOf(published.getReleaseRegistry()),
                        "version", String.valueOf(published.getVersion()),
                        "digest", String.valueOf(published.getDigest())));
    }

    private static void reportProblemOnly(String baseUrl, ProblemDetailException e) {
        report(
                baseUrl,
                Map.of(
                        "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                        "problemStatus", e.getStatusCode()));
    }

    /**
     * Merges the release {@code config.version} into the draft {@code config.release} (alpha), with
     * {@code config.resolutions} when present. A refusal is reported by its problem, with the
     * conflicts it lists and the read-only reason it gives.
     */
    private static void mergeIntoCatalogDraft(String baseUrl, JsonObject config) {
        MergeIntoCatalogDraftRequest request = new MergeIntoCatalogDraftRequest().release(config.getString("version"));
        if (config.containsKey("resolutions") && !config.isNull("resolutions")) {
            Map<String, CatalogMergeSide> resolutions = new java.util.LinkedHashMap<>();
            config.getJsonObject("resolutions")
                    .forEach((key, side) -> resolutions.put(
                            key, CatalogMergeSide.fromValue(((jakarta.json.JsonString) side).getString())));
            request.resolutions(resolutions);
        }
        if (config.containsKey("mergedContent") && !config.isNull("mergedContent")) {
            Map<String, Map<String, Object>> mergedContent = new java.util.LinkedHashMap<>();
            config.getJsonObject("mergedContent").forEach((key, content) -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> plain = (Map<String, Object>) freeForm(content);
                mergedContent.put(key, plain);
            });
            request.mergedContent(mergedContent);
        }
        if (config.containsKey("expectedToken") && !config.isNull("expectedToken")) {
            request.expectedToken(config.getString("expectedToken"));
        }
        MergeIntoCatalogDraftResponse merged;
        try {
            merged = clients(baseUrl, config)
                    .api(CatalogsApi.class)
                    .mergeIntoCatalogDraft(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            request);
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemUnresolvedConflicts", String.join(",", e.getUnresolvedConflicts()),
                            "problemReadOnlyReason", String.valueOf(e.getReadOnlyReason()),
                            "problemMissingBase",
                                    e.getMissingBaseVersion() == null
                                            ? "null"
                                            : e.getMissingBaseVersion() + "@" + e.getMissingBaseFingerprint()));
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "release", String.valueOf(merged.getRelease()),
                        "taken", String.join(",", merged.getTaken() == null ? List.of() : merged.getTaken()),
                        "removed", String.join(",", merged.getRemoved() == null ? List.of() : merged.getRemoved()),
                        "kept", String.join(",", merged.getKept() == null ? List.of() : merged.getKept()),
                        "merged", String.join(",", merged.getMerged() == null ? List.of() : merged.getMerged())));
    }

    /** A timestamp as ISO 8601 in UTC with its seconds, or {@code null}; offsets and precision vary by parser. */
    private static String instant(OffsetDateTime value) {
        return value == null ? "null" : value.toInstant().toString();
    }

    /**
     * Deploys a release of a catalog, a released one by its version or a draft by its {@code releaseId},
     * passing {@code includeDependencies} and {@code replace} only when the scenario names them. A refusal is reported as the problem it carried, with every missing
     * dependency in order.
     */
    private static void deployCatalogRelease(String baseUrl, JsonObject config) {
        Boolean includeDependencies = config.containsKey("includeDependencies") && !config.isNull("includeDependencies")
                ? config.getBoolean("includeDependencies")
                : null;
        Boolean replace = config.containsKey("replace") && !config.isNull("replace")
                ? config.getBoolean("replace")
                : null;
        DeploymentDto deployment;
        try {
            deployment = clients(baseUrl, config)
                    .api(EnvironmentsApi.class)
                    .deployCatalogRelease(
                            config.getString("tenantKey"),
                            config.getString("environmentKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            includeDependencies,
                            replace);
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode(),
                            "problemMissingDependencies",
                                    joined(
                                            e.getMissingDependencies(),
                                            (MissingDependency dependency) -> dependency.getRegistry() + "/"
                                                    + dependency.getNamespace() + "/" + dependency.getCatalogKey()
                                                    + "@" + dependency.getVersion() + ":"
                                                    + dependency.getReason())));
            return;
        }
        report(
                baseUrl,
                Map.of(
                        "registry", String.valueOf(deployment.getRegistry()),
                        "namespace", String.valueOf(deployment.getNamespace()),
                        "catalogKey", String.valueOf(deployment.getCatalogKey()),
                        "releaseId", String.valueOf(deployment.getReleaseId()),
                        "status", String.valueOf(deployment.getStatus()),
                        "version", String.valueOf(deployment.getVersion()),
                        "releaseName", String.valueOf(deployment.getReleaseName()),
                        "lastUsedAt", instant(deployment.getLastUsedAt()),
                        "documentsRequested", String.valueOf(deployment.getDocumentsRequested())));
    }

    private static void undeployCatalogRelease(String baseUrl, JsonObject config) {
        clients(baseUrl, config)
                .api(EnvironmentsApi.class)
                .undeployCatalogRelease(
                        config.getString("tenantKey"),
                        config.getString("environmentKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"));
    }

    private static <T> String joined(List<T> items, java.util.function.Function<T, String> field) {
        return items.stream().map(item -> String.valueOf(field.apply(item))).collect(Collectors.joining(","));
    }

    /**
     * Replaces a variant's content with a one-node template model, sending {@code config.ifMatch}
     * as {@code If-Match} when present and no {@code If-Match} otherwise.
     */
    private static void updateVariantContent(String baseUrl, JsonObject config) {
        VariantContentDto content;
        try {
            content = clients(baseUrl, config)
                    .api(VariantsApi.class)
                    .updateVariantContent(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            config.getString("templateKey"),
                            config.getString("variantKey"),
                            new UpdateVariantContentRequest()
                                    .templateModel(new TemplateDocument()
                                            .modelVersion(TemplateDocument.ModelVersionEnum.NUMBER_1)
                                            .root("root")
                                            .nodes(Map.of("root", new Node().id("root").type("root").slots(List.of())))
                                            .slots(Map.of())
                                            .themeRef(new ThemeRef().type(ThemeRef.TypeEnum.INHERIT))),
                            optional(config, "ifMatch"));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode()));
            return;
        }
        report(baseUrl, Map.of("variantKey", String.valueOf(content.getVariantKey())));
    }

    // --- Content, ready marks and changes ---

    private static TemplateDocument oneNodeModel() {
        return new TemplateDocument()
                .modelVersion(TemplateDocument.ModelVersionEnum.NUMBER_1)
                .root("root")
                .nodes(Map.of("root", new Node().id("root").type("root").slots(List.of())))
                .slots(Map.of())
                .themeRef(new ThemeRef().type(ThemeRef.TypeEnum.INHERIT));
    }

    /** The {@code type} member of a free-form JSON Schema object, which JSON-B reads as a Map. */
    private static String schemaType(Object schema) {
        return schema instanceof Map<?, ?> map ? String.valueOf(map.get("type")) : "null";
    }

    /** A free-form JSON object from the scenario, as the plain Map a caller would hand the client. */
    private static Object freeForm(JsonValue value) {
        try (var jsonb = JsonbBuilder.create()) {
            return jsonb.fromJson(value.toString(), Map.class);
        } catch (Exception e) {
            throw new IllegalStateException("could not read " + value, e);
        }
    }

    /**
     * Reads a variant's content through {@code getVariantContentWithHttpInfo}, which is how a caller
     * reaches the response headers: the {@code ETag} is reported exactly as received, quotes included.
     */
    private static void getVariantContent(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(VariantsApi.class)
                .getVariantContentWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("templateKey"),
                        config.getString("variantKey"))) {
            VariantContentDto content = response.readEntity(VariantContentDto.class);
            report(
                    baseUrl,
                    Map.of(
                            "variantKey", String.valueOf(content.getVariantKey()),
                            "templateModelRoot", String.valueOf(content.getTemplateModel().getRoot()),
                            "status", String.valueOf(content.getStatus()),
                            "lastModified", instant(content.getLastModified()),
                            "readyAt", instant(content.getReadyAt()),
                            "etag", String.valueOf(response.getHeaderString("ETag"))));
        }
    }

    private static void markVariantReady(String baseUrl, JsonObject config) {
        VariantContentDto content = clients(baseUrl, config)
                .api(VariantsApi.class)
                .markVariantReady(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("templateKey"),
                        config.getString("variantKey"));
        report(
                baseUrl,
                Map.of(
                        "variantKey", String.valueOf(content.getVariantKey()),
                        "status", String.valueOf(content.getStatus()),
                        "lastModified", instant(content.getLastModified()),
                        "readyAt", instant(content.getReadyAt())));
    }

    private static void markTemplateReady(String baseUrl, JsonObject config) {
        TemplateDto template = clients(baseUrl, config)
                .api(TemplatesApi.class)
                .markTemplateReady(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("templateKey"));
        report(
                baseUrl,
                Map.of(
                        "key", String.valueOf(template.getKey()),
                        "name", String.valueOf(template.getName()),
                        "variantKeys", joined(template.getVariants(), variant -> variant.getKey()),
                        "variantStatuses", joined(template.getVariants(), variant -> String.valueOf(variant.getStatus()))));
    }

    /** Reads a stencil's content through {@code getStencilContentWithHttpInfo}, reporting the {@code ETag} as received. */
    private static void getStencilContent(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(StencilsApi.class)
                .getStencilContentWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("stencilKey"))) {
            StencilContentDto content = response.readEntity(StencilContentDto.class);
            report(
                    baseUrl,
                    Map.of(
                            "stencilKey", String.valueOf(content.getStencilKey()),
                            "contentRoot", String.valueOf(content.getContent().getRoot()),
                            "parameterSchemaType", schemaType(content.getParameterSchema()),
                            "status", String.valueOf(content.getStatus()),
                            "lastModified", instant(content.getLastModified()),
                            "readyAt", instant(content.getReadyAt()),
                            "etag", String.valueOf(response.getHeaderString("ETag"))));
        }
    }

    /**
     * Replaces a stencil's content with a one-node template model and {@code config.parameterSchema},
     * sending {@code config.ifMatch} as {@code If-Match}, and reports the new {@code ETag} the update
     * answered with.
     */
    private static void updateStencilContent(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(StencilsApi.class)
                .updateStencilContentWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("stencilKey"),
                        new UpdateStencilContentRequest()
                                .content(oneNodeModel())
                                .parameterSchema(freeForm(config.get("parameterSchema"))),
                        optional(config, "ifMatch"))) {
            StencilContentDto content = response.readEntity(StencilContentDto.class);
            report(
                    baseUrl,
                    Map.of(
                            "stencilKey", String.valueOf(content.getStencilKey()),
                            "status", String.valueOf(content.getStatus()),
                            "readyAt", instant(content.getReadyAt()),
                            "etag", String.valueOf(response.getHeaderString("ETag"))));
        }
    }

    private static void markStencilReady(String baseUrl, JsonObject config) {
        MarkStencilReadyResponse response = clients(baseUrl, config)
                .api(StencilsApi.class)
                .markStencilReady(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("stencilKey"));
        List<StencilUsageDto> notFitting = response.getNotFitting();
        report(
                baseUrl,
                Map.of(
                        "stencilKey", String.valueOf(response.getStencil().getStencilKey()),
                        "status", String.valueOf(response.getStencil().getStatus()),
                        "readyAt", instant(response.getStencil().getReadyAt()),
                        "parameterSchemaType", schemaType(response.getStencil().getParameterSchema()),
                        "notFitting", joined(notFitting, usage -> usage.getTemplateKey() + "/" + usage.getVariantKey() + ":" + usage.getFits()),
                        "notFittingProblems", notFitting.stream()
                                .map(usage -> String.join("|", usage.getProblems()))
                                .collect(Collectors.joining(";"))));
    }

    private static void listStencilUsage(String baseUrl, JsonObject config) {
        StencilUsageListResponse response = clients(baseUrl, config)
                .api(StencilsApi.class)
                .listStencilUsage(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("stencilKey"),
                        config.getInt("page"),
                        config.getInt("size"));
        List<StencilUsageDto> items = response.getItems();
        report(
                baseUrl,
                Map.of(
                        "templateKeys", joined(items, StencilUsageDto::getTemplateKey),
                        "templateNames", items.stream().map(StencilUsageDto::getTemplateName).collect(Collectors.joining("|")),
                        "variantKeys", joined(items, StencilUsageDto::getVariantKey),
                        "fits", joined(items, usage -> String.valueOf(usage.getFits())),
                        "problems", items.stream()
                                .map(usage -> String.join("|", usage.getProblems()))
                                .collect(Collectors.joining(";")),
                        "pageNumber", String.valueOf(response.getPage().getNumber()),
                        "total", String.valueOf(response.getPage().getTotal())));
    }

    /** Lists data types with {@code config.q}, {@code config.tag}, {@code config.page} and {@code config.size}, each sent only when set. */
    private static void listDataTypes(String baseUrl, JsonObject config) {
        DataTypeListResponse response = clients(baseUrl, config)
                .api(DataTypesApi.class)
                .listDataTypes(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        optional(config, "q"),
                        optional(config, "tag"),
                        optionalInt(config, "page"),
                        optionalInt(config, "size"));
        List<DataTypeSummaryDto> items = response.getItems();
        report(
                baseUrl,
                Map.of(
                        "keys", joined(items, DataTypeSummaryDto::getKey),
                        "names", items.stream().map(DataTypeSummaryDto::getName).collect(Collectors.joining("|")),
                        "descriptions", items.stream().map(item -> String.valueOf(item.getDescription())).collect(Collectors.joining("|")),
                        "statuses", joined(items, item -> String.valueOf(item.getStatus())),
                        "pageNumber", String.valueOf(response.getPage().getNumber()),
                        "total", String.valueOf(response.getPage().getTotal())));
    }

    /**
     * Creates a data type with {@code config.schema} and, when present, {@code config.dataExamples}:
     * free-form JSON, passed as a caller holding that JSON would, an example's data whatever value it is.
     */
    private static void createDataType(String baseUrl, JsonObject config) {
        CreateDataTypeRequest request = new CreateDataTypeRequest()
                .key(config.getString("key"))
                .name(config.getString("name"))
                .schema(freeForm(config.get("schema")))
                .description(optional(config, "description"))
                .dataExamples(dataTypeExamples(config));
        try (Response response = clients(baseUrl, config)
                .api(DataTypesApi.class)
                .createDataTypeWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        request)) {
            Map<String, Object> values = new java.util.LinkedHashMap<>(dataTypeFields(response.readEntity(DataTypeDto.class)));
            values.put("location", String.valueOf(response.getHeaderString("Location")));
            report(baseUrl, values);
        }
    }

    private static void getDataType(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(DataTypesApi.class)
                .getDataTypeWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("dataTypeKey"))) {
            Map<String, Object> values = new java.util.LinkedHashMap<>(dataTypeFields(response.readEntity(DataTypeDto.class)));
            values.put("etag", String.valueOf(response.getHeaderString("ETag")));
            report(baseUrl, values);
        }
    }

    /** Changes a data type with only {@code config.name}, {@code config.schema} and {@code config.dataExamples}, each when present. */
    private static void updateDataType(String baseUrl, JsonObject config) {
        UpdateDataTypeRequest request = new UpdateDataTypeRequest()
                .name(optional(config, "name"))
                .dataExamples(dataTypeExamples(config));
        if (config.containsKey("schema") && !config.isNull("schema")) {
            request.schema(freeForm(config.get("schema")));
        }
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(DataTypesApi.class)
                        .updateDataTypeWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                config.getString("dataTypeKey"),
                                request,
                                optional(config, "ifMatch")),
                response -> dataTypeFields(response.readEntity(DataTypeDto.class)));
    }

    private static void deleteDataType(String baseUrl, JsonObject config) {
        try {
            clients(baseUrl, config)
                    .api(DataTypesApi.class)
                    .deleteDataType(
                            config.getString("tenantKey"),
                            config.getString("registry"),
                            config.getString("namespace"),
                            config.getString("catalogKey"),
                            config.getString("release"),
                            config.getString("dataTypeKey"));
        } catch (ProblemDetailException e) {
            report(
                    baseUrl,
                    Map.of(
                            "problemTypeSlug", e.getTypeSlug() == null ? "<null>" : e.getTypeSlug(),
                            "problemStatus", e.getStatusCode()));
        }
    }

    private static void markDataTypeReady(String baseUrl, JsonObject config) {
        DataTypeDto dataType = clients(baseUrl, config)
                .api(DataTypesApi.class)
                .markDataTypeReady(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("dataTypeKey"));
        report(baseUrl, dataTypeFields(dataType));
    }

    private static void listDataTypeUsage(String baseUrl, JsonObject config) {
        DataTypeUsageListResponse response = clients(baseUrl, config)
                .api(DataTypesApi.class)
                .listDataTypeUsage(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("dataTypeKey"),
                        optionalInt(config, "page"),
                        optionalInt(config, "size"));
        List<DataTypeUsageDto> items = response.getItems();
        report(
                baseUrl,
                Map.of(
                        "resourceTypes", joined(items, DataTypeUsageDto::getResourceType),
                        "resourceKeys", joined(items, DataTypeUsageDto::getResourceKey),
                        "resourceNames", items.stream().map(DataTypeUsageDto::getResourceName).collect(Collectors.joining("|")),
                        "narrowed", joined(items, usage -> String.valueOf(usage.getNarrowed())),
                        "pageNumber", String.valueOf(response.getPage().getNumber()),
                        "total", String.valueOf(response.getPage().getTotal())));
    }

    /** Reads a template's bundled data contract, an {@code application/schema+json} document, as the free-form map it is. */
    private static void getTemplateDataContract(String baseUrl, JsonObject config) {
        Object document = clients(baseUrl, config)
                .api(TemplatesApi.class)
                .getTemplateDataContract(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        config.getString("templateKey"));
        Map<?, ?> schema = (Map<?, ?>) document;
        report(
                baseUrl,
                Map.of(
                        "members", schema.keySet().stream().map(String::valueOf).sorted().collect(Collectors.joining(",")),
                        "defs", schema.get("$defs") instanceof Map<?, ?> defs
                                ? defs.keySet().stream().map(String::valueOf).sorted().collect(Collectors.joining(","))
                                : "null",
                        "schemaDialect", String.valueOf(schema.get("$schema"))));
    }

    /** {@code config.dataExamples} of a data type, or null when the scenario names none; data is any JSON value. */
    private static List<DataTypeExampleDto> dataTypeExamples(JsonObject config) {
        if (!config.containsKey("dataExamples") || config.isNull("dataExamples")) return null;
        return config.getJsonArray("dataExamples").stream()
                .map(JsonValue::asJsonObject)
                .map(example -> new DataTypeExampleDto()
                        .key(example.getString("key"))
                        .name(example.getString("name"))
                        .data(anyJson(example.get("data"))))
                .toList();
    }

    /** A data type as the client read it; each example's data by its JSON kind, as the client typed it. */
    private static Map<String, Object> dataTypeFields(DataTypeDto dataType) {
        Map<?, ?> schema = (Map<?, ?>) dataType.getSchema();
        List<DataTypeExampleDto> examples = dataType.getDataExamples() == null ? List.of() : dataType.getDataExamples();
        return Map.of(
                "key", String.valueOf(dataType.getKey()),
                "name", String.valueOf(dataType.getName()),
                "status", String.valueOf(dataType.getStatus()),
                "schemaMembers", schema.keySet().stream().map(String::valueOf).sorted().collect(Collectors.joining(",")),
                "schemaType", String.valueOf(schema.get("type")),
                "dataExampleKeys", joined(examples, DataTypeExampleDto::getKey),
                "dataExampleKinds", joined(examples, example -> jsonKind(example.getData())));
    }

    private static String jsonKind(Object value) {
        if (value == null) return "null";
        if (value instanceof Map<?, ?>) return "object";
        if (value instanceof List<?>) return "array";
        if (value instanceof String) return "string";
        if (value instanceof Number) return "number";
        if (value instanceof Boolean) return "boolean";
        return value.getClass().getName();
    }

    /** Any JSON value from the scenario, as the plain Java value a caller would hand the client. */
    private static Object anyJson(JsonValue value) {
        if (value == null || value.getValueType() == JsonValue.ValueType.NULL) return null;
        try (var jsonb = JsonbBuilder.create()) {
            return jsonb.fromJson(value.toString(), Object.class);
        } catch (Exception e) {
            throw new IllegalStateException("could not read " + value, e);
        }
    }

    private static Integer optionalInt(JsonObject config, String key) {
        return config.containsKey(key) && !config.isNull(key) ? config.getInt(key) : null;
    }

    private static void getCatalogChanges(String baseUrl, JsonObject config) {
        reportChanges(
                baseUrl,
                clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .getCatalogChanges(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release")));
    }

    private static void markCatalogReady(String baseUrl, JsonObject config) {
        reportChanges(
                baseUrl,
                clients(baseUrl, config)
                        .api(CatalogsApi.class)
                        .markCatalogReady(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release")));
    }

    private static void reportChanges(String baseUrl, CatalogChangesDto changes) {
        report(
                baseUrl,
                Map.of(
                        "base", String.valueOf(changes.getBase()),
                        "releasable", String.valueOf(changes.getReleasable()),
                        "dependenciesChanged", String.valueOf(changes.getDependenciesChanged()),
                        "changes", joined(changes.getChanges(), change -> change.getType() + "/" + change.getKey() + ":" + change.getChange()),
                        "mergedForReview",
                                joined(
                                        changes.getChanges().stream()
                                                .filter(change -> Boolean.TRUE.equals(change.getMergedForReview()))
                                                .collect(Collectors.toList()),
                                        change -> change.getType() + "/" + change.getKey()),
                        "catalogChanges",
                                joined(
                                        changes.getCatalogChanges() == null ? List.of() : changes.getCatalogChanges(),
                                        change -> change.getType() + "/" + change.getKey() + ":" + change.getChange())));
    }

    private static void listEnvironmentDeployments(String baseUrl, JsonObject config) {
        List<DeploymentDto> items = clients(baseUrl, config)
                .api(EnvironmentsApi.class)
                .listEnvironmentDeployments(config.getString("tenantKey"), config.getString("environmentKey"))
                .getItems();
        report(
                baseUrl,
                Map.of(
                        "registries", joined(items, DeploymentDto::getRegistry),
                        "catalogKeys", joined(items, DeploymentDto::getCatalogKey),
                        "releaseIds", joined(items, DeploymentDto::getReleaseId),
                        "statuses", joined(items, deployment -> String.valueOf(deployment.getStatus())),
                        "versions", joined(items, DeploymentDto::getVersion),
                        "releaseNames", items.stream().map(deployment -> String.valueOf(deployment.getReleaseName())).collect(Collectors.joining("|")),
                        "deployedAt", joined(items, deployment -> instant(deployment.getDeployedAt())),
                        "lastUsedAt", joined(items, deployment -> instant(deployment.getLastUsedAt())),
                        "documentsRequested", joined(items, deployment -> String.valueOf(deployment.getDocumentsRequested()))));
    }

    private static void listDeploymentHistory(String baseUrl, JsonObject config) {
        DeploymentHistoryResponse response = clients(baseUrl, config)
                .api(EnvironmentsApi.class)
                .listDeploymentHistory(
                        config.getString("tenantKey"),
                        config.getString("environmentKey"),
                        config.getInt("page"),
                        config.getInt("size"));
        List<DeploymentEventDto> items = response.getItems();
        report(
                baseUrl,
                Map.of(
                        "catalogKeys", joined(items, DeploymentEventDto::getCatalogKey),
                        "actions", joined(items, event -> String.valueOf(event.getAction())),
                        "releaseIds", joined(items, DeploymentEventDto::getReleaseId),
                        "statuses", joined(items, event -> String.valueOf(event.getStatus())),
                        "versions", joined(items, DeploymentEventDto::getVersion),
                        "releaseNames", items.stream().map(event -> String.valueOf(event.getReleaseName())).collect(Collectors.joining("|")),
                        "changedAt", joined(items, event -> instant(event.getChangedAt())),
                        "changedBy", items.stream().map(event -> String.valueOf(event.getChangedBy())).collect(Collectors.joining("|")),
                        "total", String.valueOf(response.getPage().getTotal())));
    }

    /** Creates an environment; {@code production} is sent only when the scenario names it. */
    private static void createEnvironment(String baseUrl, JsonObject config) {
        try (Response response = clients(baseUrl, config)
                .api(EnvironmentsApi.class)
                .createEnvironmentWithHttpInfo(
                        config.getString("tenantKey"),
                        new CreateEnvironmentRequest()
                                .key(config.getString("key"))
                                .name(config.getString("name"))
                                .production(optionalBoolean(config, "production")))) {
            Map<String, Object> values = new java.util.LinkedHashMap<>(
                    environmentFields(response.readEntity(EnvironmentDto.class)));
            values.put("location", String.valueOf(response.getHeaderString("Location")));
            report(baseUrl, values);
        }
    }

    /**
     * A partial update: each member is sent only when the scenario names it. A refusal is reported
     * by its problem.
     */
    private static void updateEnvironment(String baseUrl, JsonObject config) {
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(EnvironmentsApi.class)
                        .updateEnvironmentWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("environmentKey"),
                                new UpdateEnvironmentRequest()
                                        .name(optional(config, "name"))
                                        .production(optionalBoolean(config, "production")),
                                optional(config, "ifMatch")),
                response -> environmentFields(response.readEntity(EnvironmentDto.class)));
    }

    private static Map<String, Object> environmentFields(EnvironmentDto environment) {
        return Map.of(
                "key", String.valueOf(environment.getKey()),
                "name", String.valueOf(environment.getName()),
                "production", String.valueOf(environment.getProduction()));
    }

    /** Renames a tenant, sending {@code config.ifMatch} as {@code If-Match} when present. */
    private static void updateTenant(String baseUrl, JsonObject config) {
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(TenantsApi.class)
                        .updateTenantWithHttpInfo(
                                config.getString("tenantKey"),
                                new UpdateTenantRequest().name(config.getString("name")),
                                optional(config, "ifMatch")),
                response -> {
                    TenantDto tenant = response.readEntity(TenantDto.class);
                    return Map.of(
                            "key", String.valueOf(tenant.getKey()),
                            "name", String.valueOf(tenant.getName()));
                });
    }

    /**
     * Replaces a template's data contract with {@code config.dataModel} and {@code config.dataExamples},
     * each only when present, sending {@code config.ifMatch} as {@code If-Match} when present. The
     * data model is free-form JSON, passed as a caller holding that JSON would.
     */
    private static void updateTemplate(String baseUrl, JsonObject config) {
        UpdateTemplateRequest request = new UpdateTemplateRequest();
        if (config.containsKey("dataModel") && !config.isNull("dataModel")) {
            request.dataModel(freeForm(config.get("dataModel")));
        }
        request.dataExamples(dataExamples(config));
        request.checkFormats(optionalBoolean(config, "checkFormats"));
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(TemplatesApi.class)
                        .updateTemplateWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                config.getString("templateKey"),
                                request,
                                optional(config, "ifMatch")),
                response -> templateFields(response.readEntity(TemplateDto.class)));
    }

    /**
     * Creates a template, with {@code config.dataModel} and {@code config.dataExamples} only when
     * present. The data model is free-form JSON, passed as a caller holding that JSON would.
     */
    private static void createTemplate(String baseUrl, JsonObject config) {
        CreateTemplateRequest request = new CreateTemplateRequest()
                .key(config.getString("key"))
                .name(config.getString("name"))
                .description(optional(config, "description"))
                .dataExamples(dataExamples(config))
                .checkFormats(optionalBoolean(config, "checkFormats"));
        if (config.containsKey("dataModel") && !config.isNull("dataModel")) {
            request.dataModel(freeForm(config.get("dataModel")));
        }
        try (Response response = clients(baseUrl, config)
                .api(TemplatesApi.class)
                .createTemplateWithHttpInfo(
                        config.getString("tenantKey"),
                        config.getString("registry"),
                        config.getString("namespace"),
                        config.getString("catalogKey"),
                        config.getString("release"),
                        request)) {
            Map<String, Object> values = new java.util.LinkedHashMap<>(
                    templateFields(response.readEntity(TemplateDto.class)));
            values.put("location", String.valueOf(response.getHeaderString("Location")));
            report(baseUrl, values);
        }
    }

    /** {@code config.dataExamples}, or null when the scenario names none. */
    private static List<DataExampleDto> dataExamples(JsonObject config) {
        if (!config.containsKey("dataExamples") || config.isNull("dataExamples")) return null;
        return config.getJsonArray("dataExamples").stream()
                .map(JsonValue::asJsonObject)
                .map(example -> new DataExampleDto()
                        .key(example.getString("key"))
                        .name(example.getString("name"))
                        .data(freeForm(example.get("data"))))
                .toList();
    }

    /** A template's data contract as the client read it; {@code dataModelMembers} tells {@code {}} from null. */
    private static Map<String, Object> templateFields(TemplateDto template) {
        Map<?, ?> dataModel = template.getDataModel() instanceof Map<?, ?> map ? map : null;
        Object required = dataModel == null ? null : dataModel.get("required");
        List<DataExampleDto> examples = template.getDataExamples() == null ? List.of() : template.getDataExamples();
        Map<String, Object> fields = new java.util.LinkedHashMap<>();
        fields.put("checkFormats", String.valueOf(template.getCheckFormats()));
        fields.putAll(Map.of(
                "key", String.valueOf(template.getKey()),
                "dataModelMembers", dataModel == null
                        ? "null"
                        : dataModel.keySet().stream().map(String::valueOf).sorted().collect(Collectors.joining(",")),
                "dataModelType", dataModel == null ? "null" : String.valueOf(dataModel.get("type")),
                "dataModelRequired", required instanceof List<?> list
                        ? list.stream().map(String::valueOf).collect(Collectors.joining(","))
                        : "null",
                "dataExampleKeys", examples.stream().map(DataExampleDto::getKey).collect(Collectors.joining(","))));
        return fields;
    }

    /** Hides or shows a code-list entry, conditional on the code list's {@code ETag} when given. */
    private static void updateCodeListEntryHidden(String baseUrl, JsonObject config) {
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(CodeListsApi.class)
                        .updateCodeListEntryHiddenWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                config.getString("codeListKey"),
                                config.getString("code"),
                                new UpdateCodeListEntryHiddenRequest().hidden(config.getBoolean("hidden")),
                                optional(config, "ifMatch")),
                response -> {
                    CodeListEntryDto entry = response.readEntity(CodeListEntryDto.class);
                    return Map.of(
                            "code", String.valueOf(entry.getCode()),
                            "hidden", String.valueOf(entry.getHidden()));
                });
    }

    /** Changes an attribute's constraint with only the members the scenario names. */
    private static void updateAttribute(String baseUrl, JsonObject config) {
        List<String> allowedValues = config.containsKey("allowedValues") && !config.isNull("allowedValues")
                ? config.getJsonArray("allowedValues").getValuesAs(jakarta.json.JsonString::getString)
                : null;
        // A binding names its catalog by alias, or by nothing for the attribute's own.
        CodeListBindingRef codeListBinding =
                config.containsKey("codeListBinding") && !config.isNull("codeListBinding")
                        ? new CodeListBindingRef()
                                .key(config.getJsonObject("codeListBinding").getString("key"))
                                .catalogKey(optional(config.getJsonObject("codeListBinding"), "catalogKey"))
                        : null;
        conditionalUpdate(
                baseUrl,
                () -> clients(baseUrl, config)
                        .api(AttributesApi.class)
                        .updateAttributeWithHttpInfo(
                                config.getString("tenantKey"),
                                config.getString("registry"),
                                config.getString("namespace"),
                                config.getString("catalogKey"),
                                config.getString("release"),
                                config.getString("attributeKey"),
                                new UpdateAttributeRequest()
                                        .allowedValues(allowedValues)
                                        .codeListBinding(codeListBinding)
                                        .clearCodeListBinding(optionalBoolean(config, "clearCodeListBinding")),
                                optional(config, "ifMatch")),
                response -> {
                    AttributeDto attribute = response.readEntity(AttributeDto.class);
                    CodeListBindingRef binding = attribute.getCodeListBinding();
                    return Map.of(
                            "key", String.valueOf(attribute.getKey()),
                            "allowedValues", String.join(",", attribute.getAllowedValues() == null ? List.of() : attribute.getAllowedValues()),
                            "codeListBinding", binding == null
                                    ? "null"
                                    : binding.getCatalogKey() + "/" + binding.getKey());
                });
    }

    private static Boolean optionalBoolean(JsonObject config, String key) {
        return config.containsKey(key) && !config.isNull(key) ? config.getBoolean(key) : null;
    }

    /** A string the scenario may leave out; absent stays null, so the request leaves it off the wire. */
    private static String optional(JsonObject config, String key) {
        return config.containsKey(key) && !config.isNull(key) ? config.getString(key) : null;
    }

    private static void reportBytes(String baseUrl, byte[] bytes) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            hex.append(String.format("%02x", b));
        }
        report(baseUrl, Map.of("byteLength", bytes.length, "sha256", hex.toString()));
    }

    // --- Client assembly ---

    private static EpistolaRestClients clients(String baseUrl, JsonObject config) {
        ClientIdentity.Builder identity = ClientIdentity.builder().nodeId(config.getString("nodeId"));
        for (JsonValue product : config.getJsonArray("products") == null ? List.<JsonValue>of() : config.getJsonArray("products")) {
            JsonObject entry = product.asJsonObject();
            identity.product(entry.getString("name"), entry.getString("version"));
        }

        // The API base path is part of the contract's servers entry, so the driver appends it
        // rather than the harness serving the API at the root.
        EpistolaRestClients.Builder builder =
                EpistolaRestClients.builder().baseUri(baseUrl + "/api").identity(identity.build());

        switch (config.getString("auth", "none")) {
            case "api-key" -> builder.apiKey(config.getString("apiKey"));
            case "jwt" -> builder.jwtSigner(JwtSigner.builder()
                    .consumerId(config.getString("consumerId"))
                    .privateKey(JwtSigner.parsePrivateKeyPem(config.getString("privateKeyPem")))
                    .tokenLifetime(Duration.ofSeconds(config.getInt("tokenLifetimeSeconds")))
                    .build());
            default -> {
                // no authentication configured for this scenario
            }
        }

        return builder.build();
    }

    // --- Control plane ---

    private static JsonObject get(String url) {
        try {
            HttpResponse<String> response = CONTROL.send(
                    HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
            try (var reader = Json.createReader(new StringReader(response.body()))) {
                return reader.readObject();
            }
        } catch (Exception e) {
            throw new IllegalStateException("could not read the conformance instruction from " + url, e);
        }
    }

    private static void post(String url, String body) {
        try {
            CONTROL.send(
                    HttpRequest.newBuilder(URI.create(url))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            throw new IllegalStateException("could not post to " + url, e);
        }
    }

    private static void report(String baseUrl, Map<String, Object> values) {
        var builder = Json.createObjectBuilder();
        values.forEach((key, value) -> {
            if (value instanceof Integer number) {
                builder.add(key, number);
            } else {
                builder.add(key, String.valueOf(value));
            }
        });
        post(baseUrl + "/__conformance/report", builder.build().toString());
    }

    private static void done(String baseUrl, String error) {
        var builder = Json.createObjectBuilder();
        if (error != null) {
            builder.add("error", error);
        }
        post(baseUrl + "/__conformance/done", builder.build().toString());
    }

    private Driver() {}
}
