package dev.jakub.sqlmigrationvisualizer.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project

/**
 * The part of the visualizer's state that belongs to one person's working copy, kept in
 * the workspace file (`.idea/workspace.xml`, which teams don't commit) rather than in the
 * shared `SqlMigrationVisualizer.xml`: where each table was dragged in the ER diagram and
 * the last two versions compared. Both change all the time and differ per person, so in
 * a shared file they churned for everyone who commits `.idea`.
 *
 * [VisualizerSettings] still hands these out as part of its state; it reads and writes
 * them here.
 */
@Service(Service.Level.PROJECT)
@State(
    name = "SqlMigrationVisualizerWorkspace",
    storages = [Storage(StoragePathMacros.WORKSPACE_FILE)]
)
class VisualizerWorkspaceState : PersistentStateComponent<VisualizerWorkspaceState.State> {

    data class State(
        var erTablePositions: Map<String, Map<String, VisualizerSettings.ErTablePosition>> = emptyMap(),
        var lastDiffFromVersion: String = "",
        var lastDiffToVersion: String = ""
    )

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    fun update(transform: State.() -> State) {
        myState = myState.transform()
    }

    companion object {
        fun getInstance(project: Project): VisualizerWorkspaceState =
            project.getService(VisualizerWorkspaceState::class.java)
    }
}
