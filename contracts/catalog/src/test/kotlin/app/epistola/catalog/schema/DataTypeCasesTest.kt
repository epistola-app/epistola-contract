// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.schema

import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals

/** Runs the shared data type cases (`fixtures/v1/data-types/cases.json`), which TypeScript runs too. */
class DataTypeCasesTest {
    @TestFactory
    fun `every shared data type case gives its recorded result`(): List<DynamicTest> = DataTypeFixtures.read("cases.json")["cases"].toList().map { case ->
        DynamicTest.dynamicTest("${case["operation"].asString()}: ${case["name"].asString()}") {
            assertEquals(case["expected"], DataTypeFixtures.run(case))
        }
    }
}
