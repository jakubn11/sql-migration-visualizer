package dev.jakub.sqlmigrationvisualizer.parser

import dev.jakub.sqlmigrationvisualizer.analyzer.SchemaChangeRiskAnalyzer
import dev.jakub.sqlmigrationvisualizer.model.*
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import java.util.TreeMap
import java.util.TreeSet

/**
 * Lightweight SQL parser for common SQL DDL statements.
 * Handles CREATE TABLE, ALTER TABLE, and DROP TABLE to reconstruct
 * schema state across common SQLite, PostgreSQL, and MySQL-style migrations.
 */
class SqlParser {

    companion object {
        private const val OPTIONAL_ONLY = """(?:ONLY\s+)?"""
        private const val IDENTIFIER_SEGMENT = """[`"\[]?[A-Za-z_][\w$]*[`"\]]?"""
        private const val QUALIFIED_IDENTIFIER = """($IDENTIFIER_SEGMENT(?:\s*\.\s*$IDENTIFIER_SEGMENT)*)"""

        // CREATE TABLE patterns
        private val CREATE_TABLE_PATTERN = Regex(
            """CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?$QUALIFIED_IDENTIFIER\s*\((.+)\)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        // ALTER TABLE patterns
        private val ALTER_TABLE_HEAD_PATTERN = Regex(
            """^ALTER\s+TABLE\s+(?:IF\s+EXISTS\s+)?$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_ADD_COLUMN_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ADD\s+(COLUMN\s+)?(IF\s+NOT\s+EXISTS\s+)?(.+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        // What `ADD`, or a line of `CREATE TABLE`, introduces when it isn't a column: a
        // constraint, or a MySQL index. The keywords end at a word boundary, so columns
        // called `checksum` or `unique_id` stay columns. `KEY` only counts before a name
        // and a bracket, so a column called `key` still parses — and `key varchar(10)`
        // differs from `KEY idx(col)` by what the bracket opens with.
        // An index's bracket opens on a column or an expression, a type's on a size: `key varchar (255)`
        // is a column named key (it read as an index, and the column disappeared).
        private val NON_COLUMN_DEFINITION_PATTERN = Regex(
            """^(?:CONSTRAINT|UNIQUE|CHECK)\b|^EXCLUDE\s*(?:USING\b|\()|^(?:FULLTEXT|SPATIAL)\s+(?:INDEX|KEY)\b|^(?:INDEX|KEY)\s*(?:$IDENTIFIER_SEGMENT\s+)?(?:USING\s+\w+\s+)?\((?=\s*[`"\[A-Za-z_(])(?!\s*MAX\s*\))|^(?:INDEX|KEY)\s+$IDENTIFIER_SEGMENT\s*\((?!\s*MAX\s*\))\s*[`"\[A-Za-z_]""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_RENAME_TABLE_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+RENAME\s+TO\s+$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_RENAME_COLUMN_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+RENAME\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+TO\s+$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_DROP_COLUMN_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+DROP\s+(COLUMN\s+)?(?:IF\s+EXISTS\s+)?$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_ALTER_COLUMN_TYPE_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ALTER\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+(?:TYPE|SET\s+DATA\s+TYPE)\s+(.+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_SET_NOT_NULL_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ALTER\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+SET\s+NOT\s+NULL""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_DROP_NOT_NULL_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ALTER\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+DROP\s+NOT\s+NULL""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_SET_DEFAULT_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ALTER\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+SET\s+DEFAULT\s+(.+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_DROP_DEFAULT_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ALTER\s+COLUMN\s+$QUALIFIED_IDENTIFIER\s+DROP\s+DEFAULT""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_MODIFY_COLUMN_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+MODIFY\s+(?:COLUMN\s+)?(.+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_CHANGE_COLUMN_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+CHANGE\s+(?:COLUMN\s+)?$QUALIFIED_IDENTIFIER\s+(.+)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_ADD_FOREIGN_KEY_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ADD\s+(?:CONSTRAINT\s+$QUALIFIED_IDENTIFIER\s+)?FOREIGN\s+KEY\s*\(([^)]+)\)\s*REFERENCES\s+$QUALIFIED_IDENTIFIER(?:\s*\(([^)]+)\))?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_ADD_PRIMARY_KEY_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+ADD\s+(?:CONSTRAINT\s+$QUALIFIED_IDENTIFIER\s+)?PRIMARY\s+KEY\s*\(([^)]+)\)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val ALTER_DROP_FOREIGN_KEY_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+DROP\s+FOREIGN\s+KEY\s+(?:IF\s+EXISTS\s+)?$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_DROP_CONSTRAINT_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+DROP\s+CONSTRAINT\s+(?:IF\s+EXISTS\s+)?$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_DROP_PRIMARY_KEY_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+DROP\s+PRIMARY\s+KEY""",
            RegexOption.IGNORE_CASE
        )

        // DROP TABLE pattern: one table or a comma-separated list of them
        private val DROP_TABLE_PATTERN = Regex(
            """^DROP\s+TABLE\s+(?:IF\s+EXISTS\s+)?(.+)$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        // Schema statements the model has no place for (indexes, views, types, triggers,
        // MySQL's RENAME TABLE, …). DML, PRAGMA and transaction control aren't schema changes.
        private val SCHEMA_STATEMENT_PATTERN = Regex("""^(?:CREATE|ALTER|DROP|RENAME)\b""", RegexOption.IGNORE_CASE)
        private val MODELED_STATEMENT_PATTERN = Regex("""^(?:CREATE\s+TABLE|ALTER\s+TABLE|DROP\s+TABLE)\b""", RegexOption.IGNORE_CASE)
        // Neither schema nor data: transaction control, session settings and maintenance.
        private val SESSION_STATEMENT_PATTERN = Regex(
            """^(?:BEGIN|START|COMMIT|END|ROLLBACK|ABORT|SAVEPOINT|RELEASE|SET|RESET|PRAGMA|USE|GO|LOCK|UNLOCK|VACUUM|ANALYZE)\b""",
            RegexOption.IGNORE_CASE
        )
        private const val UNMODELED_STATEMENT_MAX_LENGTH = 80

        private val LEADING_TABLE_NAME_PATTERN = Regex("""^\s*$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER""", RegexOption.IGNORE_CASE)
        // Words `DROP` can be followed by in MySQL that name something other than a column.
        private val DROPPED_NON_COLUMNS = setOf("INDEX", "KEY", "CHECK", "PARTITION")

        // Column definition pattern for parsing inside CREATE TABLE / ALTER TABLE
        private val COLUMN_DEF_PATTERN = Regex(
            """^\s*$QUALIFIED_IDENTIFIER\s+(.+)$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val COLUMN_TYPE_AND_REST_PATTERN = Regex(
            """^(.+?)(?=\s+(?:NOT\s+NULL|NULL\b|DEFAULT\b|PRIMARY\s+KEY|REFERENCES\b|UNIQUE\b|CHECK\b|CONSTRAINT\b|COLLATE\b|COMMENT\b|GENERATED\b|AUTO_INCREMENT\b|ON\s+UPDATE\b)|$)(.*)$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val DEFAULT_VALUE_PATTERN = Regex(
            """(?<!\bSET\s{1,9})\bDEFAULT\s+(.+?)(?=\s+(?:NOT\s+NULL|NULL\b|PRIMARY\s+KEY|REFERENCES\b|UNIQUE\b|CHECK\b|CONSTRAINT\b|COLLATE\b|COMMENT\b|GENERATED\b|AUTO_INCREMENT\b|ON\s+UPDATE\b)|$)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val INLINE_REFERENCES_PATTERN = Regex(
            """REFERENCES\s+$QUALIFIED_IDENTIFIER(?:\s*\(([^)]+)\))?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        // Foreign key constraint pattern
        private val FOREIGN_KEY_PATTERN = Regex(
            """(?:CONSTRAINT\s+$QUALIFIED_IDENTIFIER\s+)?FOREIGN\s+KEY\s*\(([^)]+)\)\s*REFERENCES\s+$QUALIFIED_IDENTIFIER(?:\s*\(([^)]+)\))?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        // Primary key constraint pattern (table-level)
        private val PRIMARY_KEY_CONSTRAINT_PATTERN = Regex(
            """PRIMARY\s+KEY\s*\(([^)]+)\)""",
            RegexOption.IGNORE_CASE
        )

        // The column constraints ColumnDef and ForeignKey hold. They are matched against
        // a definition whose brackets and strings are blanked out (see maskNested), so
        // `CHECK (a IS NOT NULL)` is not taken for a NOT NULL; whatever they leave
        // uncovered is what the model doesn't keep.
        private const val OPTIONAL_CONSTRAINT_NAME = """(?:\bCONSTRAINT\s+$IDENTIFIER_SEGMENT\s+)?"""
        private val MODELED_COLUMN_CONSTRAINT_PATTERNS = listOf(
            DEFAULT_VALUE_PATTERN,
            Regex("""${OPTIONAL_CONSTRAINT_NAME}NOT\s+NULL\b""", RegexOption.IGNORE_CASE),
            Regex("""$OPTIONAL_CONSTRAINT_NAME(?<!\b(?:NOT|SET)\s{1,9})\bNULL\b""", RegexOption.IGNORE_CASE),
            Regex("""${OPTIONAL_CONSTRAINT_NAME}PRIMARY\s+KEY\b(?:\s+(?:ASC|DESC)\b)?""", RegexOption.IGNORE_CASE),
            Regex("""${OPTIONAL_CONSTRAINT_NAME}REFERENCES\s+$QUALIFIED_IDENTIFIER(?:\s*\(\s*\))?""", RegexOption.IGNORE_CASE)
        )
        // The name a table-level constraint or index line goes by, for DROP CONSTRAINT / DROP INDEX.
        private val UNMODELED_CONSTRAINT_NAME_PATTERN = Regex(
            """^(?:CONSTRAINT\s+($IDENTIFIER_SEGMENT)|(?:(?:UNIQUE|FULLTEXT|SPATIAL)\s+)?(?:INDEX|KEY)\s+($IDENTIFIER_SEGMENT)\s*(?:USING\b|\())""",
            RegexOption.IGNORE_CASE
        )
        private val ALTER_DROP_NAMED_PATTERN = Regex(
            """ALTER\s+TABLE\s+$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER\s+DROP\s+(?:INDEX|KEY|CHECK)\s+(?:IF\s+EXISTS\s+)?($IDENTIFIER_SEGMENT)""",
            RegexOption.IGNORE_CASE
        )
        private val WHITESPACE_PATTERN = Regex("""\s+""")
        private val CONSTRAINT_REFERENCES_PATTERN = Regex("""\bREFERENCES\b""", RegexOption.IGNORE_CASE)
        private val STRING_LITERAL_PATTERN = Regex("""'(?:[^']|'')*'""")
        // A quoted name (its inside), or a bare word that isn't a function call.
        private val CONSTRAINT_IDENTIFIER_PATTERN = Regex("""[`"\[]([^`"\]]+)[`"\]]|(?<![\w$.])([A-Za-z_][\w$]*)(?![\w$]|\s*\()""")
    }

    /**
     * Build a list of SchemaVersions by parsing baseline schema statements
     * plus sequential versioned migration files.
     */
    fun buildSchemaTimeline(
        baselineStatements: List<String>,
        migrations: List<MigrationFile>
    ): List<SchemaVersion> {
        val versions = mutableListOf<SchemaVersion>()
        // Unquoted SQL identifiers are case-insensitive, so `ALTER TABLE Users` has to
        // resolve against a table created as `users` — with a plain map the statement
        // silently no-ops and the column never appears. The first spelling seen stays
        // as the key; every view sorts table names before rendering, so order is moot.
        val currentSchema: MutableMap<String, TableSchema> =
            TreeMap { left, right -> left.compareTo(right, ignoreCase = true) }

        // Version 0: baseline from schema files
        for (stmt in baselineStatements) {
            applyStatement(stmt, currentSchema)
        }
        versions.add(
            SchemaVersion(
                version = MigrationVersion.ZERO,
                tables = currentSchema.toMap(),
                migrationFile = null,
                changesSummary = ChangesSummary(
                    tablesAdded = currentSchema.keys.toList(),
                    totalStatements = baselineStatements.size
                )
            )
        )

        // Apply each migration sequentially
        for (migration in migrations) {
            val previousVersion = versions.last()
            val prevTables = currentSchema.keys.toSet()
            val prevColumns = currentSchema.mapValues { it.value.columns.map { c -> c.name }.toSet() }
            val prevColumnDefs = currentSchema.mapValues { entry ->
                entry.value.columns.associateBy { it.name }
            }

            val renameTracker = RenameTracker()
            for (stmt in migration.statements) {
                applyStatement(stmt, currentSchema, renameTracker)
            }

            val newTables = currentSchema.keys.toSet()
            val tablesAdded = (newTables - prevTables).toList()
            val tablesRemoved = (prevTables - newTables).toList()

            val columnsAdded = mutableMapOf<String, List<String>>()
            val columnsRemoved = mutableMapOf<String, List<String>>()
            val removedColumnDefs = mutableMapOf<String, List<ColumnDef>>()
            val tablesModified = mutableListOf<String>()

            for (tableName in newTables.intersect(prevTables)) {
                val oldCols = prevColumns[tableName] ?: emptySet()
                val newCols = currentSchema[tableName]?.columns?.map { it.name }?.toSet() ?: emptySet()
                val added = (newCols - oldCols).toList()
                val removed = (oldCols - newCols).toList()
                if (added.isNotEmpty()) columnsAdded[tableName] = added
                if (removed.isNotEmpty()) {
                    columnsRemoved[tableName] = removed
                    removedColumnDefs[tableName] = removed.mapNotNull { prevColumnDefs[tableName]?.get(it) }
                }
                if (added.isNotEmpty() || removed.isNotEmpty()) tablesModified.add(tableName)
            }

            val currentSnapshot = currentSchema.toMap()
            val nextVersion = SchemaVersion(
                version = migration.version,
                tables = currentSnapshot,
                migrationFile = migration
            )
            val renames = renameTracker.resolve(previousVersion.tables, currentSnapshot)
            val risk = SchemaChangeRiskAnalyzer.analyze(previousVersion, nextVersion, renames)

            versions.add(
                nextVersion.copy(
                    changesSummary = ChangesSummary(
                        tablesAdded = tablesAdded,
                        tablesRemoved = tablesRemoved,
                        tablesModified = tablesModified,
                        columnsAdded = columnsAdded,
                        columnsRemoved = columnsRemoved,
                        removedColumnDefs = removedColumnDefs,
                        totalStatements = migration.statements.size,
                        risk = risk,
                        renames = renames,
                        unmodeledStatements = migration.statements.mapNotNull(::unmodeledStatementSummary),
                        dataStatements = migration.statements.mapNotNull(::dataStatementSummary)
                    ),
                    risk = risk
                )
            )
        }

        return versions
    }

    /**
     * Apply a single SQL DDL statement to the current schema state.
     *
     * `ALTER TABLE t ADD a …, DROP b` does several things in one statement, and every
     * ALTER pattern below reads one action straight after the table name — so the actions
     * are applied one by one, each as an `ALTER TABLE t <action>` of its own. That also
     * takes Postgres' `ALTER TABLE IF EXISTS t` apart, whose `IF` would otherwise be read
     * as the table.
     */
    private fun applyStatement(
        statement: String,
        schema: MutableMap<String, TableSchema>,
        renames: RenameTracker? = null
    ) {
        val trimmed = statement.trim()
        val head = ALTER_TABLE_HEAD_PATTERN.find(trimmed)
        if (head == null) {
            applySingleAction(trimmed, schema, renames)
            return
        }
        val table = head.groupValues[1]
        splitByTopLevelComma(trimmed.substring(head.range.last + 1))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { action -> applySingleAction("ALTER TABLE $table $action", schema, renames) }
    }

    private fun applySingleAction(
        trimmed: String,
        schema: MutableMap<String, TableSchema>,
        renames: RenameTracker?
    ) {
        // Try CREATE TABLE
        CREATE_TABLE_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val body = match.groupValues[2]
            val table = parseCreateTableBody(tableName, body)
            schema[tableName] = table
            renames?.tableReplaced(tableName)
            return
        }

        ALTER_ADD_FOREIGN_KEY_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val existing = schema[tableName] ?: return
            val constraintName = match.groupValues[2].takeIf { it.isNotBlank() }?.let(::normalizeIdentifier)
            val columns = splitIdentifierList(match.groupValues[3])
            val referencedTable = normalizeIdentifier(match.groupValues[4])
            val referencedColumns = splitIdentifierList(match.groupValues.getOrElse(5) { "" })
            schema[tableName] = existing.copy(
                foreignKeys = existing.foreignKeys + ForeignKey(columns, referencedTable, referencedColumns, constraintName),
                unmodeledConstraints = existing.unmodeledConstraints +
                    listOfNotNull(keyWithUnmodeledTail(trimmed, FOREIGN_KEY_PATTERN.find(trimmed)))
            )
            return
        }

        ALTER_ADD_PRIMARY_KEY_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val existing = schema[tableName] ?: return
            val primaryKey = splitIdentifierList(match.groupValues[3])
            schema[tableName] = existing.copy(
                primaryKey = primaryKey,
                columns = existing.columns.map { column ->
                    column.copy(isPrimaryKey = primaryKey.any { key -> key.equals(column.name, ignoreCase = true) })
                }
            )
            return
        }

        ALTER_DROP_FOREIGN_KEY_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val constraintName = normalizeIdentifier(match.groupValues[2])
            removeForeignKeyByConstraintName(schema, tableName, constraintName)
            removeUnmodeledConstraint(schema, tableName, constraintName)
            return
        }

        ALTER_DROP_CONSTRAINT_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val constraintName = normalizeIdentifier(match.groupValues[2])
            if (!removeForeignKeyByConstraintName(schema, tableName, constraintName)) {
                dropPrimaryKeyIfMatchingConstraint(schema, tableName, constraintName)
            }
            removeUnmodeledConstraint(schema, tableName, constraintName)
            return
        }

        ALTER_DROP_PRIMARY_KEY_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            dropPrimaryKey(schema, tableName)
            return
        }

        // Try ALTER TABLE ADD COLUMN
        ALTER_ADD_COLUMN_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val existing = schema[tableName] ?: return
            val definition = match.groupValues[4].trim()
            if (match.groupValues[2].isEmpty() && NON_COLUMN_DEFINITION_PATTERN.containsMatchIn(definition)) {
                schema[tableName] = existing.copy(unmodeledConstraints = existing.unmodeledConstraints + oneLine(definition))
                return
            }
            val newColumn = parseColumnDefinition(definition) ?: return
            val ifNotExists = match.groupValues[3].isNotEmpty()
            if (ifNotExists && existing.columns.any { it.name.equals(newColumn.name, ignoreCase = true) }) return
            val inlineForeignKey = extractInlineForeignKey(newColumn.name, definition)
            schema[tableName] = existing.copy(
                columns = existing.columns + newColumn,
                foreignKeys = if (inlineForeignKey != null) existing.foreignKeys + inlineForeignKey else existing.foreignKeys
            )
            return
        }

        // Try ALTER TABLE RENAME COLUMN (before RENAME TABLE check to avoid conflicts)
        ALTER_RENAME_COLUMN_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val oldName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val newName = normalizeIdentifier(match.groupValues[3]).substringAfterLast('.')
            if (renameColumn(schema, tableName, oldName, newName)) {
                renames?.columnRenamed(tableName, oldName, newName)
            }
            return
        }

        ALTER_DROP_COLUMN_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val target = match.groupValues[3]
            if (match.groupValues[2].isEmpty() && target.uppercase() in DROPPED_NON_COLUMNS) {
                ALTER_DROP_NAMED_PATTERN.find(trimmed)?.let { named ->
                    removeUnmodeledConstraint(schema, tableName, normalizeIdentifier(named.groupValues[2]))
                }
                return
            }
            val columnName = normalizeIdentifier(target).substringAfterLast('.')
            dropColumn(schema, tableName, columnName)
            renames?.columnDropped(tableName, columnName)
            return
        }

        ALTER_ALTER_COLUMN_TYPE_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val columnName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val newType = cleanType(match.groupValues[3])
            val existing = schema[tableName] ?: return
            schema[tableName] = existing.copy(
                columns = existing.columns.map { col ->
                    if (col.name.equals(columnName, ignoreCase = true)) col.copy(type = newType) else col
                }
            )
            return
        }

        ALTER_SET_NOT_NULL_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val columnName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val existing = schema[tableName] ?: return
            schema[tableName] = existing.copy(
                columns = existing.columns.map { col ->
                    if (col.name.equals(columnName, ignoreCase = true)) col.copy(nullable = false) else col
                }
            )
            return
        }

        ALTER_DROP_NOT_NULL_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val columnName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val existing = schema[tableName] ?: return
            schema[tableName] = existing.copy(
                columns = existing.columns.map { col ->
                    if (col.name.equals(columnName, ignoreCase = true)) col.copy(nullable = true) else col
                }
            )
            return
        }

        ALTER_SET_DEFAULT_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val columnName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val defaultValue = match.groupValues[3].trim().removeSuffix(";")
            val existing = schema[tableName] ?: return
            schema[tableName] = existing.copy(
                columns = existing.columns.map { col ->
                    if (col.name.equals(columnName, ignoreCase = true)) col.copy(defaultValue = defaultValue) else col
                }
            )
            return
        }

        ALTER_DROP_DEFAULT_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val columnName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val existing = schema[tableName] ?: return
            schema[tableName] = existing.copy(
                columns = existing.columns.map { col ->
                    if (col.name.equals(columnName, ignoreCase = true)) col.copy(defaultValue = null) else col
                }
            )
            return
        }

        ALTER_MODIFY_COLUMN_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val definition = match.groupValues[2].trim()
            val updatedColumn = parseColumnDefinition(definition) ?: return
            val inlineForeignKey = extractInlineForeignKey(updatedColumn.name, definition)
            replaceColumn(schema, tableName, updatedColumn.name, updatedColumn, inlineForeignKey)
            return
        }

        ALTER_CHANGE_COLUMN_PATTERN.find(trimmed)?.let { match ->
            val tableName = normalizeIdentifier(match.groupValues[1])
            val oldName = normalizeIdentifier(match.groupValues[2]).substringAfterLast('.')
            val definition = match.groupValues[3].trim()
            val updatedColumn = parseColumnDefinition(definition) ?: return
            val inlineForeignKey = extractInlineForeignKey(updatedColumn.name, definition)
            if (renameColumn(schema, tableName, oldName, updatedColumn.name, updatedColumn, inlineForeignKey)) {
                renames?.columnRenamed(tableName, oldName, updatedColumn.name)
            }
            return
        }

        // Try ALTER TABLE RENAME TO
        ALTER_RENAME_TABLE_PATTERN.find(trimmed)?.let { match ->
            val oldName = normalizeIdentifier(match.groupValues[1])
            val newName = normalizeIdentifier(match.groupValues[2])

            val existing = schema.remove(oldName) ?: return
            schema[newName] = existing.copy(name = newName)
            updateReferencedTableName(schema, oldName, newName)
            renames?.tableRenamed(oldName, newName)
            return
        }

        // Try DROP TABLE
        DROP_TABLE_PATTERN.find(trimmed)?.let { match ->
            for (entry in splitByTopLevelComma(match.groupValues[1])) {
                val name = LEADING_TABLE_NAME_PATTERN.find(entry)?.groupValues?.get(1) ?: continue
                val tableName = normalizeIdentifier(name)
                schema.remove(tableName)
                removeForeignKeysReferencingTable(schema, tableName)
                renames?.tableReplaced(tableName)
            }
            return
        }
    }

    /**
     * Parse the body of a CREATE TABLE statement into a TableSchema.
     */
    private fun parseCreateTableBody(tableName: String, body: String): TableSchema {
        val columns = mutableListOf<ColumnDef>()
        val foreignKeys = mutableListOf<ForeignKey>()
        val primaryKeyColumns = mutableListOf<String>()
        val unmodeledConstraints = mutableListOf<String>()

        // Split by commas but respect parentheses
        val parts = splitByTopLevelComma(body)

        for (part in parts) {
            val trimmedPart = part.trim()

            val pkMatch = PRIMARY_KEY_CONSTRAINT_PATTERN.find(trimmedPart)
            val fkMatch = FOREIGN_KEY_PATTERN.find(trimmedPart)

            if (pkMatch != null) {
                // Table-level PRIMARY KEY constraint
                primaryKeyColumns.addAll(splitIdentifierList(pkMatch.groupValues[1]))
                // Its name, or what follows the column list (`ON CONFLICT …`), is not kept.
                if (pkMatch.range != trimmedPart.indices) unmodeledConstraints.add(oneLine(trimmedPart))
            } else if (fkMatch != null) {
                // FOREIGN KEY constraint
                val constraintName = fkMatch.groupValues[1].takeIf { it.isNotBlank() }?.let(::normalizeIdentifier)
                val fkColumns = splitIdentifierList(fkMatch.groupValues[2])
                val refTable = normalizeIdentifier(fkMatch.groupValues[3])
                val refColumns = splitIdentifierList(fkMatch.groupValues.getOrElse(4) { "" })
                foreignKeys.add(ForeignKey(fkColumns, refTable, refColumns, constraintName))
                keyWithUnmodeledTail(trimmedPart, fkMatch)?.let(unmodeledConstraints::add)
            } else if (NON_COLUMN_DEFINITION_PATTERN.containsMatchIn(trimmedPart)) {
                unmodeledConstraints.add(oneLine(trimmedPart))
            } else {
                // Parse as column definition
                parseColumnDefinition(trimmedPart)?.let { column ->
                    columns.add(column)
                    if (column.isPrimaryKey) {
                        primaryKeyColumns.add(column.name)
                    }
                    extractInlineForeignKey(column.name, trimmedPart)?.let(foreignKeys::add)
                }
            }
        }

        return TableSchema(
            name = tableName,
            columns = columns,
            primaryKey = primaryKeyColumns,
            foreignKeys = foreignKeys,
            unmodeledConstraints = unmodeledConstraints
        )
    }

    /** The whole PRIMARY KEY / FOREIGN KEY definition, when more follows the part the model keeps. */
    private fun keyWithUnmodeledTail(definition: String, key: MatchResult?): String? {
        if (key == null || definition.substring(key.range.last + 1).isBlank()) return null
        return oneLine(definition.substring(key.range.first))
    }

    private fun unmodeledColumnConstraints(constraints: String): String? {
        val masked = maskNested(constraints)
        val modeled = MODELED_COLUMN_CONSTRAINT_PATTERNS.flatMap { pattern -> pattern.findAll(masked).map { it.range } }
        val unmodeled = constraints.mapIndexed { index, char -> if (modeled.any { index in it }) ' ' else char }
        return oneLine(unmodeled.joinToString("")).takeIf { it.isNotEmpty() }
    }

    /** [text] with whatever stands inside brackets or 'strings' blanked out, position for position. */
    private fun maskNested(text: String): String {
        val masked = StringBuilder(text.length)
        var depth = 0
        var inString = false
        for (char in text) {
            val visible = when {
                inString -> {
                    if (char == '\'') inString = false
                    !inString && depth == 0
                }
                char == '\'' -> {
                    inString = true
                    depth == 0
                }
                char == '(' -> depth++ == 0
                char == ')' -> {
                    if (depth > 0) depth--
                    depth == 0
                }
                else -> depth == 0
            }
            masked.append(if (visible) char else ' ')
        }
        return masked.toString()
    }

    private fun oneLine(text: String): String = text.replace(WHITESPACE_PATTERN, " ").trim()

    /** The statement on one line, cut to a readable length, when it changes schema the model doesn't hold. */
    private fun unmodeledStatementSummary(statement: String): String? {
        val line = oneLine(statement)
        if (!SCHEMA_STATEMENT_PATTERN.containsMatchIn(line) || MODELED_STATEMENT_PATTERN.containsMatchIn(line)) return null
        return shortened(line)
    }

    private fun dataStatementSummary(statement: String): String? {
        val line = oneLine(statement)
        if (line.isEmpty() || SCHEMA_STATEMENT_PATTERN.containsMatchIn(line) || SESSION_STATEMENT_PATTERN.containsMatchIn(line)) return null
        return shortened(line)
    }

    private fun shortened(line: String): String =
        if (line.length <= UNMODELED_STATEMENT_MAX_LENGTH) line
        else line.take(UNMODELED_STATEMENT_MAX_LENGTH - 1).trimEnd() + "…"

    private fun removeUnmodeledConstraint(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        constraintName: String
    ) {
        val existing = schema[tableName] ?: return
        val kept = existing.unmodeledConstraints.filterNot { definition ->
            val match = UNMODELED_CONSTRAINT_NAME_PATTERN.find(definition) ?: return@filterNot false
            val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
            normalizeIdentifier(name).equals(constraintName, ignoreCase = true)
        }
        if (kept.size != existing.unmodeledConstraints.size) {
            schema[tableName] = existing.copy(unmodeledConstraints = kept)
        }
    }

    /**
     * Splits a string by commas, respecting nested parentheses.
     */
    private fun splitByTopLevelComma(input: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        // A comma inside 'text', "an identifier" or `one` doesn't separate anything:
        // `DEFAULT 'a, b'` is one column. A doubled quote toggles twice, so it stays inside.
        var quote: Char? = null

        for (char in input) {
            when {
                quote != null -> {
                    if (char == quote) quote = null
                    current.append(char)
                }
                char == '\'' || char == '"' || char == '`' -> {
                    quote = char
                    current.append(char)
                }
                char == '(' -> {
                    depth++
                    current.append(char)
                }
                char == ')' -> {
                    depth--
                    current.append(char)
                }
                char == ',' && depth == 0 -> {
                    parts.add(current.toString())
                    current.clear()
                }
                else -> current.append(char)
            }
        }

        if (current.isNotBlank()) {
            parts.add(current.toString())
        }

        return parts
    }

    private fun parseColumnDefinition(definition: String): ColumnDef? {
        val match = COLUMN_DEF_PATTERN.find(definition) ?: return null
        val columnName = normalizeIdentifier(match.groupValues[1]).substringAfterLast('.')
        val typeAndRest = match.groupValues[2].trim()
        val typeMatch = COLUMN_TYPE_AND_REST_PATTERN.find(typeAndRest) ?: return null
        val columnType = cleanType(typeMatch.groupValues[1])
        val rest = typeMatch.groupValues.getOrElse(2) { "" }.trim()

        val isPrimary = rest.contains("PRIMARY KEY", ignoreCase = true)
        val isNotNull = rest.contains("NOT NULL", ignoreCase = true) || isPrimary
        val defaultValue = DEFAULT_VALUE_PATTERN.find(rest)?.groupValues?.get(1)?.trim()

        return ColumnDef(
            name = columnName,
            type = columnType,
            nullable = !isNotNull,
            defaultValue = defaultValue,
            isPrimaryKey = isPrimary,
            unmodeledConstraints = unmodeledColumnConstraints(rest)
        )
    }

    private fun replaceColumn(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        columnName: String,
        updatedColumn: ColumnDef,
        inlineForeignKey: ForeignKey? = null
    ) {
        val existing = schema[tableName] ?: return
        val originalColumn = existing.columns.firstOrNull { it.name.equals(columnName, ignoreCase = true) } ?: return
        val mergedColumn = updatedColumn.copy(isPrimaryKey = updatedColumn.isPrimaryKey || originalColumn.isPrimaryKey)
        val updatedColumns = existing.columns.map { column ->
            if (column.name.equals(columnName, ignoreCase = true)) mergedColumn else column
        }
        schema[tableName] = existing.copy(
            columns = updatedColumns,
            primaryKey = mergePrimaryKeyMembership(existing.primaryKey, originalColumn.name, mergedColumn.name, mergedColumn.isPrimaryKey),
            foreignKeys = updateColumnForeignKeys(existing, originalColumn.name, mergedColumn.name, inlineForeignKey)
        )
        if (!originalColumn.name.equals(mergedColumn.name, ignoreCase = true)) {
            updateReferencedColumnName(schema, tableName, originalColumn.name, mergedColumn.name)
            renameInConstraints(schema, tableName, originalColumn.name, mergedColumn.name)
        }
    }

    private fun renameColumn(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        oldName: String,
        newName: String,
        replacement: ColumnDef? = null,
        inlineForeignKey: ForeignKey? = null
    ): Boolean {
        val existing = schema[tableName] ?: return false
        val originalColumn = existing.columns.firstOrNull { it.name.equals(oldName, ignoreCase = true) } ?: return false
        val renamedColumn = replacement?.copy(isPrimaryKey = replacement.isPrimaryKey || originalColumn.isPrimaryKey)
            ?: originalColumn.copy(name = newName)
        val updatedColumns = existing.columns.map { column ->
            if (column.name.equals(oldName, ignoreCase = true)) renamedColumn else column
        }
        schema[tableName] = existing.copy(
            columns = updatedColumns,
            primaryKey = mergePrimaryKeyMembership(existing.primaryKey, oldName, renamedColumn.name, renamedColumn.isPrimaryKey),
            foreignKeys = updateColumnForeignKeys(existing, oldName, renamedColumn.name, inlineForeignKey)
        )
        updateReferencedColumnName(schema, tableName, oldName, renamedColumn.name)
        renameInConstraints(schema, tableName, oldName, renamedColumn.name)
        return true
    }

    private fun dropColumn(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        columnName: String
    ) {
        val existing = schema[tableName] ?: return
        schema[tableName] = existing.copy(
            columns = existing.columns.filterNot { it.name.equals(columnName, ignoreCase = true) },
            primaryKey = existing.primaryKey.filterNot { it.equals(columnName, ignoreCase = true) },
            foreignKeys = existing.foreignKeys.filterNot { foreignKey ->
                foreignKey.columns.any { it.equals(columnName, ignoreCase = true) } ||
                    (foreignKey.referencedTable.equals(tableName, ignoreCase = true) &&
                        foreignKey.referencedColumns.any { it.equals(columnName, ignoreCase = true) })
            }
        )
        removeForeignKeysReferencingColumn(schema, tableName, columnName)
        schema[tableName]?.let { table ->
            val kept = table.unmodeledConstraints.filterNot { constraintNamesColumn(it, columnName) }
            if (kept.size != table.unmodeledConstraints.size) schema[tableName] = table.copy(unmodeledConstraints = kept)
        }
    }

    /**
     * Whether a table-level constraint or index line uses [columnName]: an identifier in its brackets,
     * before any REFERENCES (the other table's columns) and outside string literals. Not its name:
     * `CONSTRAINT email UNIQUE (login)` doesn't use a column email.
     */
    private fun constraintNamesColumn(definition: String, columnName: String): Boolean {
        var found = false
        forEachConstraintColumn(definition) { _, name -> if (name.equals(columnName, ignoreCase = true)) found = true }
        return found
    }

    private fun renameInConstraints(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        oldName: String,
        newName: String
    ) {
        val table = schema[tableName] ?: return
        val renamed = table.unmodeledConstraints.map { definition ->
            val hits = mutableListOf<IntRange>()
            forEachConstraintColumn(definition) { range, name -> if (name.equals(oldName, ignoreCase = true)) hits += range }
            hits.asReversed().fold(definition) { text, range -> text.replaceRange(range, newName) }
        }
        if (renamed != table.unmodeledConstraints) schema[tableName] = table.copy(unmodeledConstraints = renamed)
    }

    private fun forEachConstraintColumn(definition: String, action: (IntRange, String) -> Unit) {
        val start = definition.indexOf('(').takeIf { it >= 0 } ?: return
        val end = CONSTRAINT_REFERENCES_PATTERN.find(definition, start)?.range?.first ?: definition.length
        val masked = definition.substring(0, end).replace(STRING_LITERAL_PATTERN) { " ".repeat(it.value.length) }
        CONSTRAINT_IDENTIFIER_PATTERN.findAll(masked, start).forEach { match ->
            val group = match.groups[1] ?: match.groups[2] ?: return@forEach
            action(group.range, group.value)
        }
    }

    private fun extractInlineForeignKey(columnName: String, definition: String): ForeignKey? {
        val match = INLINE_REFERENCES_PATTERN.find(definition) ?: return null
        return ForeignKey(
            columns = listOf(columnName),
            referencedTable = normalizeIdentifier(match.groupValues[1]),
            referencedColumns = splitIdentifierList(match.groupValues.getOrElse(2) { "" })
        )
    }

    private fun splitIdentifierList(input: String): List<String> =
        input.split(",")
            .map { normalizeIdentifier(it) }
            .filter { it.isNotBlank() }

    private fun mergePrimaryKeyMembership(
        currentPrimaryKey: List<String>,
        oldName: String,
        newName: String,
        isPrimaryKey: Boolean
    ): List<String> {
        val renamed = currentPrimaryKey.map { key ->
            if (key.equals(oldName, ignoreCase = true)) newName else key
        }
        val updated = if (isPrimaryKey && renamed.none { it.equals(newName, ignoreCase = true) }) {
            renamed + newName
        } else {
            renamed
        }
        return updated.distinctBy { it.lowercase() }
    }

    private fun updateColumnForeignKeys(
        table: TableSchema,
        oldName: String,
        newName: String,
        inlineForeignKey: ForeignKey?
    ): List<ForeignKey> {
        val retainedForeignKeys = table.foreignKeys.mapNotNull { foreignKey ->
            val updatedColumns = foreignKey.columns.map { column ->
                if (column.equals(oldName, ignoreCase = true)) newName else column
            }
            val updatedReferencedColumns = if (foreignKey.referencedTable.equals(table.name, ignoreCase = true)) {
                foreignKey.referencedColumns.map { column ->
                    if (column.equals(oldName, ignoreCase = true)) newName else column
                }
            } else {
                foreignKey.referencedColumns
            }
            val touchesColumn = updatedColumns.any { it.equals(newName, ignoreCase = true) }
            when {
                updatedColumns.isEmpty() || updatedReferencedColumns.isEmpty() -> null
                inlineForeignKey != null && touchesColumn -> null
                else -> foreignKey.copy(columns = updatedColumns, referencedColumns = updatedReferencedColumns)
            }
        }
        return if (inlineForeignKey != null) retainedForeignKeys + inlineForeignKey else retainedForeignKeys
    }

    private fun updateReferencedTableName(
        schema: MutableMap<String, TableSchema>,
        oldTableName: String,
        newTableName: String
    ) {
        schema.replaceAll { _, table ->
            table.copy(
                foreignKeys = table.foreignKeys.map { foreignKey ->
                    if (foreignKey.referencedTable.equals(oldTableName, ignoreCase = true)) {
                        foreignKey.copy(referencedTable = newTableName)
                    } else {
                        foreignKey
                    }
                }
            )
        }
    }

    private fun updateReferencedColumnName(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        oldColumnName: String,
        newColumnName: String
    ) {
        schema.replaceAll { _, table ->
            table.copy(
                foreignKeys = table.foreignKeys.map { foreignKey ->
                    if (!foreignKey.referencedTable.equals(tableName, ignoreCase = true)) {
                        foreignKey
                    } else {
                        foreignKey.copy(
                            referencedColumns = foreignKey.referencedColumns.map { referencedColumn ->
                                if (referencedColumn.equals(oldColumnName, ignoreCase = true)) newColumnName else referencedColumn
                            }
                        )
                    }
                }
            )
        }
    }

    private fun removeForeignKeysReferencingTable(
        schema: MutableMap<String, TableSchema>,
        tableName: String
    ) {
        schema.replaceAll { _, table ->
            table.copy(
                foreignKeys = table.foreignKeys.filterNot { foreignKey ->
                    foreignKey.referencedTable.equals(tableName, ignoreCase = true)
                }
            )
        }
    }

    private fun removeForeignKeysReferencingColumn(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        columnName: String
    ) {
        schema.replaceAll { _, table ->
            table.copy(
                foreignKeys = table.foreignKeys.filterNot { foreignKey ->
                    foreignKey.referencedTable.equals(tableName, ignoreCase = true) &&
                        foreignKey.referencedColumns.any { it.equals(columnName, ignoreCase = true) }
                }
            )
        }
    }

    private fun removeForeignKeyByConstraintName(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        constraintName: String
    ): Boolean {
        val existing = schema[tableName] ?: return false
        val updatedForeignKeys = existing.foreignKeys.filterNot { foreignKey ->
            foreignKey.constraintName?.equals(constraintName, ignoreCase = true) == true
        }
        if (updatedForeignKeys.size == existing.foreignKeys.size) {
            return false
        }
        schema[tableName] = existing.copy(foreignKeys = updatedForeignKeys)
        return true
    }

    private fun dropPrimaryKey(
        schema: MutableMap<String, TableSchema>,
        tableName: String
    ) {
        val existing = schema[tableName] ?: return
        schema[tableName] = existing.copy(
            primaryKey = emptyList(),
            columns = existing.columns.map { column -> column.copy(isPrimaryKey = false) }
        )
    }

    private fun dropPrimaryKeyIfMatchingConstraint(
        schema: MutableMap<String, TableSchema>,
        tableName: String,
        constraintName: String
    ) {
        val normalizedConstraint = constraintName.lowercase()
        if (normalizedConstraint == "primary" || normalizedConstraint.endsWith("_pkey")) {
            dropPrimaryKey(schema, tableName)
        }
    }

    private fun normalizeIdentifier(identifier: String): String =
        identifier
            .trim()
            .split(".")
            .map { segment ->
                segment.trim()
                    .removeSurrounding("`")
                    .removeSurrounding("\"")
                    .removeSurrounding("[", "]")
            }
            .filter { it.isNotBlank() }
            .joinToString(".")

    private fun cleanType(type: String): String =
        type.trim()
            .removeSuffix(",")
            .replace(Regex("""\s+"""), " ")
            .uppercase()

    /**
     * Follows RENAME statements through one migration, so a rename isn't read as the
     * old name dropped and a new one added. Names are tracked back to what they were
     * before the migration: `a → b`, then `b → c`, is `a → c`.
     */
    private class RenameTracker {
        private val tableOrigins = caseInsensitiveMap<String>()
        private val columnOrigins = caseInsensitiveMap<MutableMap<String, String>>()
        // Created or dropped by this migration: whatever carries the name now holds no
        // data from before, so renames inside it are not renames of earlier columns.
        private val replacedTables = TreeSet(String.CASE_INSENSITIVE_ORDER)

        fun tableRenamed(oldName: String, newName: String) {
            if (replacedTables.remove(oldName)) {
                tableReplaced(newName)
                return
            }
            val origin = tableOrigins.remove(oldName) ?: oldName
            val columns = columnOrigins.remove(oldName)
            tableOrigins.remove(newName)
            columnOrigins.remove(newName)
            replacedTables.remove(newName)
            tableOrigins[newName] = origin
            if (columns != null) columnOrigins[newName] = columns
        }

        fun tableReplaced(tableName: String) {
            tableOrigins.remove(tableName)
            columnOrigins.remove(tableName)
            replacedTables.add(tableName)
        }

        fun columnRenamed(tableName: String, oldName: String, newName: String) {
            if (tableName in replacedTables) return
            val columns = columnOrigins.getOrPut(tableName) { caseInsensitiveMap() }
            columns[newName] = columns.remove(oldName) ?: oldName
        }

        fun columnDropped(tableName: String, columnName: String) {
            columnOrigins[tableName]?.remove(columnName)
        }

        /**
         * The renames that hold between the schema [before] the migration and the one
         * [after] it. A rename whose old name is in use again, or whose new name was
         * already taken, is left out — those stay a drop and an add.
         */
        fun resolve(before: Map<String, TableSchema>, after: Map<String, TableSchema>): SchemaRenames {
            val tables = linkedMapOf<String, String>()
            for ((currentName, originName) in tableOrigins) {
                val origin = before.table(originName) ?: continue
                val current = after.table(currentName) ?: continue
                if (origin.name == current.name) continue
                val caseOnly = origin.name.equals(current.name, ignoreCase = true)
                if (!caseOnly && (after.table(originName) != null || before.table(currentName) != null)) continue
                tables[origin.name] = current.name
            }

            val columns = linkedMapOf<String, Map<String, String>>()
            for ((currentName, origins) in columnOrigins) {
                val current = after.table(currentName) ?: continue
                val origin = before.table(tableOrigins[currentName] ?: currentName) ?: continue
                if (origin.name != current.name && tables[origin.name] != current.name) continue
                val renamed = linkedMapOf<String, String>()
                for ((newColumn, oldColumn) in origins) {
                    val old = origin.column(oldColumn) ?: continue
                    val new = current.column(newColumn) ?: continue
                    if (old.name == new.name) continue
                    val caseOnly = old.name.equals(new.name, ignoreCase = true)
                    if (!caseOnly && (current.column(old.name) != null || origin.column(new.name) != null)) continue
                    renamed[old.name] = new.name
                }
                if (renamed.isNotEmpty()) columns[current.name] = renamed
            }

            return SchemaRenames(tables, columns)
        }

        private fun Map<String, TableSchema>.table(name: String): TableSchema? =
            entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        private fun TableSchema.column(name: String): ColumnDef? =
            columns.firstOrNull { it.name.equals(name, ignoreCase = true) }

        private fun <V> caseInsensitiveMap(): MutableMap<String, V> =
            TreeMap { left, right -> left.compareTo(right, ignoreCase = true) }
    }
}
