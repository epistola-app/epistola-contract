// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package app.epistola.catalog.migration

import tools.jackson.databind.node.ObjectNode

/**
 * Wire v9 adds data types (contract ADR 0009) and renames or removes nothing, so a v8 document is
 * already a v9 one: the migration only moves its version. A v8 archive holds no data type, and its
 * schemas hold no `epistola:` reference; one that refers to a schema on the web is reported by the
 * validator, as a warning for content written before v9 (part 9).
 */
internal class CatalogV8ToV9Migration : CatalogSchemaMigration {
    override val fromVersion: Int = 8
    override val toVersion: Int = 9

    override fun migrateManifest(
        tree: ObjectNode,
        options: CatalogMigrationOptions,
    ): CatalogMigrationStepResult {
        tree.put("schemaVersion", toVersion)
        return CatalogMigrationStepResult()
    }

    override fun migrateResource(
        tree: ObjectNode,
        path: String,
        @Suppress("UNUSED_PARAMETER") context: CatalogMigrationContext,
    ): CatalogMigrationStepResult {
        tree.put("schemaVersion", toVersion)
        return CatalogMigrationStepResult()
    }
}
