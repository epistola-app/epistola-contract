// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.theme

import app.epistola.catalog.protocol.ThemeResource
import com.fasterxml.jackson.annotation.JsonInclude
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.treeToValue
import kotlin.test.assertEquals

/** Runs the shared theme base cases (`fixtures/v1/theme-bases/`), which TypeScript runs too. */
class ThemeBasesCasesTest {
    private val mapper = jsonMapper {
        addModule(kotlinModule())
        changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_NULL) }
    }

    private fun read(name: String): JsonNode = requireNotNull(javaClass.getResourceAsStream("/META-INF/epistola-catalog/fixtures/v1/theme-bases/$name")) {
        "no fixture theme-bases/$name"
    }.use(mapper::readTree)

    private val scopes: Map<String, ThemeScope> = buildMap {
        read("scopes.json")["scopes"].properties().forEach { (name, definition) ->
            val catalog = definition["catalog"]
            val aliases = definition["aliases"]
            put(
                name,
                ThemeScope.of(
                    ThemeCatalog(catalog["registry"].asString(), catalog["namespace"].asString(), catalog["key"].asString(), catalog["version"].asString()),
                    definition["themes"].properties().associate { (key, theme) -> key to mapper.treeToValue<ThemeResource>(theme) },
                ) { alias ->
                    val target = aliases[alias]
                    when {
                        target == null -> ThemeDependency.Undeclared
                        target.isNull -> ThemeDependency.Unavailable
                        else -> ThemeDependency.Declared(getValue(target.asString()))
                    }
                },
            )
        }
    }

    @TestFactory
    fun `every shared theme base case gives its recorded result`(): List<DynamicTest> = read("cases.json")["cases"].toList().map { case ->
        DynamicTest.dynamicTest(case["name"].asString()) {
            val scope = scopes.getValue(case["scope"].asString())
            val start = (scope.find(null, case["theme"].asString()) as ThemeLookup.Found).theme
            val result = ThemeBases.resolve(start)
            val actual = mapOf(
                "resolved" to result.resolved?.let { resolved ->
                    mapOf(
                        "theme" to resolved.theme,
                        "chain" to resolved.chain.map { mapOf("catalog" to it.scope.catalog.key, "key" to it.resource.key) },
                        "sources" to resolved.sources,
                    )
                },
                "findings" to result.findings.map { mapOf("code" to it.code, "catalog" to it.theme.catalog.key, "key" to it.theme.key) },
                "unavailable" to result.unavailable,
            )
            // Through text, so that a number is compared by its value and not by its Kotlin type.
            val actualJson = mapper.readTree(mapper.writeValueAsString(actual))
            assertEquals(case["expected"].get("findings"), actualJson["findings"])
            assertEquals(case["expected"].get("unavailable"), actualJson["unavailable"])
            assertEquals(case["expected"].get("resolved").takeUnless { it.isNull }, actualJson["resolved"]?.takeUnless { it.isNull })
        }
    }
}
