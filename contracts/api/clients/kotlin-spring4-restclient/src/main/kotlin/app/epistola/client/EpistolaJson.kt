// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.http.MediaType
import org.springframework.http.converter.FormHttpMessageConverter
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.web.client.RestClient
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.kotlinModule

/**
 * The Jackson configuration this client's payloads require, and the message converter that applies
 * it.
 *
 * A default mapper writes `null` for every property a request object left unset. That is
 * harmless for a field the contract types `[string, "null"]`, and a contract violation for one it
 * types `array` or a required name — `GenerateDocumentRequest.attributes` is the former, and a
 * `null` `registry` reads as a blank name. Nothing in the client causes it; it is whatever mapper
 * Spring configures by default, which on Spring 7 is Jackson 3's.
 *
 * It also reads what a newer 2.x server may send: a minor version may add response members, so a
 * member this client does not know is ignored rather than failing the response. An enum value it
 * does not know reads as the enum's `unknown_default_open_api` constant, which the generated enums
 * carry for that purpose: a named enum's `decode` returns it, and an enum declared inline on a
 * model needs `READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE`, which this mapper enables.
 *
 * A `null` inside a free-form object reads as `null`, as it does in the Spring 6 client: Jackson 3's
 * Kotlin module would otherwise refuse the response it is in.
 *
 * The mapper registers the Kotlin module only, never every module on the classpath: a host's own
 * modules (Scala's, say) would otherwise change what a free-form value such as a problem's extension
 * members reads as.
 *
 * Use [epistolaMessageConverters] when building the `RestClient`:
 *
 * ```
 * val restClient = RestClient.builder()
 *     .baseUrl("https://epistola.example.com/api")
 *     .epistolaMessageConverters()
 *     .requestInterceptor(identity.interceptor())
 *     .build()
 * ```
 */
object EpistolaJson {

    /**
     * The shared, thread-safe mapper: Kotlin support, and — the part that matters on the wire —
     * properties left unset are omitted rather than written as `null` (a `null` inside free-form JSON
     * such as `data` is kept), and response members and enum values this client does not know are
     * read without failing. Jackson 3 writes `java.time` values as ISO-8601 text, the contract's
     * `date-time`, without a module.
     */
    val objectMapper: JsonMapper by lazy {
        JsonMapper.builder()
            // Not jackson-module-kotlin 3's default StrictNullChecks, which 2.x did not have: it
            // fails a response whose free-form object (a `Map<String, Any>`) holds a `null` member,
            // which the contract allows. A missing required property still fails.
            .addModule(kotlinModule { disable(KotlinFeature.StrictNullChecks) })
            // Unset properties are omitted, but a null inside free-form JSON (a map's value, such as
            // a member of `data`) is the caller's value and goes out as is. NON_NULL for the
            // contents as well would drop those too, so a `data` read from a generation item would
            // lose its null members when it was sent back.
            .changeDefaultPropertyInclusion { JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS) }
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(EnumFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE)
            .build()
    }

    /**
     * A converter bound to [objectMapper] and to the contract's media types, including
     * `application/problem+json` so that error bodies are read by the same mapper, and
     * `application/schema+json`, the bundled data contract `getTemplateDataContract` answers with.
     */
    fun epistolaMessageConverter(): JacksonJsonHttpMessageConverter = JacksonJsonHttpMessageConverter(objectMapper).apply {
        supportedMediaTypes = listOf(
            MediaType.parseMediaType(ContractMediaTypes.VENDOR_JSON),
            MediaType.APPLICATION_JSON,
            MediaType.APPLICATION_PROBLEM_JSON,
            MediaType.parseMediaType("application/schema+json"),
        )
    }
}

/**
 * Makes [EpistolaJson.epistolaMessageConverter] the only converter that reads and writes JSON:
 * Spring's defaults, with it as the JSON converter, and every other JSON converter removed, also as a
 * part converter of a multipart request. A JSON converter Spring would pick writes unset properties
 * as `null`, which the contract does not allow for every field.
 *
 * Removing is what makes it hold on any builder. Spring 7 puts converters it is given as a list, by
 * `messageConverters(…)`, `RestClient.builder(restTemplate)` or a Spring Boot application's
 * converter beans, ahead of the JSON converter, so the first of them that writes JSON would win.
 * Those that do not write JSON stay where they are. This runs when the client is built, so it also
 * covers converters configured after this call. Needs Spring Framework 7.0.3 or later.
 */
fun RestClient.Builder.epistolaMessageConverters(): RestClient.Builder {
    val epistola = EpistolaJson.epistolaMessageConverter()
    return configureMessageConverters { converters ->
        converters.registerDefaults().withJsonConverter(epistola).configureMessageConvertersList { list ->
            list.removeIf { it !== epistola && it.writesJson() }
            list.filterIsInstance<FormHttpMessageConverter>().forEach { form ->
                form.setPartConverters(form.partConverters.filterNot { it !== epistola && it.writesJson() })
            }
        }
    }
}

/**
 * Whether this converter would write a JSON object. Asked of the converter rather than of its type,
 * so it covers Jackson 2 without naming it, and Gson and JSON-B as well.
 */
private fun HttpMessageConverter<*>.writesJson(): Boolean = canWrite(LinkedHashMap::class.java, MediaType.APPLICATION_JSON)
