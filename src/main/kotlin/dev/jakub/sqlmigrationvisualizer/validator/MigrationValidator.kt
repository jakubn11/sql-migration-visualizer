package dev.jakub.sqlmigrationvisualizer.validator

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.ValidationIssue
import dev.jakub.sqlmigrationvisualizer.model.ValidationIssueCode
import dev.jakub.sqlmigrationvisualizer.model.ValidationResult
import dev.jakub.sqlmigrationvisualizer.model.ValidationSeverity
import java.math.BigInteger

/**
 * Validates migration files for consistency, gaps, duplicates,
 * and semantic correctness.
 */
class MigrationValidator {

    /**
     * Validate a list of migration files and schema versions.
     */
    fun validate(
        migrations: List<MigrationFile>,
        schemaVersions: List<SchemaVersion>
    ): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()

        if (migrations.isEmpty()) {
            return ValidationResult(
                isValid = true,
                issues = listOf(
                    ValidationIssue(
                        severity = ValidationSeverity.INFO,
                        message = "No versioned migration files found in the project.",
                        code = ValidationIssueCode.NO_MIGRATIONS,
                        explanation = "The visualizer can still inspect your baseline schema, but migration-only checks cannot run until at least one numbered migration file exists.",
                        suggestedFix = "Create your first migration when you are ready to start versioning schema changes."
                    )
                ),
                summary = "No migrations to validate."
            )
        }

        checkVersionGaps(migrations, issues)
        checkDuplicateVersions(migrations, issues)
        checkEmptyMigrations(migrations, issues)
        validateAlterTableStatements(schemaVersions, issues)
        checkSuspiciousPatterns(migrations, issues)
        validateForeignKeys(schemaVersions, issues)

        val errorCount = issues.count { it.severity == ValidationSeverity.ERROR }
        val warningCount = issues.count { it.severity == ValidationSeverity.WARNING }
        val infoCount = issues.count { it.severity == ValidationSeverity.INFO }

        val counts = listOfNotNull(
            plural(errorCount, "error").takeIf { errorCount > 0 },
            plural(warningCount, "warning").takeIf { warningCount > 0 },
            "$infoCount info".takeIf { infoCount > 0 }
        )
        val summary = buildString {
            append("Validated ").append(plural(migrations.size, "migration"))
            if (counts.isNotEmpty()) append(": ").append(counts.joinToString(", "))
            append(".")
            if (errorCount == 0 && warningCount == 0) append(" All checks passed ✓")
        }

        return ValidationResult(
            isValid = errorCount == 0,
            issues = issues,
            summary = summary
        )
    }

    private fun checkVersionGaps(
        migrations: List<MigrationFile>,
        issues: MutableList<ValidationIssue>
    ) {
        val versions = migrations.map { it.version }.distinct().sorted()
        if (versions.isEmpty()) return

        for (i in 0 until versions.size - 1) {
            val current = versions[i]
            val next = versions[i + 1]
            // Gaps are only defined between whole numbers. Dotted versions (1.1, 1.2)
            // and two timestamps in a row are meant to skip values, as Flyway allows.
            if (!current.isSinglePart || !next.isSinglePart) continue
            if (current.isTimestampLike && next.isTimestampLike) continue
            val currentNumber = current.parts[0]
            val gapSize = next.parts[0] - currentNumber - BigInteger.ONE
            if (gapSize.signum() <= 0) continue

            // Cap enumeration to avoid OOM when a project mixes small versions
            // with Flyway-style timestamp versions (gap can be tens of millions).
            // Only the first missing version is consumed by the UI's "draft missing
            // migration" action, so a truncated list is sufficient.
            val enumerationLimit = MAX_GAP_ENUMERATION
            val enumerated = gapSize <= BigInteger.valueOf(enumerationLimit)
            val missingCount = if (enumerated) gapSize.toInt() else enumerationLimit.toInt()
            val missing: List<MigrationVersion> = (1..missingCount).map {
                MigrationVersion.of(currentNumber + BigInteger.valueOf(it.toLong()))
            }

            val message = if (enumerated) {
                "Missing migration version(s): ${missing.joinToString(", ")}"
            } else {
                "Large version gap between $current and $next: $gapSize missing version(s)"
            }
            val details = if (enumerated) {
                "Gap detected between version $current and $next. This visualizer assumes sequential numeric versions for upgrade order."
            } else {
                "Gap detected between version $current and $next ($gapSize missing version(s)). Showing the first $enumerationLimit. This often happens when sequential migrations are mixed with timestamp-style versions like Flyway's V<yyyyMMddHHmmss>."
            }

            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.WARNING,
                    message = message,
                    code = ValidationIssueCode.VERSION_GAP,
                    details = details,
                    explanation = "When a numeric version is skipped, it becomes harder to reason about upgrade order and schema history across environments.",
                    suggestedFix = "Create the missing version file(s), or rename later migrations so the numbering is continuous again.",
                    missingVersions = missing,
                    contextVersions = listOf(current, next)
                )
            )
        }
    }

    private companion object {
        const val MAX_GAP_ENUMERATION = 100L

        // Mirrors SqlParser's identifier handling so schema-qualified targets like
        // `public.users` are captured whole — a bare `(\w+)` stops at the dot and
        // reports the schema name as a missing table.
        private const val OPTIONAL_ONLY = """(?:ONLY\s+)?"""
        private const val IDENTIFIER_SEGMENT = """[`"\[]?[A-Za-z_][\w$]*[`"\]]?"""
        private const val QUALIFIED_IDENTIFIER =
            """($IDENTIFIER_SEGMENT(?:\s*\.\s*$IDENTIFIER_SEGMENT)*)"""

        val ALTER_TABLE_TARGET_PATTERN = Regex(
            """ALTER\s+TABLE\s+(IF\s+EXISTS\s+)?$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )

        val CREATE_TABLE_TARGET_PATTERN = Regex(
            """^\s*CREATE\s+(?:(?:GLOBAL|LOCAL)\s+)?(?:TEMP(?:ORARY)?\s+|UNLOGGED\s+)?TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )

        val RENAME_TABLE_TARGET_PATTERN = Regex(
            """\bRENAME\s+TO\s+$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )

        val DROP_TABLE_TARGET_PATTERN = Regex(
            """DROP\s+TABLE\s+(?:IF\s+EXISTS\s+)?$OPTIONAL_ONLY$QUALIFIED_IDENTIFIER""",
            RegexOption.IGNORE_CASE
        )

        fun normalizeTableName(raw: String): String =
            raw.trim()
                .split(".")
                .joinToString(".") { segment ->
                    segment.trim()
                        .removeSurrounding("`")
                        .removeSurrounding("\"")
                        .removeSurrounding("[", "]")
                }
    }

    private fun checkDuplicateVersions(
        migrations: List<MigrationFile>,
        issues: MutableList<ValidationIssue>
    ) {
        val grouped = migrations.groupBy { it.version }
        for ((version, files) in grouped) {
            if (files.size > 1) {
                issues.add(
                    ValidationIssue(
                        severity = ValidationSeverity.ERROR,
                        message = "Duplicate migration version: $version",
                        version = version,
                        code = ValidationIssueCode.DUPLICATE_VERSION,
                        details = "Found ${files.size} files for version $version:\n" +
                            files.joinToString("\n") { "  • ${it.filePath}" },
                        explanation = "Two migration files with the same version number compete for the same upgrade step, so your migration order becomes ambiguous.",
                        suggestedFix = "Keep exactly one file for this version, or rename the extras to the next free version numbers.",
                        relatedFilePaths = files.map { it.filePath }
                    )
                )
            }
        }
    }

    private fun checkEmptyMigrations(
        migrations: List<MigrationFile>,
        issues: MutableList<ValidationIssue>
    ) {
        for (migration in migrations) {
            if (migration.statements.isEmpty()) {
                issues.add(
                    ValidationIssue(
                        severity = ValidationSeverity.WARNING,
                        message = "Empty migration file: ${migration.fileName}",
                        version = migration.version,
                        filePath = migration.filePath,
                        code = ValidationIssueCode.EMPTY_MIGRATION,
                        details = "This migration file contains no SQL statements.",
                        explanation = "An empty migration is sometimes intentional as a checkpoint, but it can also mean a migration was started and never finished.",
                        suggestedFix = "Either add the missing SQL statements or remove the file if that version should not exist."
                    )
                )
            }
        }
    }

    private fun plural(count: Int, noun: String): String = "$count $noun" + if (count == 1) "" else "s"

    private fun validateAlterTableStatements(
        schemaVersions: List<SchemaVersion>,
        issues: MutableList<ValidationIssue>
    ) {
        for (i in 1 until schemaVersions.size) {
            val prevSchema = schemaVersions[i - 1]
            val currentVersion = schemaVersions[i]
            val migration = currentVersion.migrationFile ?: continue
            // A migration that creates a table and then alters it — the shape of every
            // dumped schema, which adds its constraints last — targets a table that the
            // previous version doesn't have yet but this file already does.
            val tablesSoFar = prevSchema.tables.keys.toMutableList()

            for (stmt in migration.statements) {
                CREATE_TABLE_TARGET_PATTERN.find(stmt)?.let { tablesSoFar += normalizeTableName(it.groupValues[1]) }
                val alterMatch = ALTER_TABLE_TARGET_PATTERN.find(stmt)

                if (alterMatch != null) {
                    RENAME_TABLE_TARGET_PATTERN.find(stmt)?.let { tablesSoFar += normalizeTableName(it.groupValues[1]) }
                    // `ALTER TABLE IF EXISTS` is written for a table that may well be missing.
                    if (alterMatch.groupValues[1].isNotEmpty()) continue
                    val tableName = normalizeTableName(alterMatch.groupValues[2])
                    if (tablesSoFar.none { it.equals(tableName, ignoreCase = true) }) {
                        issues.add(
                            ValidationIssue(
                                severity = ValidationSeverity.ERROR,
                                message = "ALTER TABLE references non-existent table '$tableName'",
                                version = migration.version,
                                filePath = migration.filePath,
                                code = ValidationIssueCode.ALTER_TABLE_TARGET_MISSING,
                                details = "In ${migration.fileName}: Table '$tableName' does not exist at version ${prevSchema.version}. Available tables: ${prevSchema.tables.keys.joinToString(", ")}",
                                explanation = "ALTER TABLE only works when the referenced table already exists in the schema snapshot that precedes this migration.",
                                suggestedFix = "Check the table name, make sure the create-table migration runs earlier, or update this migration to target the correct table.",
                                tableName = tableName,
                                contextVersions = listOf(prevSchema.version, currentVersion.version)
                            )
                        )
                    }
                }
            }
        }
    }

    private fun checkSuspiciousPatterns(
        migrations: List<MigrationFile>,
        issues: MutableList<ValidationIssue>
    ) {
        for (migration in migrations) {
            // The SQLite table-rebuild this plugin generates is deliberately wrapped in
            // BEGIN/COMMIT between PRAGMA foreign_keys guards — flagging it would mean
            // warning about our own generated output. One issue per file either way:
            // a wrapped migration has both a BEGIN and a COMMIT to report.
            val isGeneratedSqliteRebuild = migration.statements.any {
                it.trim().uppercase().startsWith("PRAGMA FOREIGN_KEYS")
            }
            if (!isGeneratedSqliteRebuild) {
                val transactionStatement = migration.statements.firstOrNull {
                    val upper = it.trim().uppercase()
                    upper.startsWith("BEGIN") || upper.startsWith("COMMIT") || upper.startsWith("ROLLBACK")
                }
                if (transactionStatement != null) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.WARNING,
                            message = "Transaction statement found in ${migration.fileName}",
                            version = migration.version,
                            filePath = migration.filePath,
                            code = ValidationIssueCode.TRANSACTION_STATEMENT,
                            details = "Some migration runners handle transactions automatically. Manual transaction statements may cause issues depending on your tooling.",
                            explanation = "Wrapping migrations in manual BEGIN/COMMIT blocks can conflict with framework-managed transaction behavior or make failures harder to recover from cleanly.",
                            suggestedFix = "Remove the manual transaction statement unless you have a very specific reason to keep it."
                        )
                    )
                }
            }

            for (stmt in migration.statements) {
                val upper = stmt.trim().uppercase()

                if (upper.startsWith("DROP TABLE")) {
                    val droppedTable = DROP_TABLE_TARGET_PATTERN.find(stmt)
                        ?.groupValues?.getOrNull(1)
                        ?.let { normalizeTableName(it) }

                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.INFO,
                            message = "DROP TABLE statement in ${migration.fileName}",
                            version = migration.version,
                            filePath = migration.filePath,
                            code = ValidationIssueCode.DROP_TABLE_STATEMENT,
                            details = "Dropping tables in migrations is valid but destructive. Ensure this is intentional.",
                            explanation = "DROP TABLE permanently removes the table and its data for everyone upgrading through this migration.",
                            suggestedFix = "Double-check that the table is no longer needed, or replace the drop with a safer data-preserving strategy.",
                            tableName = droppedTable
                        )
                    )
                }
            }
        }
    }

    private fun validateForeignKeys(
        schemaVersions: List<SchemaVersion>,
        issues: MutableList<ValidationIssue>
    ) {
        for (schemaVersion in schemaVersions) {
            for ((tableName, table) in schemaVersion.tables) {
                for (fk in table.foreignKeys) {
                    // Unquoted identifiers are case-insensitive and SqlParser resolves them
                    // that way: `REFERENCES Users` points at a table created as `users`.
                    if (schemaVersion.tables.keys.none { it.equals(fk.referencedTable, ignoreCase = true) }) {
                        issues.add(
                            ValidationIssue(
                                severity = ValidationSeverity.ERROR,
                                message = "Foreign key in '$tableName' references non-existent table '${fk.referencedTable}'",
                                version = schemaVersion.version,
                                code = ValidationIssueCode.FOREIGN_KEY_TARGET_MISSING,
                                details = "Column(s) ${fk.columns.joinToString(", ")} reference ${fk.referencedTable}(${fk.referencedColumns.joinToString(", ")}), but table '${fk.referencedTable}' does not exist at version ${schemaVersion.version}.",
                                explanation = "Foreign keys can only reference tables that exist in the same schema snapshot. If the target table is missing, inserts and updates will fail once the constraint is enforced.",
                                suggestedFix = "Create the referenced table earlier, rename the foreign key target, or remove the constraint until the dependency exists.",
                                tableName = tableName,
                                contextVersions = listOf(schemaVersion.version)
                            )
                        )
                    }
                }
            }
        }
    }
}
