// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client.java.validation.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.epistola.client.java.EpistolaClient;
import app.epistola.client.java.StubServer;
import app.epistola.client.java.StubServer.StubResponse;
import app.epistola.client.java.api.GenerationApi;
import app.epistola.client.java.api.TemplatesApi;
import app.epistola.client.java.error.KnownProblemSlugs;
import app.epistola.client.java.error.ProblemDetailException;
import app.epistola.client.java.model.BatchGenerationItem;
import app.epistola.client.java.model.GenerateBatchRequest;
import app.epistola.client.java.model.GenerateDocumentRequest;
import app.epistola.client.java.model.InteractiveGenerationRequest;
import app.epistola.client.java.validation.schema.TemplateDataValidationException.ValidationError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Checking data against a template, over the wire: what is asked, what is not asked, and that both
 * routes end in one exception. The classes are {@code client-jakarta}'s, compiled into this client.
 */
class ValidatingGenerationApiTest {

    private static final String JSON = "application/vnd.epistola.v2+json";

    private static final StubResponse ACCEPTED = StubResponse.of(
            202, JSON, "{\"requestId\":\"11111111-1111-1111-1111-111111111111\",\"status\":\"pending\"}");

    /** What the server answers for data that misses a required field and has a malformed one. */
    private static final String FINDINGS = "\"missingFields\":[{\"path\":\"/invoiceNumber\",\"required\":true},"
            + "{\"path\":\"/customer/phone\",\"required\":false}],"
            + "\"invalidFields\":[{\"path\":\"/customer/email\",\"keyword\":\"format\",\"message\":\"must be an email\"}]";

    private final GenerateDocumentRequest request =
            new GenerateDocumentRequest().namespace("acme-corp").catalogKey("default").templateKey("invoice").data(Map.of());

    private static EpistolaClient client(StubServer stub) {
        return EpistolaClient.builder().baseUri(stub.baseUri()).build();
    }

    /** A validator that answers in-process, so it takes the pre-flight. */
    private static TemplateDataValidator missing(String path) {
        return (tenantKey, registry, namespace, catalogKey, templateKey, data) ->
                List.of(new ValidationError(path, "is required but was not supplied", "required"));
    }

    private static List<String> paths(TemplateDataValidationException e) {
        return e.getErrors().stream().map(ValidationError::getPath).toList();
    }

    @Test
    void the_server_validates_what_it_is_given_without_being_asked_first() {
        try (StubServer stub = StubServer.start(served -> ACCEPTED)) {
            EpistolaClient epistola = client(stub);
            new ValidatingGenerationApi(epistola.api(GenerationApi::new), epistola.api(TemplatesApi::new))
                    .generateDocument("acme-corp", request);

            assertEquals("/api/tenants/acme-corp/documents/generate", stub.onlyRequest().path());
        }
    }

    @Test
    void a_refused_submission_names_the_fields() {
        try (StubServer stub = StubServer.start(served -> StubResponse.of(
                400,
                "application/problem+json",
                "{\"type\":\"https://epistola.app/errors/template-data-invalid\",\"title\":\"Template data invalid\","
                        + "\"status\":400," + FINDINGS + "}"))) {
            EpistolaClient epistola = client(stub);
            TemplateDataValidationException e = assertThrows(
                    TemplateDataValidationException.class,
                    () -> new ValidatingGenerationApi(epistola.api(GenerationApi::new), epistola.api(TemplatesApi::new))
                            .generateDocument("acme-corp", request));

            // The optional missing field is not a finding; the required one is.
            assertEquals(List.of("/customer/email", "/invoiceNumber"), paths(e));
        }
    }

    @Test
    void any_other_problem_is_passed_on() {
        try (StubServer stub = StubServer.start(served -> StubResponse.of(
                404,
                "application/problem+json",
                "{\"type\":\"https://epistola.app/errors/not-found\",\"title\":\"Not Found\",\"status\":404}"))) {
            EpistolaClient epistola = client(stub);
            RuntimeException e = assertThrows(
                    RuntimeException.class,
                    () -> new ValidatingGenerationApi(epistola.api(GenerationApi::new), epistola.api(TemplatesApi::new))
                            .generateDocument("acme-corp", request));

            assertEquals(
                    KnownProblemSlugs.NOT_FOUND, assertInstanceOf(ProblemDetailException.class, e).getTypeSlug());
        }
    }

    @Test
    void a_local_validator_stops_the_request_and_reports_a_whole_batch_at_once() {
        try (StubServer stub = StubServer.start(served -> ACCEPTED)) {
            ValidatingGenerationApi api =
                    new ValidatingGenerationApi(client(stub).api(GenerationApi::new), missing("/name"));

            assertEquals(
                    List.of("/name"),
                    paths(assertThrows(
                            TemplateDataValidationException.class, () -> api.generateDocument("acme-corp", request))));

            BatchGenerationItem item =
                    new BatchGenerationItem().namespace("acme-corp").catalogKey("default").templateKey("invoice").data(Map.of());
            assertEquals(
                    List.of("items[0]/name", "items[1]/name"),
                    paths(assertThrows(
                            TemplateDataValidationException.class,
                            () -> api.generateDocumentBatch(
                                    "acme-corp", new GenerateBatchRequest().items(List.of(item, item))))));
            assertTrue(stub.requests().isEmpty());
        }
    }

    @Test
    void an_interactive_request_is_sent_though_its_data_is_incomplete() {
        try (StubServer stub = StubServer.start(served -> ACCEPTED)) {
            new ValidatingGenerationApi(client(stub).api(GenerationApi::new), missing("/name"))
                    .generateDocument("acme-corp", request.interactive(new InteractiveGenerationRequest()));
            assertEquals(1, stub.requests().size());
        }
    }

    @Test
    void data_can_be_checked_without_generating_anything() {
        try (StubServer stub = StubServer.start(
                served -> StubResponse.of(200, JSON, "{\"valid\":false,\"errors\":[]," + FINDINGS + "}"))) {
            TemplateDataValidationException e = assertThrows(
                    TemplateDataValidationException.class,
                    () -> new TemplateSchemaValidator(client(stub).api(TemplatesApi::new))
                            .validate("acme-corp", "~", "acme-corp", "default", "invoice", Map.of("name", "Jane")));

            assertEquals(List.of("/customer/email", "/invoiceNumber"), paths(e));
            assertEquals("{\"data\":{\"name\":\"Jane\"}}", stub.onlyRequest().body());
        }
    }
}
