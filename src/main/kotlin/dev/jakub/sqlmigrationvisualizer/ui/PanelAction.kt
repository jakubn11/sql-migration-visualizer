package dev.jakub.sqlmigrationvisualizer.ui

/** The panel actions the tool window's title bar can trigger; [jsName] is the key in `HOST_ACTIONS` in app.js. */
enum class PanelAction(val jsName: String) {
    CREATE_MIGRATION("createMigration"),
    EXPORT_SCHEMA_JSON("exportSchemaJson"),
    EXPORT_SCHEMA_SQL("exportSchemaSql")
}
