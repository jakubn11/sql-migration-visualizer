package dev.jakub.sqlmigrationvisualizer.ui

import dev.jakub.sqlmigrationvisualizer.model.PendingMigrationSuggestion
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.ValidationResult
import dev.jakub.sqlmigrationvisualizer.parser.MigrationScanner
import dev.jakub.sqlmigrationvisualizer.parser.SqlParser
import dev.jakub.sqlmigrationvisualizer.services.ProjectSchemaSnapshotService
import dev.jakub.sqlmigrationvisualizer.services.VisualizerPanelManager
import dev.jakub.sqlmigrationvisualizer.settings.VisualizerSettings
import dev.jakub.sqlmigrationvisualizer.validator.MigrationValidator
import dev.jakub.sqlmigrationvisualizer.watcher.SchemaChangePromptService
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.ide.ui.LafManagerListener
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.Alarm
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/**
 * Main panel that hosts the JCEF browser and manages the connection
 * between the IDE project and the web-based visualization.
 */
class VisualizerPanel(
    private val project: Project,
    parentDisposable: Disposable
) : Disposable {

    private data class RefreshPayload(
        val schemaVersions: List<SchemaVersion>,
        val validationResult: ValidationResult,
        val pendingSuggestion: PendingMigrationSuggestion
    )

    private val panel = JPanel(BorderLayout())
    // Null on an IDE runtime without JCEF: the panel then only shows a message, and
    // nothing is scanned or pushed.
    private val bridge: JcefBridge?
    private val parser = SqlParser()
    private val validator = MigrationValidator()
    private val settings = VisualizerSettings.getInstance(project)
    private val snapshotService = project.getService(ProjectSchemaSnapshotService::class.java)
    private val schemaChangePromptService = project.getService(SchemaChangePromptService::class.java)
    private val panelManager = project.getService(VisualizerPanelManager::class.java)
    private val refreshAlarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)
    private val refreshSequence = AtomicLong(0)
    @Volatile private var pendingSqRefresh = false
    @Volatile private var pendingSqmRefresh = false

    private var schemaVersions: List<SchemaVersion> = emptyList()
    private var validationResult: ValidationResult = ValidationResult(true, emptyList(), "Not yet validated")

    val component: JComponent get() = panel

    init {
        Disposer.register(parentDisposable, this)

        if (JBCefApp.isSupported()) {
            val browser = JBCefBrowser()
            Disposer.register(this, browser)
            val jcefBridge = JcefBridge(project, browser)
            bridge = jcefBridge
            jcefBridge.onRefreshRequested = { refreshData() }

            panel.add(browser.component, BorderLayout.CENTER)

            loadWebUI(browser, jcefBridge)

            // Initial data scan
            refreshData()

            // Both topics are published on the application bus, and LafManagerListener.TOPIC
            // isn't broadcast to project buses: a subscription on project.messageBus never fires.
            // The editor scheme is listened to as well because it is what decides dark or light
            // here, and it can change without the IDE theme changing.
            val applicationBus = ApplicationManager.getApplication().messageBus.connect(this)
            applicationBus.subscribe(
                LafManagerListener.TOPIC,
                LafManagerListener { jcefBridge.pushTheme(isIdeUsingDarkTheme()) }
            )
            applicationBus.subscribe(
                EditorColorsManager.TOPIC,
                EditorColorsListener { jcefBridge.pushTheme(isIdeUsingDarkTheme()) }
            )
            project.messageBus.connect(this).subscribe(
                VirtualFileManager.VFS_CHANGES,
                object : BulkFileListener {
                    override fun after(events: List<VFileEvent>) {
                        events.forEach(::trackSchemaFileChange)
                        if (pendingSqRefresh || pendingSqmRefresh) {
                            scheduleAutoRefresh()
                        }
                    }
                }
            )
        } else {
            bridge = null
            panel.add(
                JBLabel(JCEF_UNSUPPORTED_MESSAGE, SwingConstants.CENTER).apply { border = JBUI.Borders.empty(16) },
                BorderLayout.CENTER
            )
        }
    }

    private fun isIdeUsingDarkTheme(): Boolean {
        return EditorColorsManager.getInstance().isDarkEditor
    }

    /**
     * Load the bundled HTML file into the JCEF browser.
     */
    private fun loadWebUI(browser: JBCefBrowser, bridge: JcefBridge) {
        val htmlContent = buildFullHtml()
        browser.loadHTML(htmlContent)
        bridge.injectBridge()
        bridge.pushTheme(isIdeUsingDarkTheme())
        bridge.pushSettings(settings.state)
    }

    private fun scheduleAutoRefresh() {
        refreshAlarm.cancelAllRequests()
        refreshAlarm.addRequest({
            processAutoRefresh()
        }, 350)
    }

    private fun trackSchemaFileChange(event: VFileEvent) {
        val basePath = project.basePath ?: return
        if (!event.path.startsWith(basePath)) return
        val fileName = event.path.substringAfterLast('/')
        when {
            MigrationScanner.isMigrationFileName(fileName) -> pendingSqmRefresh = true
            MigrationScanner.isSchemaFileName(fileName) -> pendingSqRefresh = true
            event.path.endsWith(".sql") || event.path.endsWith(".ddl") -> {
                pendingSqmRefresh = true
                pendingSqRefresh = true
            }
        }
    }

    private fun processAutoRefresh() {
        val shouldRefreshSqm = pendingSqmRefresh
        val shouldRefreshSq = pendingSqRefresh
        pendingSqmRefresh = false
        pendingSqRefresh = false

        if (shouldRefreshSqm) {
            refreshData()
            return
        }

        if (!shouldRefreshSq) return

        val hasMigrations = ApplicationManager.getApplication().runReadAction(ThrowableComputable<Boolean, Throwable> {
            snapshotService.getSnapshotUnderReadAction().migrations.isNotEmpty()
        })

        if (hasMigrations) {
            syncPendingMigrationSuggestion()
        } else {
            refreshData()
        }
    }

    /**
     * Re-scan project files and push updated data to the web UI.
     */
    fun refreshData() {
        val bridge = bridge ?: return
        val requestId = refreshSequence.incrementAndGet()
        val validateOnRefresh = settings.state.validateOnRefresh
        val previousValidation = validationResult

        ReadAction.nonBlocking<RefreshPayload> {
            val snapshot = snapshotService.getSnapshotUnderReadAction()
            val baselineStatements = if (snapshot.migrations.isEmpty()) {
                snapshot.baselineStatements
            } else {
                schemaChangePromptService.getTimelineBaselineStatements(hasMigrations = true)
            }
            val refreshedSchemaVersions = parser.buildSchemaTimeline(baselineStatements, snapshot.migrations)
            val refreshedValidation = if (validateOnRefresh) {
                validator.validate(snapshot.migrations, refreshedSchemaVersions)
            } else {
                previousValidation
            }

            RefreshPayload(
                schemaVersions = refreshedSchemaVersions,
                validationResult = refreshedValidation,
                pendingSuggestion = schemaChangePromptService.getPendingMigrationSuggestion()
            )
        }
            .expireWith(this)
            .finishOnUiThread(ModalityState.any()) { payload ->
                if (requestId != refreshSequence.get()) return@finishOnUiThread

                schemaVersions = payload.schemaVersions
                validationResult = payload.validationResult

                bridge.pushSchemaData(schemaVersions)
                bridge.pushValidationData(validationResult)
                bridge.pushSettings(settings.state)
                bridge.pushMigrationDirectory()
                bridge.pushPendingMigrationSuggestion(payload.pendingSuggestion)
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    /**
     * Build the complete HTML page, inlining the stylesheet and every script into
     * the shell in `web/index.html`. JCEF's loadHTML gives the document no base
     * URL, so relative resource paths don't resolve — it all ships as one string.
     */
    private fun buildFullHtml(): String {
        val replacements = mapOf(
            "css" to loadResource("/web/styles.css"),
            "appJs" to loadResource("/web/app.js"),
            "sqlHighlightJs" to loadResource("/web/sql-highlight.js"),
            "timelineJs" to loadResource("/web/timeline.js"),
            "schemaDiffJs" to loadResource("/web/schema-diff.js"),
            "erDiagramJs" to loadResource("/web/er-diagram.js"),
            "searchJs" to loadResource("/web/search.js"),
            "exportJs" to loadResource("/web/export.js"),
            "createMigrationJs" to loadResource("/web/create-migration.js"),
            "headerIconBase64" to loadBinaryResourceBase64("/icons/panelIcon.png")
        )

        // Single pass, so injected CSS/JS is never itself rescanned for placeholders.
        return PLACEHOLDER_PATTERN.replace(loadResource("/web/index.html")) { match ->
            replacements[match.groupValues[1]] ?: match.value
        }
    }

    /**
     * Load a text resource file from the plugin's bundled resources.
     */
    private fun loadResource(path: String): String {
        return javaClass.getResourceAsStream(path)
            ?.bufferedReader()
            ?.readText()
            ?: "/* Resource not found: $path */"
    }

    private fun loadBinaryResourceBase64(path: String): String {
        return javaClass.getResourceAsStream(path)
            ?.use { Base64.getEncoder().encodeToString(it.readBytes()) }
            ?: ""
    }

    fun onSettingsChanged() {
        val bridge = bridge ?: return
        bridge.pushSettings(settings.state)
        bridge.pushMigrationDirectory()
        bridge.pushPendingMigrationSuggestion(schemaChangePromptService.getPendingMigrationSuggestion())
    }

    fun syncPendingMigrationSuggestion() {
        bridge?.pushPendingMigrationSuggestion(schemaChangePromptService.getPendingMigrationSuggestion())
    }

    fun openPendingMigrationComposer() {
        bridge?.openPendingMigrationComposer()
    }

    override fun dispose() {
        refreshAlarm.cancelAllRequests()
        panelManager.clearPanel(this)
        bridge?.dispose()
    }

    private companion object {
        val PLACEHOLDER_PATTERN = Regex("""\{\{(\w+)}}""")
        const val JCEF_UNSUPPORTED_MESSAGE =
            "<html><div style='text-align:center'>SQL Migrations is drawn with JCEF, the IDE's embedded browser, " +
                "which this IDE runtime doesn't provide.<br>Switch to a JetBrains Runtime with JCEF " +
                "(Help | Find Action | Choose Boot Java Runtime for the IDE), restart the IDE and reopen " +
                "this tool window.</div></html>"
    }
}
