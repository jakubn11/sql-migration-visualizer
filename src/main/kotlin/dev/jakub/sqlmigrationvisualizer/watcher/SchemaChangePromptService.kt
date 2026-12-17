package dev.jakub.sqlmigrationvisualizer.watcher

import dev.jakub.sqlmigrationvisualizer.MigrationVisualizerToolWindowFactory
import dev.jakub.sqlmigrationvisualizer.analyzer.SchemaChangeRiskAnalyzer
import dev.jakub.sqlmigrationvisualizer.generator.MigrationGenerator
import dev.jakub.sqlmigrationvisualizer.generator.SqlDialect
import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.PendingMigrationSuggestion
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.parser.SqlParser
import dev.jakub.sqlmigrationvisualizer.services.ProjectSchemaSnapshotService
import dev.jakub.sqlmigrationvisualizer.settings.VisualizerSettings
import dev.jakub.sqlmigrationvisualizer.util.MigrationFileNaming
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionResult
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.Alarm
import java.security.MessageDigest

@Service(Service.Level.PROJECT)
@State(
    name = "SqlDelightSchemaChangePromptState",
    // The workspace file: the tracked schema hashes and statements describe this working
    // copy and change on every save, so a shared .idea file churned for the whole team.
    // The old file is still read once (deprecated) and dropped when the state is saved.
    storages = [
        Storage(StoragePathMacros.WORKSPACE_FILE),
        Storage("SqlDelightSchemaChangePrompt.xml", deprecated = true)
    ]
)
class SchemaChangePromptService(
    private val project: Project
) : PersistentStateComponent<SchemaChangePromptService.State>, Disposable {

    data class State(
        var trackedBaselineHash: String = "",
        var trackedBaselineStatements: List<String> = emptyList(),
        var historyBaselineHash: String = "",
        var historyBaselineStatements: List<String> = emptyList(),
        var pendingBaselineHash: String = "",
        var pendingMigrationSql: String = "",
        var lastNotificationHash: String = "",
        var lastMigrationFingerprint: String = "",
        var historyBaselineChoice: String = HistoryBaselineChoice.NONE
    )

    private data class Snapshot(
        val migrations: List<MigrationFile>,
        val baselineStatements: List<String>
    )

    enum class SuggestionTrigger {
        INITIALIZE,
        SAVE
    }

    @Volatile
    private var myState = State()
    private val parser = SqlParser()
    private val generator = MigrationGenerator()
    private val snapshotService = project.getService(ProjectSchemaSnapshotService::class.java)
    private val settings = VisualizerSettings.getInstance(project)
    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)
    private var activeNotification: Notification? = null
    private var baselineQuestion: Notification? = null

    init {
        initializeSnapshot()

        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            AnActionListener.TOPIC,
            object : AnActionListener {
                override fun afterActionPerformed(
                    action: AnAction,
                    event: AnActionEvent,
                    result: AnActionResult
                ) {
                    if (event.project != null && event.project != project) return

                    val actionId = ActionManager.getInstance().getId(action)
                    if (settings.state.suggestPendingMigrationOnSave &&
                        (actionId == "SaveAll" || actionId == "SaveDocument")
                    ) {
                        scheduleCheck(SuggestionTrigger.SAVE)
                    }
                }
            }
        )
    }

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    private fun initializeSnapshot() {
        scheduleCheck(SuggestionTrigger.INITIALIZE)
    }

    fun checkPendingSuggestionAfterSave() {
        scheduleCheck(SuggestionTrigger.SAVE)
    }

    fun dismissPendingSuggestion() {
        val snapshot = readSnapshot()

        val currentHash = hashStatements(snapshot.baselineStatements)
        val migrationFingerprint = hashMigrations(snapshot.migrations)

        if (snapshot.baselineStatements.isEmpty()) {
            clearPendingSuggestion()
            return
        }

        acknowledgeCurrentSnapshot(
            baselineStatements = snapshot.baselineStatements,
            currentHash = currentHash,
            migrationFingerprint = migrationFingerprint
        )
    }

    fun resetCachedBaseline() {
        myState = State()
        snapshotService.invalidate()
        activeNotification?.expire()
        activeNotification = null
        baselineQuestion?.expire()
        baselineQuestion = null
        pushPendingSuggestionToPanel()
        scheduleCheck(SuggestionTrigger.INITIALIZE)
    }

    fun getPendingMigrationSuggestion(): PendingMigrationSuggestion {
        if (myState.pendingBaselineHash.isBlank() || myState.pendingMigrationSql.isBlank()) {
            return PendingMigrationSuggestion()
        }

        val snapshot = snapshotService.getSnapshot()
        val hasExistingMigration = snapshot.migrations.isNotEmpty()
        val summary = if (hasExistingMigration) {
            "Schema changes are ready to be saved as your next migration."
        } else {
            "Schema changes are ready to become your first migration."
        }

        val previousSchema = parser.buildSchemaTimeline(myState.trackedBaselineStatements, emptyList()).firstOrNull()
            ?: SchemaVersion(MigrationVersion.ZERO, emptyMap(), null)
        val currentSchema = parser.buildSchemaTimeline(snapshot.baselineStatements, emptyList()).firstOrNull()
            ?: SchemaVersion(MigrationVersion.ZERO, emptyMap(), null)
        val risk = SchemaChangeRiskAnalyzer.analyze(
            previousSchema,
            currentSchema,
            generator.detectRenames(previousSchema, currentSchema)
        )
        val suggestedVersion = MigrationFileNaming.nextFreeVersion(snapshot.migrations.map { it.version })
        val suggestedName = suggestMigrationName(myState.pendingMigrationSql)
        val suggestedFileName = MigrationFileNaming.buildFileName(
            pattern = MigrationFileNaming.effectivePattern(
                settings.state.migrationFileNamePattern,
                snapshot.migrations.map { it.fileName }
            ),
            version = suggestedVersion,
            name = suggestedName,
            extension = detectPreferredExtension(snapshot.migrations)
        )

        return PendingMigrationSuggestion(
            hasPendingChanges = true,
            generatedSql = myState.pendingMigrationSql,
            summary = summary,
            suggestedVersion = suggestedVersion,
            suggestedName = suggestedName,
            suggestedFileName = suggestedFileName,
            changeHighlights = risk.items.take(3).map { it.title },
            risk = risk
        )
    }

    fun getTimelineBaselineStatements(hasMigrations: Boolean): List<String> =
        SchemaChangePromptStateCalculator.timelineBaseline(myState, hasMigrations)

    /** Records the answer to [showBaselineQuestion] and redraws the timeline from the chosen start. */
    fun chooseHistoryBaseline(choice: String) {
        myState = myState.copy(historyBaselineChoice = choice)
        baselineQuestion?.expire()
        baselineQuestion = null
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            MigrationVisualizerToolWindowFactory.getPanel(project)?.refreshData()
        }
    }

    private fun scheduleCheck(trigger: SuggestionTrigger) {
        alarm.cancelAllRequests()
        alarm.addRequest({
            checkForSchemaChanges(trigger)
        }, 500)
    }

    private fun checkForSchemaChanges(trigger: SuggestionTrigger) {
        if (project.isDisposed) return

        val before = myState
        val snapshot = readSnapshot()
        val calculation = SchemaChangePromptStateCalculator.calculate(
            currentState = before,
            snapshot = SchemaChangeSnapshot(
                migrations = snapshot.migrations,
                baselineStatements = snapshot.baselineStatements,
                currentHash = hashStatements(snapshot.baselineStatements),
                migrationFingerprint = hashMigrations(snapshot.migrations)
            ),
            trigger = trigger,
            generatedSql = if (snapshot.baselineStatements.isNotEmpty()) {
                buildMigration(before.trackedBaselineStatements, snapshot.baselineStatements)
            } else {
                null
            }
        )

        myState = SchemaChangePromptStateCalculator.keepChoiceMadeMeanwhile(before, myState, calculation.nextState)

        if (calculation.shouldExpireNotification) {
            activeNotification?.expire()
            activeNotification = null
        }

        pushPendingSuggestionToPanel()

        if (calculation.shouldShowPrompt) {
            showGeneratePrompt()
        }

        if (myState.historyBaselineChoice == HistoryBaselineChoice.ASK && baselineQuestion == null) {
            showBaselineQuestion()
        }
    }

    /**
     * Asks where the migration history starts, for a project that already had migrations when the plugin first
     * saw it (see [HistoryBaselineChoice]). Shown once per session while unanswered; the answer is kept, and
     * Reset Cached Baseline in the settings asks again.
     */
    private fun showBaselineQuestion() {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed || baselineQuestion != null) return@invokeLater
            if (myState.historyBaselineChoice != HistoryBaselineChoice.ASK) return@invokeLater

            val notification = NotificationGroupManager.getInstance()
                .getNotificationGroup("SQL Migration Visualizer")
                .createNotification(
                    "Where does your migration history start?",
                    "This project already has migrations, so the visualizer can't tell what the database " +
                        "looked like before the first one. Do the migrations build the schema from an empty " +
                        "database, or do they start from your schema files as they are now? Until you answer, " +
                        "the timeline starts from an empty database.",
                    NotificationType.INFORMATION
                )

            notification.addAction(NotificationAction.createSimpleExpiring("From an empty database") {
                chooseHistoryBaseline(HistoryBaselineChoice.EMPTY)
            })
            notification.addAction(NotificationAction.createSimpleExpiring("From the current schema files") {
                chooseHistoryBaseline(HistoryBaselineChoice.SCHEMA_FILES)
            })

            baselineQuestion = notification
            notification.notify(project)
        }
    }

    private fun buildMigration(
        previousStatements: List<String>,
        currentStatements: List<String>
    ): String? {
        val fromVersion = parser.buildSchemaTimeline(previousStatements, emptyList()).firstOrNull()
            ?: SchemaVersion(MigrationVersion.ZERO, emptyMap(), null)
        val toVersion = parser.buildSchemaTimeline(currentStatements, emptyList()).firstOrNull()
            ?: SchemaVersion(MigrationVersion.ZERO, emptyMap(), null)

        val sql = generator.generateMigration(fromVersion, toVersion, SqlDialect.fromId(settings.state.preferredSqlDialect))
        return if (sql.startsWith("-- No changes detected")) null else sql
    }

    private fun showGeneratePrompt() {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater

            activeNotification?.expire()
            val notification = NotificationGroupManager.getInstance()
                .getNotificationGroup("SQL Migration Visualizer")
                .createNotification(
                    "Suggested migration ready",
                    "We noticed schema changes in your SQL schema files. Review them and create the next migration when you're ready.",
                    NotificationType.INFORMATION
                )

            notification.addAction(NotificationAction.createSimple("Open Visualizer") {
                notification.expire()
                ToolWindowManager.getInstance(project)
                    .getToolWindow("SQL Migrations")
                    ?.show {
                        MigrationVisualizerToolWindowFactory.getPanel(project)?.openPendingMigrationComposer()
                    }
            })
            notification.addAction(NotificationAction.createSimple("Not now") {
                notification.expire()
            })

            activeNotification = notification
            notification.notify(project)
        }
    }

    private fun acknowledgeCurrentSnapshot(
        baselineStatements: List<String>,
        currentHash: String,
        migrationFingerprint: String
    ) {
        myState = myState.copy(
            trackedBaselineHash = currentHash,
            trackedBaselineStatements = baselineStatements,
            historyBaselineHash = myState.historyBaselineHash,
            historyBaselineStatements = myState.historyBaselineStatements,
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = "",
            lastMigrationFingerprint = migrationFingerprint
        )
        activeNotification?.expire()
        activeNotification = null
        pushPendingSuggestionToPanel()
    }

    private fun clearPendingSuggestion() {
        val hasPendingState = myState.pendingBaselineHash.isNotBlank() ||
            myState.pendingMigrationSql.isNotBlank() ||
            myState.lastNotificationHash.isNotBlank() ||
            activeNotification != null
        if (!hasPendingState) return

        myState = myState.copy(
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = ""
        )
        activeNotification?.expire()
        activeNotification = null
        pushPendingSuggestionToPanel()
    }

    private fun clearTrackedBaseline(currentHash: String, migrationFingerprint: String) {
        val hadTrackedState = myState.trackedBaselineStatements.isNotEmpty() ||
            myState.historyBaselineStatements.isNotEmpty() ||
            myState.pendingBaselineHash.isNotBlank() ||
            myState.pendingMigrationSql.isNotBlank() ||
            myState.lastNotificationHash.isNotBlank() ||
            activeNotification != null

        myState = myState.copy(
            trackedBaselineHash = currentHash,
            trackedBaselineStatements = emptyList(),
            historyBaselineHash = currentHash,
            historyBaselineStatements = emptyList(),
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = "",
            lastMigrationFingerprint = migrationFingerprint
        )

        if (!hadTrackedState) return

        activeNotification?.expire()
        activeNotification = null
    }

    private fun pushPendingSuggestionToPanel() {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            MigrationVisualizerToolWindowFactory.getPanel(project)?.syncPendingMigrationSuggestion()
        }
    }

    private fun readSnapshot(): Snapshot =
        ApplicationManager.getApplication().runReadAction(ThrowableComputable<Snapshot, Throwable> {
            val snapshot = snapshotService.getSnapshotUnderReadAction()
            Snapshot(
                migrations = snapshot.migrations,
                baselineStatements = snapshot.baselineStatements
            )
        })

    private fun hashMigrations(migrations: List<MigrationFile>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val normalized = migrations.joinToString(separator = "\n") {
            "${it.version}:${it.filePath}:${it.rawContent.trim()}"
        }
        return digest.digest(normalized.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun hashStatements(statements: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val normalized = statements.joinToString(separator = "\n;\n") { it.trim() }
        return digest.digest(normalized.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun suggestMigrationName(sql: String): String {
        val tableName = Regex(
            """\b(?:CREATE|ALTER|DROP)\s+TABLE\s+(?:IF\s+(?:NOT\s+EXISTS|EXISTS)\s+)?(?:ONLY\s+)?([`"\[]?[A-Za-z_][\w$.\]]*)""",
            RegexOption.IGNORE_CASE
        ).find(sql)?.groupValues?.getOrNull(1)
            ?.replace(Regex("""[`"\[\]]"""), "")
            ?.substringAfterLast('.')
        if (!tableName.isNullOrBlank()) {
            return "${tableName}_changes"
        }

        val indexName = Regex(
            """\bCREATE\s+(?:UNIQUE\s+)?INDEX\s+([A-Za-z_][\w$]*)""",
            RegexOption.IGNORE_CASE
        ).find(sql)?.groupValues?.getOrNull(1)
        return indexName ?: "migration"
    }

    private fun detectPreferredExtension(migrations: List<MigrationFile>): String =
        migrations.firstNotNullOfOrNull { migration ->
            migration.fileName.substringAfterLast('.', "").lowercase().takeIf { it == "sql" || it == "sqm" }
        } ?: "sql"

    override fun dispose() {
        activeNotification?.expire()
        baselineQuestion?.expire()
        alarm.cancelAllRequests()
    }
}
