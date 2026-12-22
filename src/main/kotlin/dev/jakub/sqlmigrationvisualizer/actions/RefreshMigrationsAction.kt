package dev.jakub.sqlmigrationvisualizer.actions

import dev.jakub.sqlmigrationvisualizer.MigrationVisualizerToolWindowFactory
import dev.jakub.sqlmigrationvisualizer.services.ProjectSchemaSnapshotService
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent

/**
 * Action to re-scan the project for migration files and refresh the visualization.
 */
class RefreshMigrationsAction : AnAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        project.getService(ProjectSchemaSnapshotService::class.java).refreshExtraRootsFromDisk {
            MigrationVisualizerToolWindowFactory.getPanel(project)?.refreshData()
        }
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
}
