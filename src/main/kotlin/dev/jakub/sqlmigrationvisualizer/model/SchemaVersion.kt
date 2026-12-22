package dev.jakub.sqlmigrationvisualizer.model

import kotlinx.serialization.Serializable

/**
 * Represents the complete database schema state at a specific version.
 */
@Serializable
data class SchemaVersion(
    val version: MigrationVersion,
    val tables: Map<String, TableSchema>,
    val migrationFile: MigrationFile?,
    val changesSummary: ChangesSummary? = null,
    val risk: MigrationRisk? = null
)

/**
 * Summary of changes that were applied in this migration version.
 */
@Serializable
data class ChangesSummary(
    val tablesAdded: List<String> = emptyList(),
    val tablesRemoved: List<String> = emptyList(),
    val tablesModified: List<String> = emptyList(),
    val columnsAdded: Map<String, List<String>> = emptyMap(),
    val columnsRemoved: Map<String, List<String>> = emptyMap(),
    val removedColumnDefs: Map<String, List<ColumnDef>> = emptyMap(),
    val totalStatements: Int = 0,
    val risk: MigrationRisk? = null,
    val renames: SchemaRenames = SchemaRenames(),
    /** Schema statements the model doesn't hold (CREATE INDEX, CREATE VIEW, …), each on one line and shortened. */
    val unmodeledStatements: List<String> = emptyList(),
    /** Statements that change data or run code rather than schema (UPDATE, INSERT, CALL, …), in the same short form. */
    val dataStatements: List<String> = emptyList()
)

/**
 * Tables and columns that kept their data under a new name.
 * [tables] maps old name to new name; [columns] maps a table's new name to its
 * columns' old name to new name.
 */
@Serializable
data class SchemaRenames(
    val tables: Map<String, String> = emptyMap(),
    val columns: Map<String, Map<String, String>> = emptyMap()
)
