package dev.jakub.sqlmigrationvisualizer.actions

import dev.jakub.sqlmigrationvisualizer.MigrationVisualizerToolWindowFactory
import dev.jakub.sqlmigrationvisualizer.settings.VisualizerConfigurable
import dev.jakub.sqlmigrationvisualizer.ui.PanelAction
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware

/**
 * Title-bar actions of the "SQL Migrations" tool window that run an action of the web panel.
 * Disabled until the panel exists, and when the IDE has no JCEF.
 */
abstract class PanelTitleAction(private val panelAction: PanelAction) : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        MigrationVisualizerToolWindowFactory.getPanel(project)?.runPanelAction(panelAction)
    }

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabled = project != null &&
            MigrationVisualizerToolWindowFactory.getPanel(project)?.hasWebUi == true
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
}

class CreateMigrationAction : PanelTitleAction(PanelAction.CREATE_MIGRATION)

class ExportSchemaJsonAction : PanelTitleAction(PanelAction.EXPORT_SCHEMA_JSON)

class ExportSchemaSqlAction : PanelTitleAction(PanelAction.EXPORT_SCHEMA_SQL)

class OpenVisualizerSettingsAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        ShowSettingsUtil.getInstance().showSettingsDialog(project, VisualizerConfigurable::class.java)
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
}
