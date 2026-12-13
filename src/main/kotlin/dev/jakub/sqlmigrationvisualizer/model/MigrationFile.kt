package dev.jakub.sqlmigrationvisualizer.model

import kotlinx.serialization.Serializable

/**
 * Represents a single versioned migration file discovered in the project.
 */
@Serializable
data class MigrationFile(
    val version: MigrationVersion,
    val filePath: String,
    val fileName: String,
    val statements: List<String>,
    val rawContent: String,
    /**
     * Whether the panel may change the file: false for one from an Additional migration directory
     * outside the project, which is shown and opened but never written (see `JcefBridge`). The web
     * UI hides Edit, Delete and Renumber for it; offered, they failed without a word.
     */
    val editable: Boolean = true,
    /**
     * The golang-migrate down script beside this up script, when there is one (`000002_x.down.sql`
     * for `000002_x.up.sql`, name as `MigrationFileNaming.downTwinName` gives it). Deleting the up
     * script from the panel deletes this file too, and the confirmation names it.
     */
    val downTwinFileName: String? = null
)
