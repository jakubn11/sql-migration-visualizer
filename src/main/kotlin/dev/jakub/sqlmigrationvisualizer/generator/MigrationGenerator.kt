package dev.jakub.sqlmigrationvisualizer.generator

import dev.jakub.sqlmigrationvisualizer.model.ColumnDef
import dev.jakub.sqlmigrationvisualizer.model.ForeignKey
import dev.jakub.sqlmigrationvisualizer.model.SchemaRenames
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.TableSchema

/**
 * Generates SQL migration statements by comparing two schema versions.
 *
 * The generator prefers lightweight ALTER statements for common changes
 * and falls back to a table rebuild when the selected dialect cannot
 * express the change safely.
 *
 * The model keeps a column's name, type, nullability, default and keys. What a
 * definition says beyond that (UNIQUE, CHECK, COLLATE, AUTOINCREMENT, ON DELETE …)
 * cannot be written back, so every statement that defines a column or a table
 * anew is preceded by a `-- WARNING:` naming what it leaves out.
 */
class MigrationGenerator {

    fun generateMigration(
        from: SchemaVersion,
        to: SchemaVersion,
        dialect: SqlDialect = SqlDialect.GENERIC
    ): String {
        val statements = mutableListOf<String>()
        val remainingFrom = from.tables.toMutableMap()
        val remainingTo = to.tables.toMutableMap()
        val comparableTables = mutableListOf<Pair<TableSchema, TableSchema>>()

        detectTableRenames(remainingFrom, remainingTo).forEach { (oldName, newName) ->
            val fromTable = remainingFrom.remove(oldName) ?: return@forEach
            val toTable = remainingTo.remove(newName) ?: return@forEach
            statements.add(renderRenameTable(oldName, newName, dialect))
            comparableTables += fromTable.copy(name = newName) to toTable
        }

        (remainingFrom.keys intersect remainingTo.keys).sorted().forEach { tableName ->
            val fromTable = remainingFrom.remove(tableName) ?: return@forEach
            val toTable = remainingTo.remove(tableName) ?: return@forEach
            comparableTables += fromTable to toTable
        }

        // New tables go before the changes to existing ones, which may gain keys to them. A new
        // table's key to an existing table that changes here waits until after those changes (the
        // change may add the column, or rebuild and drop the table), as does a key that closes a
        // cycle. SQLite keeps both inline: it can't add a key later.
        val tableChanges = comparableTables.map { (fromTable, toTable) -> generateTableChanges(fromTable, toTable, dialect) }
        val changedTables = comparableTables.zip(tableChanges)
            .filter { (_, changes) -> changes.isNotEmpty() }
            .map { (tables, _) -> tables.second.name.lowercase() }
            .toSet()
        val createOrder = orderByForeignKeys(remainingTo)
        val deferredKeys = if (dialect == SqlDialect.SQLITE) emptyList() else {
            val referencesChangedTable = createOrder.names.flatMap { name ->
                remainingTo.getValue(name).foreignKeys.withIndex()
                    .filter { (_, fk) -> fk.referencedTable.lowercase() in changedTables }
                    .map { name to it.index }
            }
            (createOrder.deferred + referencesChangedTable).distinct()
        }
        createOrder.names.forEach { name ->
            val table = remainingTo.getValue(name)
            val skipped = deferredKeys.filter { it.first == name }.map { it.second }.toSet()
            statements.add(withWarning(unmodeledWarning(table), generateCreateTable(table, dialect, skipForeignKeys = skipped)))
        }

        tableChanges.forEach { statements += it }

        deferredKeys.forEach { (name, index) ->
            val table = remainingTo.getValue(name)
            statements.add("ALTER TABLE ${quote(table.name, dialect)} ADD ${renderForeignKey(table.foreignKeys[index], dialect)};")
        }

        orderByForeignKeys(remainingFrom).names.asReversed().forEach { name ->
            statements.add("DROP TABLE IF EXISTS ${quote(name, dialect)};")
        }

        return if (statements.isEmpty()) {
            "-- No changes detected between version ${from.version} and version ${to.version}"
        } else {
            statements.joinToString("\n\n")
        }
    }

    /**
     * The renames [generateMigration] reads into the same two versions, so that a risk
     * report describes the SQL this generator writes rather than a drop and an add.
     */
    fun detectRenames(from: SchemaVersion, to: SchemaVersion): SchemaRenames {
        val tables = detectTableRenames(from.tables, to.tables).toMap()
        val columns = linkedMapOf<String, Map<String, String>>()
        (from.tables.keys intersect to.tables.keys).sorted().forEach { tableName ->
            val fromTable = from.tables[tableName] ?: return@forEach
            val toTable = to.tables[tableName] ?: return@forEach
            val renamed = detectColumnRenames(fromTable, toTable)
            if (renamed.isNotEmpty()) columns[toTable.name] = renamed
        }
        return SchemaRenames(tables, columns)
    }

    private fun generateTableChanges(
        fromTable: TableSchema,
        toTable: TableSchema,
        dialect: SqlDialect
    ): List<String> {
        val renamePairs = detectColumnRenames(fromTable, toTable)
        val renamedSources = renamePairs.keys
        val renamedTargets = renamePairs.values.toSet()

        val fromByName = fromTable.columns.associateBy { it.name }
        val toByName = toTable.columns.associateBy { it.name }

        val addedColumns = toTable.columns.filter { it.name !in fromByName && it.name !in renamedTargets }
        val removedColumns = fromTable.columns.filter { it.name !in toByName && it.name !in renamedSources }
        val commonColumns = fromTable.columns.map { it.name }.toSet().intersect(toTable.columns.map { it.name }.toSet())

        val requiresRebuild =
            removedColumns.isNotEmpty() ||
                normalizePrimaryKey(fromTable.primaryKey) != normalizePrimaryKey(toTable.primaryKey) ||
                normalizeForeignKeys(fromTable.foreignKeys) != normalizeForeignKeys(toTable.foreignKeys)

        if (!requiresRebuild) {
            val statements = mutableListOf<String>()

            renamePairs.forEach { (oldName, newName) ->
                val renamedColumn = toByName[newName] ?: return@forEach
                statements += renderRenameColumn(toTable, oldName, renamedColumn, dialect)
            }

            val alterStatements = generateColumnAlterStatements(toTable, commonColumns, fromByName, toByName, dialect)
            if (alterStatements != null) {
                statements += alterStatements
                addedColumns.forEach { column ->
                    statements.add(
                        withWarning(
                            unmodeledWarning(toTable, listOf(column), tableLevel = false),
                            "ALTER TABLE ${quote(toTable.name, dialect)} ADD COLUMN ${buildColumnSql(column, dialect)};"
                        )
                    )
                }
                return statements
            }
        }

        return generateRebuildPlan(fromTable, toTable, renamePairs, dialect)
    }

    private fun generateColumnAlterStatements(
        table: TableSchema,
        commonColumns: Set<String>,
        fromByName: Map<String, ColumnDef>,
        toByName: Map<String, ColumnDef>,
        dialect: SqlDialect
    ): List<String>? {
        val statements = mutableListOf<String>()
        val tableName = quote(table.name, dialect)

        commonColumns.sorted().forEach { name ->
            val oldCol = fromByName[name] ?: return@forEach
            val newCol = toByName[name] ?: return@forEach
            if (isSameColumnDefinition(oldCol, newCol)) return@forEach
            if (oldCol.isPrimaryKey != newCol.isPrimaryKey) return null

            when (dialect) {
                SqlDialect.GENERIC -> return null
                SqlDialect.SQLITE -> return null
                SqlDialect.POSTGRESQL -> {
                    val columnName = quote(newCol.name, dialect)
                    if (!oldCol.type.equals(newCol.type, ignoreCase = true)) {
                        statements += "ALTER TABLE $tableName ALTER COLUMN $columnName TYPE ${newCol.type};"
                    }
                    if (oldCol.nullable != newCol.nullable) {
                        statements += "ALTER TABLE $tableName ALTER COLUMN $columnName " +
                            if (newCol.nullable) "DROP NOT NULL;" else "SET NOT NULL;"
                    }
                    if (oldCol.defaultValue != newCol.defaultValue) {
                        statements += if (newCol.defaultValue == null) {
                            "ALTER TABLE $tableName ALTER COLUMN $columnName DROP DEFAULT;"
                        } else {
                            "ALTER TABLE $tableName ALTER COLUMN $columnName SET DEFAULT ${newCol.defaultValue};"
                        }
                    }
                }
                SqlDialect.MYSQL -> {
                    // MODIFY COLUMN replaces the whole definition, not only what changed.
                    statements += withWarning(
                        unmodeledWarning(table, listOf(newCol), tableLevel = false),
                        "ALTER TABLE $tableName MODIFY COLUMN ${buildColumnSql(newCol, dialect)};"
                    )
                }
            }
        }

        return statements
    }

    private fun generateRebuildPlan(
        fromTable: TableSchema,
        toTable: TableSchema,
        renamePairs: Map<String, String>,
        dialect: SqlDialect
    ): List<String> {
        val statements = mutableListOf<String>()
        val tempTableName = "${toTable.name}__new"
        val sourceColumns = fromTable.columns.associateBy { it.name }
        // Target column to the SQL that fills it: a source column, or a default expression.
        val sharedColumns = mutableListOf<Pair<String, String>>()
        val notes = mutableListOf<String>()

        toTable.columns.forEach { targetColumn ->
            val renamedSource = renamePairs.entries.firstOrNull { it.value == targetColumn.name }?.key
            val sourceName = when {
                renamedSource != null -> renamedSource
                sourceColumns.containsKey(targetColumn.name) -> targetColumn.name
                else -> null
            }

            when {
                sourceName != null -> {
                    val target = quote(targetColumn.name, dialect)
                    val source = quote(sourceName, dialect)
                    sharedColumns += target to if (sourceName == targetColumn.name) source else "$source AS $target"
                }
                targetColumn.defaultValue != null -> {
                    sharedColumns += quote(targetColumn.name, dialect) to targetColumn.defaultValue
                }
                targetColumn.nullable || targetColumn.isPrimaryKey -> {
                    // Let the dialect apply NULL / implicit primary-key behavior.
                }
                else -> {
                    notes += "-- TODO: Provide a value for required column ${toTable.name}.${targetColumn.name} before running this migration."
                }
            }
        }

        statements += "-- Rebuild ${toTable.name} to apply complex schema changes safely."
        if (dialect == SqlDialect.SQLITE) {
            statements += "-- SQLite cannot ALTER COLUMN type/nullability/default in place; a 12-step rebuild is the standard workaround."
        }
        statements += "-- WARNING: dropping ${fromTable.name} also drops its indexes and triggers, and this draft does not " +
            "recreate them. Add their CREATE INDEX / CREATE TRIGGER statements after the rename, and review views that use the table."
        if (dialect == SqlDialect.SQLITE) {
            statements += "PRAGMA foreign_keys=OFF;"
            statements += "BEGIN TRANSACTION;"
        }
        // MySQL wants a foreign key's name unique in the whole database, and the old table
        // still holds it while the new one is created.
        val keepsForeignKeyNames = dialect != SqlDialect.MYSQL
        val droppedForeignKeyNames = if (keepsForeignKeyNames) {
            emptyList()
        } else {
            toTable.foreignKeys.mapNotNull { it.constraintName }.map { name ->
                "foreign key name $name (still taken by ${fromTable.name} at this point; MySQL generates one instead)"
            }
        }
        statements += withWarning(
            unmodeledWarning(toTable, alsoLeftOut = droppedForeignKeyNames),
            generateCreateTable(toTable.copy(name = tempTableName), dialect, keepsForeignKeyNames)
        )

        if (sharedColumns.isNotEmpty()) {
            val insertColumns = sharedColumns.joinToString(", ") { it.first }
            val selectColumns = sharedColumns.joinToString(", ") { it.second }
            statements += "INSERT INTO ${quote(tempTableName, dialect)} ($insertColumns)\n" +
                "SELECT $selectColumns\nFROM ${quote(fromTable.name, dialect)};"
        }

        statements += notes
        statements += "DROP TABLE ${quote(fromTable.name, dialect)};"
        statements += renderRenameTable(tempTableName, toTable.name, dialect)
        if (dialect == SqlDialect.SQLITE) {
            statements += "COMMIT;"
            statements += "PRAGMA foreign_keys=ON;"
        }
        return statements
    }

    private fun renderRenameTable(oldName: String, newName: String, dialect: SqlDialect): String =
        when (dialect) {
            SqlDialect.MYSQL -> "RENAME TABLE ${quote(oldName, dialect)} TO ${quote(newName, dialect)};"
            // PostgreSQL and SQLite take the new name without its schema.
            else -> "ALTER TABLE ${quote(oldName, dialect)} RENAME TO ${quote(newName.substringAfterLast('.'), dialect)};"
        }

    private fun renderRenameColumn(
        table: TableSchema,
        oldName: String,
        newColumn: ColumnDef,
        dialect: SqlDialect
    ): String {
        val tableName = quote(table.name, dialect)
        return when (dialect) {
            // CHANGE COLUMN restates the whole definition along with the new name.
            SqlDialect.MYSQL -> withWarning(
                unmodeledWarning(table, listOf(newColumn), tableLevel = false),
                "ALTER TABLE $tableName CHANGE COLUMN ${quote(oldName, dialect)} ${buildColumnSql(newColumn, dialect)};"
            )
            else -> "ALTER TABLE $tableName RENAME COLUMN ${quote(oldName, dialect)} TO ${quote(newColumn.name, dialect)};"
        }
    }

    /**
     * The `-- WARNING:` that goes above a statement defining [columns] of [table] anew
     * (and, with [tableLevel], the table itself), or null when the model holds all of it.
     */
    private fun unmodeledWarning(
        table: TableSchema,
        columns: List<ColumnDef> = table.columns,
        tableLevel: Boolean = true,
        alsoLeftOut: List<String> = emptyList()
    ): String? {
        val leftOut = columns.mapNotNull { column -> column.unmodeledConstraints?.let { "${column.name}: $it" } } +
            (if (tableLevel) table.unmodeledConstraints else emptyList()) +
            alsoLeftOut
        if (leftOut.isEmpty()) return null
        return buildString {
            append("-- WARNING: the statement below leaves out parts of ${table.name} that this draft cannot write. ")
            append("Add them back by hand before running it:")
            leftOut.forEach { append("\n--   ").append(it.replace(LINE_BREAKS, " ")) }
        }
    }

    private fun withWarning(warning: String?, statement: String): String =
        if (warning == null) statement else "$warning\n$statement"

    /**
     * [identifier] as it has to be written in [dialect]: each dot-separated part in
     * quotes when it is a reserved word or holds anything but letters, digits, `_`
     * and `$`. Everything else stays bare — in PostgreSQL quoting a name also makes
     * its case significant, and the parser no longer knows whether it was quoted.
     */
    private fun quote(identifier: String, dialect: SqlDialect): String {
        val quoteChar = if (dialect == SqlDialect.MYSQL) '`' else '"'
        val reserved = when (dialect) {
            SqlDialect.MYSQL, SqlDialect.SQLITE -> RESERVED_WORDS + LENIENT_DIALECT_RESERVED_WORDS
            else -> RESERVED_WORDS
        }
        return identifier.split('.').joinToString(".") { part ->
            if (BARE_IDENTIFIER.matches(part) && part.uppercase() !in reserved) {
                part
            } else {
                "$quoteChar${part.replace(quoteChar.toString(), "$quoteChar$quoteChar")}$quoteChar"
            }
        }
    }

    private fun detectTableRenames(
        fromTables: Map<String, TableSchema>,
        toTables: Map<String, TableSchema>
    ): List<Pair<String, String>> {
        val removed = fromTables.keys - toTables.keys
        val added = toTables.keys - fromTables.keys
        val renames = mutableListOf<Pair<String, String>>()
        val usedTargets = mutableSetOf<String>()

        removed.sorted().forEach { oldName ->
            val fromTable = fromTables[oldName] ?: return@forEach
            val candidate = added
                .filterNot { it in usedTargets }
                .firstOrNull { newName ->
                    val toTable = toTables[newName] ?: return@firstOrNull false
                    tableSignature(fromTable) == tableSignature(toTable)
                }
            if (candidate != null) {
                renames += oldName to candidate
                usedTargets += candidate
            }
        }

        return renames
    }

    private fun detectColumnRenames(fromTable: TableSchema, toTable: TableSchema): Map<String, String> {
        val removed = fromTable.columns.filter { oldCol -> toTable.columns.none { it.name == oldCol.name } }.toMutableList()
        val added = toTable.columns.filter { newCol -> fromTable.columns.none { it.name == newCol.name } }.toMutableList()
        val renames = linkedMapOf<String, String>()

        val iterator = removed.iterator()
        while (iterator.hasNext()) {
            val oldColumn = iterator.next()
            val candidates = added.filter { isRenameCompatible(oldColumn, it) }
            if (candidates.size == 1) {
                val target = candidates.first()
                renames[oldColumn.name] = target.name
                added.remove(target)
                iterator.remove()
            }
        }

        return renames
    }

    private fun isRenameCompatible(fromColumn: ColumnDef, toColumn: ColumnDef): Boolean {
        return fromColumn.name != toColumn.name &&
            fromColumn.type.equals(toColumn.type, ignoreCase = true) &&
            fromColumn.nullable == toColumn.nullable &&
            fromColumn.defaultValue == toColumn.defaultValue &&
            fromColumn.isPrimaryKey == toColumn.isPrimaryKey
    }

    private fun isSameColumnDefinition(fromColumn: ColumnDef, toColumn: ColumnDef): Boolean {
        return fromColumn.type.equals(toColumn.type, ignoreCase = true) &&
            fromColumn.nullable == toColumn.nullable &&
            fromColumn.defaultValue == toColumn.defaultValue &&
            fromColumn.isPrimaryKey == toColumn.isPrimaryKey
    }

    private fun tableSignature(table: TableSchema): String {
        val columns = table.columns.joinToString("|") { columnSignature(it, includeName = true) }
        val primaryKey = normalizePrimaryKey(table.primaryKey)
        val foreignKeys = normalizeForeignKeys(table.foreignKeys)
        return "$columns::$primaryKey::$foreignKeys"
    }

    private fun columnSignature(column: ColumnDef, includeName: Boolean): String {
        val namePart = if (includeName) "${column.name}:" else ""
        return buildString {
            append(namePart)
            append(column.type.uppercase())
            append(':')
            append(if (column.nullable) "NULL" else "NOT_NULL")
            append(':')
            append(column.defaultValue ?: "")
            append(':')
            append(if (column.isPrimaryKey) "PK" else "NO_PK")
        }
    }

    private fun normalizePrimaryKey(primaryKey: List<String>): String =
        primaryKey.joinToString(",") { it.lowercase() }

    private fun normalizeForeignKeys(foreignKeys: List<ForeignKey>): String =
        foreignKeys
            .map {
                "${it.columns.joinToString(",") { col -> col.lowercase() }}->${it.referencedTable.lowercase()}(${it.referencedColumns.joinToString(",") { col -> col.lowercase() }})"
            }
            .sorted()
            .joinToString("|")

    private fun buildColumnSql(column: ColumnDef, dialect: SqlDialect): String {
        val parts = mutableListOf(quote(column.name, dialect), column.type)
        if (column.isPrimaryKey) parts.add("PRIMARY KEY")
        if (!column.nullable && !column.isPrimaryKey) parts.add("NOT NULL")
        if (column.defaultValue != null) parts.add("DEFAULT ${column.defaultValue}")
        return parts.joinToString(" ")
    }

    private fun generateCreateTable(
        table: TableSchema,
        dialect: SqlDialect,
        keepForeignKeyNames: Boolean = true,
        skipForeignKeys: Set<Int> = emptySet()
    ): String {
        val sb = StringBuilder()
        sb.append("CREATE TABLE ${quote(table.name, dialect)} (\n")

        val lines = mutableListOf<String>()
        for (col in table.columns) {
            lines.add("    ${buildColumnSql(col, dialect)}")
        }

        val inlinePrimaryKeys = table.columns.filter { it.isPrimaryKey }.map { it.name.lowercase() }.toSet()
        if (table.primaryKey.isNotEmpty() && table.primaryKey.map { it.lowercase() }.toSet() != inlinePrimaryKeys) {
            lines.add("    PRIMARY KEY (${table.primaryKey.joinToString(", ") { quote(it, dialect) }})")
        }

        table.foreignKeys.forEachIndexed { index, fk ->
            if (index !in skipForeignKeys) lines.add("    ${renderForeignKey(fk, dialect, keepForeignKeyNames)}")
        }

        sb.append(lines.joinToString(",\n"))
        sb.append("\n);")
        return sb.toString()
    }

    private fun renderForeignKey(fk: ForeignKey, dialect: SqlDialect, keepName: Boolean = true): String {
        val name = fk.constraintName
            ?.takeIf { keepName }
            ?.let { "CONSTRAINT ${quote(it, dialect)} " }
            .orEmpty()
        val columns = fk.columns.joinToString(", ") { quote(it, dialect) }
        val referencedColumns = fk.referencedColumns.joinToString(", ") { quote(it, dialect) }
        return "${name}FOREIGN KEY ($columns) REFERENCES ${quote(fk.referencedTable, dialect)}($referencedColumns)"
    }

    private class TableOrder(val names: List<String>, val deferred: List<Pair<String, Int>>)

    /**
     * Referenced tables before the tables that point at them, ties alphabetical. A key that
     * closes a cycle can't be satisfied by any order: it is listed in [TableOrder.deferred]
     * as (table, key index) so the caller can add it once both tables exist.
     */
    private fun orderByForeignKeys(tables: Map<String, TableSchema>): TableOrder {
        val byLowerName = tables.keys.associateBy { it.lowercase() }
        val visiting = mutableSetOf<String>()
        val done = mutableSetOf<String>()
        val ordered = mutableListOf<String>()
        val deferred = mutableListOf<Pair<String, Int>>()

        fun visit(name: String) {
            visiting += name
            tables.getValue(name).foreignKeys.forEachIndexed { index, fk ->
                val target = byLowerName[fk.referencedTable.lowercase()] ?: return@forEachIndexed
                when {
                    target == name || target in done -> Unit
                    target in visiting -> deferred += name to index
                    else -> visit(target)
                }
            }
            visiting -= name
            done += name
            ordered += name
        }

        tables.keys.sorted().forEach { if (it !in done) visit(it) }
        return TableOrder(ordered, deferred)
    }

    private companion object {
        val BARE_IDENTIFIER = Regex("""[A-Za-z_][A-Za-z0-9_$]*""")
        val LINE_BREAKS = Regex("""[\r\n]+""")

        // Reserved in PostgreSQL and in standard SQL: a table or column can only carry
        // one of these names if its definition quoted it, so quoting it back is exact.
        val RESERVED_WORDS = setOf(
            "ALL", "ANALYSE", "ANALYZE", "AND", "ANY", "ARRAY", "AS", "ASC", "ASYMMETRIC", "AUTHORIZATION",
            "BINARY", "BOTH", "CASE", "CAST", "CHECK", "COLLATE", "COLLATION", "COLUMN", "CONCURRENTLY",
            "CONSTRAINT", "CREATE", "CROSS", "CURRENT_CATALOG", "CURRENT_DATE", "CURRENT_ROLE",
            "CURRENT_SCHEMA", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "DEFAULT", "DEFERRABLE",
            "DESC", "DISTINCT", "DO", "ELSE", "END", "EXCEPT", "FALSE", "FETCH", "FOR", "FOREIGN", "FREEZE",
            "FROM", "FULL", "GRANT", "GROUP", "HAVING", "ILIKE", "IN", "INITIALLY", "INNER", "INTERSECT",
            "INTO", "IS", "ISNULL", "JOIN", "LATERAL", "LEADING", "LEFT", "LIKE", "LIMIT", "LOCALTIME",
            "LOCALTIMESTAMP", "NATURAL", "NOT", "NOTNULL", "NULL", "OFFSET", "ON", "ONLY", "OR", "ORDER",
            "OUTER", "OVERLAPS", "PLACING", "PRIMARY", "REFERENCES", "RETURNING", "RIGHT", "SELECT",
            "SESSION_USER", "SIMILAR", "SOME", "SYMMETRIC", "TABLE", "TABLESAMPLE", "THEN", "TO", "TRAILING",
            "TRUE", "UNION", "UNIQUE", "USER", "USING", "VARIADIC", "VERBOSE", "WHEN", "WHERE", "WINDOW", "WITH"
        )

        // Further words MySQL or SQLite reserve. Quoting never changes what a name means
        // there, so this list can afford to be generous.
        val LENIENT_DIALECT_RESERVED_WORDS = setOf(
            "ADD", "ALTER", "BETWEEN", "BY", "CALL", "CHANGE", "CONDITION", "CONVERT", "CUBE", "CURSOR",
            "DATABASE", "DELETE", "DESCRIBE", "DIV", "DROP", "EXISTS", "EXPLAIN", "FUNCTION", "GROUPS",
            "IF", "INDEX", "INDEXED", "INSERT", "INTERVAL", "KEY", "KEYS", "KILL", "LINES", "LOAD", "LOCK",
            "LOOP", "MATCH", "MOD", "OF", "OPTION", "OUT", "OVER", "PARTITION", "RANGE", "RANK", "READ",
            "RECURSIVE", "REGEXP", "RELEASE", "RENAME", "REPLACE", "REQUIRE", "RETURN", "ROW", "ROWS",
            "SCHEMA", "SET", "SHOW", "SIGNAL", "SQL", "SSL", "SYSTEM", "TRANSACTION", "TRIGGER", "UNLOCK",
            "UPDATE", "USAGE", "USE", "VALUES", "WHILE", "WRITE", "XOR"
        )
    }
}
