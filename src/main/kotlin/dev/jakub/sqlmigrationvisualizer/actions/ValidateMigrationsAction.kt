package dev.jakub.sqlmigrationvisualizer.actions

import dev.jakub.sqlmigrationvisualizer.MigrationVisualizerToolWindowFactory
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent

/**
 * Action to validate all migration files for consistency.
 */
class ValidateMigrationsAction : AnAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        // Refresh also triggers validation
        MigrationVisualizerToolWindowFactory.getPanel(project)?.refreshData()
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
}
