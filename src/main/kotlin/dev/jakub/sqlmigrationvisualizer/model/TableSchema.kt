package dev.jakub.sqlmigrationvisualizer.model

import kotlinx.serialization.Serializable

/**
 * Represents a column definition within a table.
 */
@Serializable
data class ColumnDef(
    val name: String,
    val type: String,
    val nullable: Boolean = true,
    val defaultValue: String? = null,
    val isPrimaryKey: Boolean = false,
    /**
     * What the definition says beyond the fields above, as written: `UNIQUE`,
     * `CHECK (…)`, `COLLATE …`, `AUTOINCREMENT`, `ON DELETE …`. It isn't interpreted;
     * it is kept so that generated SQL can say what it leaves out.
     */
    val unmodeledConstraints: String? = null
)

/**
 * Represents a foreign key reference.
 */
@Serializable
data class ForeignKey(
    val columns: List<String>,
    val referencedTable: String,
    val referencedColumns: List<String>,
    val constraintName: String? = null
)

/**
 * Represents a single table's complete schema at a given version.
 */
@Serializable
data class TableSchema(
    val name: String,
    val columns: List<ColumnDef>,
    val primaryKey: List<String> = emptyList(),
    val foreignKeys: List<ForeignKey> = emptyList(),
    /**
     * Table-level definitions the fields above don't hold, as written: `UNIQUE (…)`,
     * `CHECK (…)`, MySQL index lines, and a key whose `ON DELETE` / `ON UPDATE` or
     * other trailing clause would be lost.
     */
    val unmodeledConstraints: List<String> = emptyList()
)
