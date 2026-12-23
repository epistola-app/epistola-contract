// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.client

import app.epistola.client.infrastructure.Serializer
import app.epistola.client.model.CatalogDraftMergeSides
import app.epistola.client.model.ProblemDetail
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.blackbird.BlackbirdModule
import tools.jackson.module.kotlin.KotlinModule
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What this client's two mappers — [EpistolaJson.objectMapper] for requests and responses, and the
 * generated [Serializer] for problem bodies — read and write, on Jackson 3.
 *
 * The Spring 6 client's generated serializer called `findAndRegisterModules()`, so it took whatever
 * Jackson modules the host had. A host running Operaton 2 has Scala's, through the FEEL engine, and a
 * problem's extension members then read as Scala collections that Java and Kotlin callers cannot use.
 * Blackbird stands in for that module here: it is discovered from the classpath the same way.
 */
class Jackson3MapperTest {

    private fun ObjectMapper.moduleNames() = registeredModules().map { it.moduleName }

    @Test
    fun `a module on the classpath is discoverable, so leaving it out is a real choice`() {
        val discovering = JsonMapper.builder().findAndAddModules().build()

        assertTrue(discovering.registeredModules().any { it is BlackbirdModule }, discovering.moduleNames().toString())
    }

    @Test
    fun `the client's mapper registers the Kotlin module and nothing it finds`() {
        assertEquals(listOf(KotlinModule::class.java.name), EpistolaJson.objectMapper.moduleNames())
    }

    @Test
    fun `the generated serializer registers the Kotlin module and nothing it finds`() {
        assertEquals(listOf(KotlinModule::class.java.name), Serializer.jacksonObjectMapper.moduleNames())
    }

    @Test
    fun `a problem's extension members read as Java collections`() {
        val problem = Serializer.jacksonObjectMapper.readValue(
            """{"type":"https://epistola.app/errors/not-found","title":"Not Found","status":404,"missing":[{"key":"letters","kind":"catalog"}]}""",
            ProblemDetail::class.java,
        )

        val missing = assertIs<List<*>>(problem.extensions["missing"])
        assertIs<Map<*, *>>(missing.single())
    }

    /**
     * jackson-module-kotlin 3 enables StrictNullChecks by default, and 2.x did not: a free-form object
     * is generated as `Map<String, Any>`, and a `null` member of it then failed the whole response.
     * The contract allows one; this is the merge side the conformance suite caught it on.
     */
    @Test
    fun `a null member of a free-form object reads as null, with both mappers`() {
        val json = """{"entry":"template/invoice","mergeBase":"1.4.0","token":"m1","draft":{"name":"Invoice","description":null}}"""

        for (mapper in listOf(EpistolaJson.objectMapper, Serializer.jacksonObjectMapper)) {
            val sides = mapper.readValue(json, CatalogDraftMergeSides::class.java)

            val draft = assertNotNull(sides.draft)
            assertTrue(draft.containsKey("description") && draft["description"] == null, draft.toString())
        }
    }

    @Test
    fun `a missing required property still fails`() {
        assertFailsWith<JacksonException> {
            EpistolaJson.objectMapper.readValue("""{"entry":"template/invoice","mergeBase":null}""", CatalogDraftMergeSides::class.java)
        }
    }

    @Test
    fun `a date-time goes out as ISO-8601 text, the contract's date-time`() {
        val json = EpistolaJson.objectMapper.writeValueAsString(mapOf("at" to OffsetDateTime.parse("2026-12-17T10:15:30+01:00")))

        assertEquals("""{"at":"2026-12-17T10:15:30+01:00"}""", json)
    }
}
