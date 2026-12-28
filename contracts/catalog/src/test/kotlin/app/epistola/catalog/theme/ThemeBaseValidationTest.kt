// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.theme

import app.epistola.catalog.protocol.CatalogDependency
import app.epistola.catalog.protocol.CatalogThemeRef
import app.epistola.catalog.protocol.ResourceDetail
import app.epistola.catalog.protocol.ThemeResource
import app.epistola.catalog.validation.CatalogDependencyResolver
import app.epistola.catalog.validation.CatalogValidationCodes
import app.epistola.catalog.validation.ResourceResolution
import app.epistola.catalog.validation.ResourceValidationContext
import app.epistola.catalog.validation.ResourceValidator
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The themes a theme inherits from (wire v9, contract ADR 0015), as the resource validator judges it. */
class ThemeBaseValidationTest {
    private val brand = CatalogDependency(registry = "acme.com", namespace = "acme", catalogKey = "house", alias = "brand")

    private fun theme(
        key: String,
        base: String? = null,
        alias: String? = null,
    ) = ThemeResource(key, key, inheritsFrom = base?.let { listOf(CatalogThemeRef(it, alias)) })

    private fun findings(
        theme: ThemeResource,
        vararg others: ThemeResource,
        resolver: CatalogDependencyResolver = CatalogDependencyResolver.UNKNOWN,
        scope: ThemeScope? = null,
    ) = ResourceValidator.validate(
        ResourceDetail(9, theme),
        ResourceValidationContext(
            catalogKey = "letters",
            resources = (others.toList() + theme).associateBy { "theme/${it.key}" },
            paths = emptySet(),
            dependencyResolver = resolver,
            catalogDependencies = listOf(brand),
            themeScope = scope,
        ),
        "t",
    ).findings.map { it.code to it.path }

    @Test
    fun `a base in the catalog, or in a declared dependency, is valid`() {
        assertEquals(emptyList(), findings(theme("parks", "house-style"), theme("house-style")))
        assertEquals(emptyList(), findings(theme("parks", "house-style", "brand")))
    }

    @Test
    fun `a base that is not there is reported once, where it is named`() {
        val missing = listOf(CatalogValidationCodes.RESOURCE_REFERENCE_MISSING to "t.resource.inheritsFrom[0].key")
        assertEquals(missing, findings(theme("parks", "gone")))
        assertEquals(missing, findings(theme("parks", "gone", "brand"), resolver = CatalogDependencyResolver { ResourceResolution.MISSING }))
    }

    @Test
    fun `each base is judged at its own place in the list`() {
        val parks = ThemeResource("parks", "parks", inheritsFrom = listOf(CatalogThemeRef("house-style"), CatalogThemeRef("gone"), CatalogThemeRef("forms", "other")))
        assertEquals(
            listOf(
                CatalogValidationCodes.RESOURCE_REFERENCE_MISSING to "t.resource.inheritsFrom[1].key",
                CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED to "t.resource.inheritsFrom[2].catalogKey",
            ),
            findings(parks, theme("house-style")),
        )
    }

    @Test
    fun `an alias that is not declared is reported, the catalog's own key included`() {
        val undeclared = listOf(CatalogValidationCodes.DEPENDENCY_CATALOG_UNDECLARED to "t.resource.inheritsFrom[0].catalogKey")
        assertEquals(undeclared, findings(theme("parks", "house-style", "other")))
        assertEquals(undeclared, findings(theme("parks", "house-style", "letters"), theme("house-style")))
    }

    @Test
    fun `a malformed key or alias is refused`() {
        assertEquals(listOf(CatalogValidationCodes.RESOURCE_KEY_INVALID to "t.resource.inheritsFrom[0].key"), findings(theme("parks", "House")))
        assertTrue(CatalogValidationCodes.RESOURCE_KEY_INVALID to "t.resource.inheritsFrom[0].catalogKey" in findings(theme("parks", "house-style", "Brand")))
    }

    @Test
    fun `a cycle and too many themes are refused`() {
        assertEquals(
            listOf(CatalogValidationCodes.THEME_BASE_CYCLE to "t.resource.inheritsFrom"),
            findings(theme("parks", "house-style"), theme("house-style", "parks")),
        )
        val chain = (2..11).map { theme("theme-$it", if (it < 11) "theme-${it + 1}" else null) }.toTypedArray()
        assertEquals(listOf(CatalogValidationCodes.THEME_BASES_TOO_MANY to "t.resource.inheritsFrom"), findings(theme("theme-1", "theme-2"), *chain))
        assertEquals(emptyList(), findings(theme("theme-2", "theme-3"), *chain.drop(1).toTypedArray()))
    }

    @Test
    fun `a consumer that has the dependencies' content finds a cycle through them`() {
        lateinit var letters: ThemeScope
        val house = ThemeScope.of(ThemeCatalog("acme.com", "acme", "house"), mapOf("house-style" to theme("house-style", "parks", "letters"))) { ThemeDependency.Declared(letters) }
        val parks = theme("parks", "house-style", "brand")
        letters = ThemeScope.of(ThemeCatalog("acme.com", "acme", "letters"), mapOf("parks" to parks)) { ThemeDependency.Declared(house) }

        assertEquals(listOf(CatalogValidationCodes.THEME_BASE_CYCLE to "t.resource.inheritsFrom"), findings(parks, scope = letters))
    }

    @Test
    fun `a theme without a base is written without the member`() {
        val mapper = jsonMapper { addModule(kotlinModule()) }
        assertFalse(mapper.valueToTree<tools.jackson.databind.JsonNode>(theme("parks")).has("inheritsFrom"))
        assertFalse(mapper.valueToTree<tools.jackson.databind.JsonNode>(theme("parks").copy(inheritsFrom = emptyList())).has("inheritsFrom"))
        assertEquals("""[{"key":"house-style"}]""", mapper.valueToTree<tools.jackson.databind.JsonNode>(theme("parks", "house-style"))["inheritsFrom"].toString())
    }
}
