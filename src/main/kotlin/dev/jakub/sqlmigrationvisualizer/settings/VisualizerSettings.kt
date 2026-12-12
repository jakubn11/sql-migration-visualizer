package dev.jakub.sqlmigrationvisualizer.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.project.Project
import dev.jakub.sqlmigrationvisualizer.generator.SqlDialect
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import com.intellij.util.xmlb.annotations.OptionTag
import com.intellij.util.xmlb.annotations.Transient
import kotlinx.serialization.Serializable

@Service(Service.Level.PROJECT)
@State(
    name = "SqlMigrationVisualizerSettings",
    storages = [Storage("SqlMigrationVisualizer.xml")]
)
class VisualizerSettings(
    // Null in unit tests: the workspace-held fields then live in memory only.
    private val project: Project? = null
) : PersistentStateComponent<VisualizerSettings.State> {

    @Serializable
    data class ErTablePosition(
        var x: Double = 0.0,
        var y: Double = 0.0
    )

    @Serializable
    data class State(
        var showBaselineInTimeline: Boolean = true,
        var autoExpandTableCards: Boolean = true,
        var defaultTab: String = "timeline",
        var preferredSqlDialect: String = "generic",
        var erShowGrid: Boolean = true,
        var erLayoutColumns: Int = 0,
        // Held in VisualizerWorkspaceState (the workspace file); never written here.
        @get:Transient
        var erTablePositions: Map<String, Map<String, ErTablePosition>> = emptyMap(),
        var diffShowUnchangedColumns: Boolean = true,
        var rememberDiffSelections: Boolean = true,
        @get:Transient
        var lastDiffFromVersion: String = "",
        @get:Transient
        var lastDiffToVersion: String = "",
        var searchResultLimit: Int = 20,
        var validateOnRefresh: Boolean = true,
        var suggestPendingMigrationOnSave: Boolean = true,
        var confirmBeforeDeleteMigration: Boolean = true,
        var autoOpenCreatedMigration: Boolean = true,
        var defaultMigrationDirectory: String = "",
        var additionalMigrationDirectories: String = "",
        var migrationFileNamePattern: String = "{version}",
        // What 1.5.13 and earlier wrote to the shared file under these names. Read once,
        // moved to the workspace file, and left empty, so they are not written again.
        @get:OptionTag("erTablePositions")
        @kotlinx.serialization.Transient
        var legacyErTablePositions: Map<String, Map<String, ErTablePosition>> = emptyMap(),
        @get:OptionTag("lastDiffFromVersion")
        @kotlinx.serialization.Transient
        var legacyLastDiffFromVersion: String = "",
        @get:OptionTag("lastDiffToVersion")
        @kotlinx.serialization.Transient
        var legacyLastDiffToVersion: String = ""
    )

    private var myState = State()

    private val workspace: VisualizerWorkspaceState? by lazy {
        project?.let { VisualizerWorkspaceState.getInstance(it) }
    }

    @Volatile
    private var workspacePulled = false

    override fun getState(): State {
        pullWorkspace()
        return myState
    }

    override fun loadState(state: State) {
        val loaded = state.sanitized()
        val legacyPositions = loaded.legacyErTablePositions
        val legacyFrom = loaded.legacyLastDiffFromVersion
        val legacyTo = loaded.legacyLastDiffToVersion
        val cleared = loaded.copy(
            legacyErTablePositions = emptyMap(),
            legacyLastDiffFromVersion = "",
            legacyLastDiffToVersion = ""
        )
        val workspace = workspace
        if (workspace == null) {
            myState = cleared.copy(
                erTablePositions = legacyPositions.ifEmpty { loaded.erTablePositions },
                lastDiffFromVersion = legacyFrom.ifEmpty { loaded.lastDiffFromVersion },
                lastDiffToVersion = legacyTo.ifEmpty { loaded.lastDiffToVersion }
            )
            workspacePulled = true
            return
        }
        // A workspace that already holds values wins: the shared file's copy may be
        // someone else's, committed before the move.
        workspace.update {
            copy(
                erTablePositions = erTablePositions.ifEmpty { legacyPositions },
                lastDiffFromVersion = lastDiffFromVersion.ifEmpty { legacyFrom },
                lastDiffToVersion = lastDiffToVersion.ifEmpty { legacyTo }
            )
        }
        myState = cleared
        workspacePulled = false
        pullWorkspace()
    }

    private fun pullWorkspace() {
        if (workspacePulled) return
        val held = workspace?.state
        if (held != null) {
            myState = myState.copy(
                erTablePositions = held.erTablePositions.mapValues { (_, positions) -> positions.sanitizedPositions() },
                lastDiffFromVersion = sanitizeVersion(held.lastDiffFromVersion),
                lastDiffToVersion = sanitizeVersion(held.lastDiffToVersion)
            )
        }
        workspacePulled = true
    }

    fun saveErLayout(version: String, positions: Map<String, ErTablePosition>) {
        val versionKey = version.trim()
        if (versionKey.isEmpty()) return
        pullWorkspace()

        myState = myState.copy(
            erTablePositions = myState.erTablePositions.toMutableMap().apply {
                this[versionKey] = positions.sanitizedPositions()
            }
        )
        workspace?.update { copy(erTablePositions = myState.erTablePositions) }
    }

    fun clearErLayouts() {
        myState = myState.copy(erTablePositions = emptyMap())
        workspace?.update { copy(erTablePositions = emptyMap()) }
    }

    fun rememberMigrationDirectory(directory: String) {
        myState = myState.copy(defaultMigrationDirectory = directory.trim())
    }

    fun updateDefaultTab(tabId: String) {
        myState = myState.copy(defaultTab = sanitizeDefaultTab(tabId))
    }

    fun updatePreferredSqlDialect(dialectId: String) {
        myState = myState.copy(preferredSqlDialect = SqlDialect.fromId(dialectId).id)
    }

    fun saveDiffSelection(fromVersion: String, toVersion: String) {
        pullWorkspace()
        myState = myState.copy(
            lastDiffFromVersion = sanitizeVersion(fromVersion),
            lastDiffToVersion = sanitizeVersion(toVersion)
        )
        workspace?.update {
            copy(lastDiffFromVersion = myState.lastDiffFromVersion, lastDiffToVersion = myState.lastDiffToVersion)
        }
    }

    fun configuredMigrationDirectories(): List<String> =
        myState.additionalMigrationDirectories
            .split('\n', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun State.sanitized(): State =
        copy(
            defaultTab = sanitizeDefaultTab(defaultTab),
            preferredSqlDialect = SqlDialect.fromId(preferredSqlDialect).id,
            erLayoutColumns = erLayoutColumns.coerceIn(0, 10),
            erTablePositions = erTablePositions.mapValues { (_, positions) ->
                positions.sanitizedPositions()
            },
            lastDiffFromVersion = sanitizeVersion(lastDiffFromVersion),
            lastDiffToVersion = sanitizeVersion(lastDiffToVersion),
            legacyErTablePositions = legacyErTablePositions.mapValues { (_, positions) ->
                positions.sanitizedPositions()
            },
            legacyLastDiffFromVersion = sanitizeVersion(legacyLastDiffFromVersion),
            legacyLastDiffToVersion = sanitizeVersion(legacyLastDiffToVersion),
            searchResultLimit = searchResultLimit.coerceIn(5, 100),
            defaultMigrationDirectory = defaultMigrationDirectory.trim(),
            additionalMigrationDirectories = additionalMigrationDirectories.trim(),
            migrationFileNamePattern = migrationFileNamePattern.trim().ifBlank { "{version}" }
        )

    private fun Map<String, ErTablePosition>.sanitizedPositions(): Map<String, ErTablePosition> =
        entries
            .mapNotNull { (tableName, position) ->
                val sanitizedName = tableName.trim()
                if (sanitizedName.isEmpty()) {
                    null
                } else {
                    sanitizedName to ErTablePosition(
                        x = position.x.finiteOrZero(),
                        y = position.y.finiteOrZero()
                    )
                }
            }
            .toMap()

    private fun Double.finiteOrZero(): Double =
        if (isFinite()) this else 0.0

    companion object {
        private val DEFAULT_TABS = setOf("timeline", "diff", "er-diagram", "validation")

        private fun sanitizeDefaultTab(tabId: String): String =
            tabId.trim().takeIf { it in DEFAULT_TABS } ?: "timeline"

        private fun sanitizeVersion(version: String): String =
            MigrationVersion.parse(version)?.toString().orEmpty()

        fun getInstance(project: Project): VisualizerSettings =
            project.getService(VisualizerSettings::class.java)
    }
}
