// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client

import app.epistola.client.api.ConsumersApi
import app.epistola.client.model.UpdateConsumerRequest
import com.sun.net.httpserver.HttpServer
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.http.converter.FormHttpMessageConverter
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.converter.StringHttpMessageConverter
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestTemplate
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * `epistolaMessageConverters()` on a builder that already has converters. Spring 7 puts converters
 * given as a list ahead of the JSON converter, so a plain Jackson one among them would write the
 * request, with every unset property as `null`. `EpistolaClient.builder` starts from an empty
 * builder; these are the builders a host brings.
 *
 * `messageConverters(…)` is deprecated in Spring 7, and still what a host may call.
 */
@Suppress("DEPRECATION")
class EpistolaMessageConvertersTest {

    @Test
    fun `a builder given a Jackson converter in a list still writes unset properties not at all`() {
        assertRequestBody(RestClient.builder().messageConverters(listOf(JacksonJsonHttpMessageConverter())).epistolaMessageConverters())
    }

    @Test
    fun `a builder made from a RestTemplate still writes unset properties not at all`() {
        // RestTemplate's default request factory is HttpURLConnection's, which refuses PATCH.
        val restTemplate = RestTemplate(JdkClientHttpRequestFactory())
        assertRequestBody(RestClient.builder(restTemplate).epistolaMessageConverters())
    }

    @Test
    fun `a Jackson converter added as a custom converter, as Spring Boot adds converter beans, does not write it`() {
        assertRequestBody(
            RestClient.builder()
                .configureMessageConverters { it.addCustomConverter(JacksonJsonHttpMessageConverter()) }
                .epistolaMessageConverters(),
        )
    }

    @Test
    fun `a Jackson converter configured after it does not write it either`() {
        assertRequestBody(RestClient.builder().epistolaMessageConverters().messageConverters(listOf(JacksonJsonHttpMessageConverter())))
    }

    @Test
    fun `the client's converter is the only JSON converter, also for multipart parts, and the others stay`() {
        val string = StringHttpMessageConverter()
        val converters = converters(
            RestClient.builder().messageConverters(listOf(string, JacksonJsonHttpMessageConverter())).epistolaMessageConverters().build(),
        )

        val json = converters.filter { it.canWrite(LinkedHashMap::class.java, MediaType.APPLICATION_JSON) }
        assertEquals(1, json.size, converters.toString())
        assertTrue(json.single().canWrite(LinkedHashMap::class.java, MediaType.parseMediaType(ContractMediaTypes.VENDOR_JSON)))
        assertSame(string, converters.first(), "a converter that does not write JSON stays, in its place")

        val parts = converters.filterIsInstance<FormHttpMessageConverter>().flatMap { it.partConverters }
        assertTrue(parts.isNotEmpty())
        assertEquals(listOf(json.single()), parts.filter { it.canWrite(LinkedHashMap::class.java, MediaType.APPLICATION_JSON) })
    }

    private fun assertRequestBody(builder: RestClient.Builder) {
        var body: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                body = String(exchange.requestBody.readAllBytes())
                val bytes = CONSUMER.toByteArray()
                exchange.responseHeaders.add("Content-Type", ContractMediaTypes.VENDOR_JSON)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try {
            val restClient = builder.baseUrl("http://127.0.0.1:${server.address.port}").build()

            val consumer = ConsumersApi(restClient).updateConsumer("acme-corp", "billing-service", UpdateConsumerRequest(name = "Billing"))

            assertEquals("""{"name":"Billing"}""", body)
            assertEquals("acme", consumer.id, "the response is read as well")
        } finally {
            server.stop(0)
        }
    }

    /** The converters a built client uses; Spring does not expose them. */
    @Suppress("UNCHECKED_CAST")
    private fun converters(restClient: RestClient): List<HttpMessageConverter<*>> = restClient.javaClass.getDeclaredField("messageConverters")
        .apply { isAccessible = true }
        .get(restClient) as List<HttpMessageConverter<*>>

    private companion object {
        const val CONSUMER =
            """{"id":"acme","tenantKey":"t","name":"n","authMethod":"api-key","status":"active","createdAt":"2026-01-01T00:00:00Z",""" +
                """"lastModified":"2026-01-01T00:00:00Z","requestedPermissions":{},"grantedPermissions":{},"nodes":[]}"""
    }
}
