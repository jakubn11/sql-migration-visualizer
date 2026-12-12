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
    val editable: Boolean = true
)
