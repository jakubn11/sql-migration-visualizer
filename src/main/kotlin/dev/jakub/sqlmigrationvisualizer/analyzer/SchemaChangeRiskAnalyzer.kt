package dev.jakub.sqlmigrationvisualizer.analyzer

import dev.jakub.sqlmigrationvisualizer.model.ColumnDef
import dev.jakub.sqlmigrationvisualizer.model.ForeignKey
import dev.jakub.sqlmigrationvisualizer.model.MigrationRisk
import dev.jakub.sqlmigrationvisualizer.model.MigrationRiskItem
import dev.jakub.sqlmigrationvisualizer.model.MigrationRiskLevel
import dev.jakub.sqlmigrationvisualizer.model.SchemaRenames
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.TableSchema

internal object SchemaChangeRiskAnalyzer {

    /**
     * [renames] names what kept its data under a new name. Without it a rename can only
     * be read as the old name dropped and the new one added.
     */
    fun analyze(from: SchemaVersion, to: SchemaVersion, renames: SchemaRenames = SchemaRenames()): MigrationRisk {
        val items = mutableListOf<MigrationRiskItem>()

        val fromTables = from.tables
        val toTables = to.tables
        val oldNameOf = renames.tables.entries
            .filter { (oldName, newName) ->
                oldName in fromTables && oldName !in toTables && newName in toTables && newName !in fromTables
            }
            .associate { (oldName, newName) -> newName to oldName }
        val tableNames = (fromTables.keys + toTables.keys - oldNameOf.values.toSet()).toSortedSet()

        for (tableName in tableNames) {
            val oldName = oldNameOf[tableName]
            val before = fromTables[oldName ?: tableName]
            val after = toTables[tableName]

            when {
                before == null && after != null -> {
                    val requiredColumns = after.columns.filter { !it.nullable && !it.isPrimaryKey && it.defaultValue == null }
                    if (requiredColumns.isNotEmpty()) {
                        items += MigrationRiskItem(
                            level = MigrationRiskLevel.MEDIUM,
                            title = "New table requires complete inserts",
                            detail = "${after.name} adds required column(s): ${requiredColumns.joinToString(", ") { it.name }}.",
                            tableName = after.name
                        )
                    }
                }

                before != null && after == null -> {
                    items += MigrationRiskItem(
                        level = MigrationRiskLevel.HIGH,
                        title = "Table dropped",
                        detail = "$tableName is removed entirely, which can delete data for every environment applying this migration.",
                        tableName = tableName
                    )
                }

                before != null && after != null -> {
                    if (oldName != null && !oldName.equals(after.name, ignoreCase = true)) {
                        items += MigrationRiskItem(
                            level = MigrationRiskLevel.MEDIUM,
                            title = "Table renamed",
                            detail = "$oldName is renamed to ${after.name}. Its data stays, but queries, views and application code that use the old name stop working.",
                            tableName = after.name
                        )
                    }
                    val columnRenames = columnRenamesFor(before, after, renames)
                    for ((oldColumn, newColumn) in columnRenames) {
                        if (oldColumn.equals(newColumn, ignoreCase = true)) continue
                        items += MigrationRiskItem(
                            level = MigrationRiskLevel.MEDIUM,
                            title = "Column renamed",
                            detail = "${after.name}.$oldColumn is renamed to $newColumn. Its data stays, but queries and application code that use the old name stop working.",
                            tableName = after.name,
                            columnName = newColumn
                        )
                    }
                    items += analyzeTableDelta(underNewNames(before, after.name, columnRenames, renames), after)
                }
            }
        }

        val score = items.sumOf(::scoreFor)
        val level = when {
            items.any { it.level == MigrationRiskLevel.HIGH } || score >= 6 -> MigrationRiskLevel.HIGH
            items.any { it.level == MigrationRiskLevel.MEDIUM } || score >= 2 -> MigrationRiskLevel.MEDIUM
            else -> MigrationRiskLevel.LOW
        }

        val headline = when {
            items.isEmpty() -> "Low-risk additive change"
            level == MigrationRiskLevel.HIGH -> "High-risk migration review recommended"
            level == MigrationRiskLevel.MEDIUM -> "Moderate migration review recommended"
            else -> "Mostly additive schema change"
        }

        return MigrationRisk(
            level = level,
            score = score,
            headline = headline,
            items = items.take(8)
        )
    }

    private fun columnRenamesFor(before: TableSchema, after: TableSchema, renames: SchemaRenames): Map<String, String> =
        renames.columns.entries
            .firstOrNull { it.key.equals(after.name, ignoreCase = true) }
            ?.value.orEmpty()
            .filter { (oldColumn, newColumn) ->
                before.columns.any { it.name == oldColumn } && after.columns.any { it.name == newColumn }
            }

    /**
     * [before] as it would read had its renames already happened — its own columns, and
     * the tables and columns its foreign keys point at — so that only real changes are
     * left for the comparison with the table after the migration.
     */
    private fun underNewNames(
        before: TableSchema,
        newName: String,
        columnRenames: Map<String, String>,
        renames: SchemaRenames
    ): TableSchema {
        fun Map<String, String>.newNameOf(name: String): String =
            entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: name

        return before.copy(
            name = newName,
            columns = before.columns.map { it.copy(name = columnRenames.newNameOf(it.name)) },
            primaryKey = before.primaryKey.map { columnRenames.newNameOf(it) },
            foreignKeys = before.foreignKeys.map { foreignKey ->
                val referencedTable = if (foreignKey.referencedTable.equals(before.name, ignoreCase = true)) {
                    newName
                } else {
                    renames.tables.newNameOf(foreignKey.referencedTable)
                }
                val referencedColumnRenames = renames.columns.entries
                    .firstOrNull { it.key.equals(referencedTable, ignoreCase = true) }
                    ?.value.orEmpty()
                foreignKey.copy(
                    columns = foreignKey.columns.map { columnRenames.newNameOf(it) },
                    referencedTable = referencedTable,
                    referencedColumns = foreignKey.referencedColumns.map { referencedColumnRenames.newNameOf(it) }
                )
            }
        )
    }

    private fun analyzeTableDelta(before: TableSchema, after: TableSchema): List<MigrationRiskItem> {
        val items = mutableListOf<MigrationRiskItem>()

        val beforeColumns = before.columns.associateBy { it.name }
        val afterColumns = after.columns.associateBy { it.name }

        for (column in before.columns) {
            if (!afterColumns.containsKey(column.name)) {
                items += MigrationRiskItem(
                    level = MigrationRiskLevel.HIGH,
                    title = "Column dropped",
                    detail = "${before.name}.${column.name} is removed, which can discard data and break older queries.",
                    tableName = before.name,
                    columnName = column.name
                )
            }
        }

        for (column in after.columns) {
            val previous = beforeColumns[column.name]
            if (previous == null) {
                if (!column.nullable && !column.isPrimaryKey && column.defaultValue == null) {
                    items += MigrationRiskItem(
                        level = MigrationRiskLevel.HIGH,
                        title = "Required column added without default",
                        detail = "${after.name}.${column.name} is required and has no default, so existing rows need a backfill plan.",
                        tableName = after.name,
                        columnName = column.name
                    )
                }
                continue
            }

            analyzeColumnChange(after.name, previous, column)?.let(items::add)
        }

        if (normalizePrimaryKey(before.primaryKey) != normalizePrimaryKey(after.primaryKey)) {
            items += MigrationRiskItem(
                level = MigrationRiskLevel.HIGH,
                title = "Primary key changed",
                detail = "${after.name} changes its primary key definition, which often requires table rebuilds and careful data validation.",
                tableName = after.name
            )
        }

        if (normalizeForeignKeys(before.foreignKeys) != normalizeForeignKeys(after.foreignKeys)) {
            items += MigrationRiskItem(
                level = MigrationRiskLevel.MEDIUM,
                title = "Foreign keys changed",
                detail = "${after.name} changes foreign key relationships, which can affect writes, deletes, and seed order.",
                tableName = after.name
            )
        }

        return items
    }

    private fun analyzeColumnChange(
        tableName: String,
        before: ColumnDef,
        after: ColumnDef
    ): MigrationRiskItem? {
        val changes = mutableListOf<String>()
        var level = MigrationRiskLevel.LOW

        if (!before.type.equals(after.type, ignoreCase = true)) {
            val narrowing = isPotentiallyNarrowingTypeChange(before.type, after.type)
            level = if (narrowing) MigrationRiskLevel.HIGH else MigrationRiskLevel.MEDIUM
            changes += if (narrowing) {
                "type narrows from ${before.type} to ${after.type}"
            } else {
                "type changes from ${before.type} to ${after.type}"
            }
        }

        if (before.nullable && !after.nullable) {
            level = maxLevel(level, MigrationRiskLevel.MEDIUM)
            changes += "nullability tightens to NOT NULL"
        }

        if ((before.defaultValue ?: "") != (after.defaultValue ?: "")) {
            level = maxLevel(level, MigrationRiskLevel.LOW)
            changes += "default value changes"
        }

        if (before.isPrimaryKey != after.isPrimaryKey) {
            level = maxLevel(level, MigrationRiskLevel.HIGH)
            changes += "primary key membership changes"
        }

        if (changes.isEmpty()) return null

        val title = when (level) {
            MigrationRiskLevel.HIGH -> "High-impact column change"
            MigrationRiskLevel.MEDIUM -> "Column contract changed"
            MigrationRiskLevel.LOW -> "Column definition updated"
        }

        return MigrationRiskItem(
            level = level,
            title = title,
            detail = "$tableName.${after.name} ${changes.joinToString(", ")}.",
            tableName = tableName,
            columnName = after.name
        )
    }

    private fun scoreFor(item: MigrationRiskItem): Int =
        when (item.level) {
            MigrationRiskLevel.HIGH -> 4
            MigrationRiskLevel.MEDIUM -> 2
            MigrationRiskLevel.LOW -> 1
        }

    private fun maxLevel(left: MigrationRiskLevel, right: MigrationRiskLevel): MigrationRiskLevel =
        if (left.ordinal >= right.ordinal) left else right

    private fun normalizePrimaryKey(primaryKey: List<String>): List<String> =
        primaryKey.map { it.lowercase() }.sorted()

    private fun normalizeForeignKeys(foreignKeys: List<ForeignKey>): List<String> =
        foreignKeys.map { fk ->
            buildString {
                append(fk.columns.map { it.lowercase() }.sorted().joinToString(","))
                append("->")
                append(fk.referencedTable.lowercase())
                append("(")
                append(fk.referencedColumns.map { it.lowercase() }.sorted().joinToString(","))
                append(")")
            }
        }.sorted()

    private fun isPotentiallyNarrowingTypeChange(beforeType: String, afterType: String): Boolean {
        val before = beforeType.trim().lowercase()
        val after = afterType.trim().lowercase()
        if (before == after) return false
        if ((before.startsWith("bigint") && after.startsWith("int")) ||
            (before.startsWith("text") && after.startsWith("varchar")) ||
            (before.startsWith("double") && after.startsWith("float"))
        ) {
            return true
        }

        val beforeLength = lengthHint(before)
        val afterLength = lengthHint(after)
        return beforeLength != null && afterLength != null && afterLength < beforeLength
    }

    private fun lengthHint(type: String): Int? =
        Regex("""\((\d+)\)""").find(type)?.groupValues?.getOrNull(1)?.toIntOrNull()
}
