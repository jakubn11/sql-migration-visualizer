package dev.jakub.sqlmigrationvisualizer.ui

import dev.jakub.sqlmigrationvisualizer.generator.MigrationGenerator
import dev.jakub.sqlmigrationvisualizer.generator.SqlDialect
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.PendingMigrationSuggestion
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.ValidationResult
import dev.jakub.sqlmigrationvisualizer.parser.MigrationScanner
import dev.jakub.sqlmigrationvisualizer.services.ProjectSchemaSnapshotService
import dev.jakub.sqlmigrationvisualizer.settings.VisualizerSettings
import dev.jakub.sqlmigrationvisualizer.util.MigrationFileNaming
import dev.jakub.sqlmigrationvisualizer.util.MigrationDirectoryDetector
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandlerAdapter
import java.io.File

/**
 * Manages bidirectional communication between Kotlin and the JCEF-rendered web UI.
 *
 * Kotlin → JS: Pushes schema data as JSON via executeJavaScript()
 * JS → Kotlin: Receives commands via JBCefJSQuery callbacks (e.g., "open file", "validate")
 */
class JcefBridge(
    private val project: Project,
    private val browser: JBCefBrowserBase
) {
    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
    }

    // Query objects for JS→Kotlin communication
    private val openFileQuery = JBCefJSQuery.create(browser)
    private val requestRefreshQuery = JBCefJSQuery.create(browser)
    private val generateMigrationQuery = JBCefJSQuery.create(browser)
    private val saveMigrationQuery = JBCefJSQuery.create(browser)
    private val saveFileQuery = JBCefJSQuery.create(browser)
    private val createMigrationQuery = JBCefJSQuery.create(browser)
    private val browseDirectoryQuery = JBCefJSQuery.create(browser)
    private val deleteMigrationQuery = JBCefJSQuery.create(browser)
    private val renumberMigrationQuery = JBCefJSQuery.create(browser)
    private val saveErLayoutQuery = JBCefJSQuery.create(browser)
    private val dismissPendingMigrationQuery = JBCefJSQuery.create(browser)
    private val openRelatedSchemaSourceQuery = JBCefJSQuery.create(browser)
    private val saveDiffSelectionQuery = JBCefJSQuery.create(browser)

    private val migrationGenerator = MigrationGenerator()
    private val settings = VisualizerSettings.getInstance(project)
    private val schemaChangePromptService = project.getService(dev.jakub.sqlmigrationvisualizer.watcher.SchemaChangePromptService::class.java)
    private val snapshotService = project.getService(ProjectSchemaSnapshotService::class.java)

    var onRefreshRequested: (() -> Unit)? = null
    var schemaVersions: List<SchemaVersion> = emptyList()
    private var validationResult: ValidationResult = ValidationResult(true, emptyList(), "Not yet validated")
    private var pendingSuggestion: PendingMigrationSuggestion = PendingMigrationSuggestion()
    private var settingsState: VisualizerSettings.State = VisualizerSettings.State()
    @Volatile private var appearance: IdeAppearance? = null

    init {
        setupQueryHandlers()
    }

    /**
     * Set up JS→Kotlin callback handlers.
     */
    private fun setupQueryHandlers() {
        // Handle "open file" requests from JavaScript
        openFileQuery.addHandler { filePath ->
            try {
                // Opening only reads, and an Additional migration directory outside the project
                // puts its migrations on the timeline: their Open was refused until 1.6.2.
                // Writes (save, delete, renumber) stay inside the project.
                require(
                    MigrationScanner.isOpenable(project.basePath, settings.configuredMigrationDirectories(), filePath)
                ) { "Path is outside the project and its migration directories: $filePath" }
                openFileInEditor(filePath)
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle refresh requests from JavaScript
        // The toolbar's Refresh is the user saying the panel is out of date: read the
        // files again instead of trusting the cached scan, those outside the project from disk.
        requestRefreshQuery.addHandler { _ ->
            snapshotService.refreshExtraRootsFromDisk { onRefreshRequested?.invoke() }
            JBCefJSQuery.Response("ok")
        }

        // Handle migration generation requests
        generateMigrationQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val fromVersion = params.requireVersion("fromVersion")
                val toVersion = params.requireVersion("toVersion")

                val fromSchema = schemaVersions.find { it.version == fromVersion }
                val toSchema = schemaVersions.find { it.version == toVersion }

                if (fromSchema != null && toSchema != null) {
                    val sql = migrationGenerator.generateMigration(fromSchema, toSchema, selectedDialect())
                    JBCefJSQuery.Response(sql)
                } else {
                    JBCefJSQuery.Response(null, 0, "Schema version not found")
                }
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle save migration file requests
        saveMigrationQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val filePath = params["filePath"]!!.jsonPrimitive.content
                val content = params["content"]!!.jsonPrimitive.content
                val openAfterSave = params["openAfterSave"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true
                requireWithinProject(filePath)

                var savedFile: VirtualFile? = null
                runFileAction(
                    onSuccess = "__onMigrationSaved",
                    onFailure = "__onMigrationSaveError",
                    successArgument = filePath,
                    afterSuccess = {
                        savedFile?.takeIf { openAfterSave }?.let { OpenFileDescriptor(project, it).navigate(true) }
                        schemaChangePromptService.checkPendingSuggestionAfterSave()
                        onRefreshRequested?.invoke()
                    }
                ) {
                    undoableCommand("Save Migration ${File(filePath).name}") {
                        savedFile = writeUtf8FileUndoably(filePath, content)
                    }
                }
                JBCefJSQuery.Response(filePath)
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle generic file save requests (for export)
        saveFileQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val fileName = params["fileName"]!!.jsonPrimitive.content
                val content = params["content"]!!.jsonPrimitive.content
                val encoding = params["encoding"]?.jsonPrimitive?.content ?: "utf8"

                ApplicationManager.getApplication().invokeLater {
                    val frame = java.awt.Frame.getFrames().firstOrNull()
                    val dialog = java.awt.FileDialog(frame, "Save As", java.awt.FileDialog.SAVE)
                    dialog.file = fileName
                    dialog.isVisible = true
                    val dir = dialog.directory
                    val file = dialog.file
                    if (dir != null && file != null) {
                        val dest = File(dir, file)
                        // The native dialog already showed where the file goes, so only a failure needs a word.
                        MigrationFileActions.reportOutcome(
                            action = {
                                WriteAction.run<Throwable> {
                                    if (encoding == "base64") {
                                        writeBinaryFile(dest.absolutePath, java.util.Base64.getDecoder().decode(content))
                                    } else {
                                        writeUtf8File(dest.absolutePath, content)
                                    }
                                }
                            },
                            onSuccess = {},
                            onFailure = { message -> callPage("__onFileSaveFailed", message) }
                        )
                    }
                }
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle create migration file requests
        createMigrationQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val version = params.requireVersion("version")
                val directory = params["directory"]!!.jsonPrimitive.content
                val content = params["content"]!!.jsonPrimitive.content
                val name = params["name"]?.jsonPrimitive?.content
                val extension = params["extension"]?.jsonPrimitive?.content
                    ?.trim()
                    ?.removePrefix(".")
                    ?.lowercase()
                    ?.takeIf { it.matches(Regex("""[a-z0-9]+""")) }
                    ?: detectPreferredMigrationExtension()
                requireWithinProject(directory)

                val fileName = MigrationFileNaming.buildFileName(
                    pattern = effectiveFileNamePattern(settings.state),
                    version = version,
                    name = name,
                    extension = extension
                )
                // A dotted version only survives in Flyway's V<version>__<name> form; in
                // `1.2.sql` or `1.2_name.sql` it would read back as version 1.
                if (!version.isSinglePart && MigrationScanner.parseMigrationVersion(fileName) != version) {
                    throw IllegalArgumentException(
                        "$fileName would be read back as a different version. Use a whole number, or set the " +
                            "file name pattern to Flyway's V{version}__{name} to keep $version."
                    )
                }
                val filePath = File(directory, fileName).absolutePath

                var createdFile: VirtualFile? = null
                runFileAction(
                    onSuccess = "__onMigrationCreated",
                    onFailure = "__onCreateMigrationError",
                    successArgument = filePath,
                    afterSuccess = {
                        settings.rememberMigrationDirectory(directory)
                        settingsState = settings.state
                        createdFile?.takeIf { settings.state.autoOpenCreatedMigration }
                            ?.let { OpenFileDescriptor(project, it).navigate(true) }
                        // Re-evaluate the pending suggestion state — the new migration may
                        // capture the schema changes that were being suggested. Without
                        // this, the pending card stays until the next explicit save.
                        schemaChangePromptService.checkPendingSuggestionAfterSave()
                        onRefreshRequested?.invoke()
                    }
                ) {
                    undoableCommand("Create Migration $fileName") {
                        createdFile = writeUtf8FileUndoably(filePath, content)
                    }
                }
                JBCefJSQuery.Response(filePath)
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle browse directory requests
        browseDirectoryQuery.addHandler { currentDir ->
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
                    .withTitle("Select Migration Directory")
                val startPath = currentDir.trim().ifEmpty { project.basePath.orEmpty() }
                val startDirectory = LocalFileSystem.getInstance()
                    .findFileByPath(FileUtil.toSystemIndependentName(startPath))
                val selected = FileChooser.chooseFile(descriptor, project, startDirectory)
                if (selected != null && selected.isDirectory) {
                    executeJavaScript(
                        "window.__onDirectorySelected && window.__onDirectorySelected(${File(selected.path).absolutePath.asJsStringLiteral()});",
                        "bridge://dir"
                    )
                }
            }
            JBCefJSQuery.Response("ok")
        }

        // Handle delete migration file requests
        deleteMigrationQuery.addHandler { filePath ->
            try {
                requireWithinProject(filePath)
                runFileAction(
                    onSuccess = "__onMigrationDeleted",
                    onFailure = "__onMigrationDeleteFailed",
                    successArgument = filePath,
                    afterSuccess = { onRefreshRequested?.invoke() }
                ) {
                    undoableCommand("Delete Migration ${File(filePath).name}") {
                        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(filePath)
                            ?: throw IllegalStateException("Migration file not found: $filePath")
                        MigrationFileActions.delete(project, virtualFile, this@JcefBridge)
                    }
                }
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        // Handle renumber-duplicate-migration requests (quick-fix on DUPLICATE_VERSION issues)
        renumberMigrationQuery.addHandler { filePath ->
            try {
                requireWithinProject(filePath)
                val newVersion = MigrationFileNaming.nextFreeVersion(schemaVersions.map { it.version })
                runFileAction(
                    onSuccess = "__onMigrationRenumbered",
                    onFailure = "__onMigrationRenumberFailed",
                    successArgument = filePath,
                    afterSuccess = { onRefreshRequested?.invoke() }
                ) {
                    undoableCommand("Renumber Migration ${File(filePath).name}") {
                        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(filePath)
                            ?: throw IllegalStateException("Migration file not found: $filePath")
                        MigrationFileActions.renumber(virtualFile, newVersion, this@JcefBridge)
                    }
                }
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        saveErLayoutQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val version = params["version"]!!.jsonPrimitive.content
                val positions = params["positions"]!!.jsonObject.mapValues { (_, value) ->
                    val point = value.jsonObject
                    VisualizerSettings.ErTablePosition(
                        x = point["x"]!!.jsonPrimitive.content.toDouble(),
                        y = point["y"]!!.jsonPrimitive.content.toDouble()
                    )
                }
                settings.saveErLayout(version, positions)
                settingsState = settings.state
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        dismissPendingMigrationQuery.addHandler { _ ->
            try {
                schemaChangePromptService.dismissPendingSuggestion()
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        openRelatedSchemaSourceQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val tableName = params["tableName"]!!.jsonPrimitive.content
                val columnName = params["columnName"]?.jsonPrimitive?.content
                val filePath = snapshotService.findRelatedSchemaFile(tableName, columnName)
                    ?: return@addHandler JBCefJSQuery.Response(null, 0, "No related schema file found for $tableName")
                openFileInEditor(filePath)
                JBCefJSQuery.Response(filePath)
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }

        saveDiffSelectionQuery.addHandler { jsonStr ->
            try {
                val params = Json.parseToJsonElement(jsonStr).jsonObject
                val fromVersion = params["fromVersion"]!!.jsonPrimitive.content
                val toVersion = params["toVersion"]!!.jsonPrimitive.content
                settings.saveDiffSelection(fromVersion, toVersion)
                settingsState = settings.state
                JBCefJSQuery.Response("ok")
            } catch (e: Exception) {
                JBCefJSQuery.Response(null, 0, "Error: ${e.message}")
            }
        }
    }

    /**
     * Wait for the page to load, then inject the bridge functions
     * and push the initial data.
     */
    fun injectBridge() {
        browser.jbCefClient.addLoadHandler(object : CefLoadHandlerAdapter() {
            override fun onLoadEnd(cefBrowser: CefBrowser?, frame: CefFrame?, httpStatusCode: Int) {
                if (frame?.isMain == true) {
                    // Inject the bridge functions
                    val bridgeJs = buildBridgeFunctions()
                    cefBrowser?.executeJavaScript(bridgeJs, "bridge://init", 0)

                    // A theme pushed before the page finished loading was set on the
                    // document this one replaced; the page itself starts out dark.
                    appearance?.let(::pushTheme)
                    pushSchemaData(this@JcefBridge.schemaVersions)
                    pushValidationData(this@JcefBridge.validationResult)
                    pushSettings(this@JcefBridge.settingsState)
                    pushPendingMigrationSuggestion(this@JcefBridge.pendingSuggestion)
                    pushMigrationDirectory()
                }
            }
        }, browser.cefBrowser)
    }

    /**
     * Creates JavaScript bridge functions that JS code can call to communicate
     * with Kotlin.
     */
    private fun buildBridgeFunctions(): String {
        val openFileJs = openFileQuery.inject("filePath")
        val refreshJs = requestRefreshQuery.inject("''")
        val generateMigrationJs = generateMigrationQuery.inject("json",
            "function(response) { window.__onMigrationGenerated && window.__onMigrationGenerated(response); }",
            "function(errCode, errMsg) { console.error('[Bridge] Generate migration error:', errMsg); }"
        )
        val saveMigrationJs = saveMigrationQuery.inject("json",
            "function(response) { console.log('[Bridge] Migration save queued'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Save migration error:', errMsg); window.__onMigrationSaveError && window.__onMigrationSaveError(errMsg); }"
        )
        val saveFileJs = saveFileQuery.inject("json",
            "function(response) { console.log('[Bridge] File saved'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Save file error:', errMsg); window.__onFileSaveFailed && window.__onFileSaveFailed(errMsg); }"
        )
        val createMigrationJs = createMigrationQuery.inject("json",
            "function(response) { console.log('[Bridge] Migration create queued'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Create migration error:', errMsg); window.__onCreateMigrationError && window.__onCreateMigrationError(errMsg); }"
        )
        val browseDirectoryJs = browseDirectoryQuery.inject("currentDir",
            "function(response) { console.log('[Bridge] Directory browsed'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Browse directory error:', errMsg); }"
        )
        val deleteMigrationJs = deleteMigrationQuery.inject("filePath",
            "function(response) { console.log('[Bridge] Migration delete queued'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Delete migration error:', errMsg); window.__onMigrationDeleteFailed && window.__onMigrationDeleteFailed(errMsg); }"
        )
        val renumberMigrationJs = renumberMigrationQuery.inject("filePath",
            "function(response) { console.log('[Bridge] Migration renumber queued'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Renumber migration error:', errMsg); window.__onMigrationRenumberFailed && window.__onMigrationRenumberFailed(errMsg); }"
        )
        val saveErLayoutJs = saveErLayoutQuery.inject("json",
            "function(response) { console.log('[Bridge] ER layout saved'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Save ER layout error:', errMsg); }"
        )
        val dismissPendingMigrationJs = dismissPendingMigrationQuery.inject("''",
            "function(response) { console.log('[Bridge] Pending migration dismissed'); window.__onPendingMigrationDismissed && window.__onPendingMigrationDismissed(); }",
            "function(errCode, errMsg) { console.error('[Bridge] Dismiss pending migration error:', errMsg); }"
        )
        val openRelatedSchemaSourceJs = openRelatedSchemaSourceQuery.inject("json",
            "function(response) { console.log('[Bridge] Related schema source opened'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Open related schema source error:', errMsg); window.__onRelatedSchemaOpenFailed && window.__onRelatedSchemaOpenFailed(errMsg); }"
        )
        val saveDiffSelectionJs = saveDiffSelectionQuery.inject("json",
            "function(response) { console.log('[Bridge] Diff selection saved'); }",
            "function(errCode, errMsg) { console.error('[Bridge] Save diff selection error:', errMsg); }"
        )

        return """
            window.__bridge = {
                openFile: function(filePath) {
                    $openFileJs
                },
                requestRefresh: function() {
                    $refreshJs
                },
                generateMigration: function(json) {
                    $generateMigrationJs
                },
                saveMigration: function(json) {
                    $saveMigrationJs
                },
                saveFile: function(json) {
                    $saveFileJs
                },
                createMigration: function(json) {
                    $createMigrationJs
                },
                browseDirectory: function(currentDir) {
                    $browseDirectoryJs
                },
                deleteMigration: function(filePath) {
                    $deleteMigrationJs
                },
                renumberMigration: function(filePath) {
                    $renumberMigrationJs
                },
                saveErLayout: function(json) {
                    $saveErLayoutJs
                },
                dismissPendingMigration: function() {
                    $dismissPendingMigrationJs
                },
                openRelatedSchemaSource: function(json) {
                    $openRelatedSchemaSourceJs
                },
                saveDiffSelection: function(json) {
                    $saveDiffSelectionJs
                }
            };
            console.log('[Bridge] Kotlin bridge injected');
        """.trimIndent()
    }

    /**
     * Push schema version data to the JavaScript layer.
     */
    fun pushSchemaData(schemaVersions: List<SchemaVersion>) {
        this.schemaVersions = schemaVersions
        pushJsonPayload("window.__onSchemaData", json.encodeToString(schemaVersions), "bridge://data")
    }

    fun pushPendingMigrationSuggestion(suggestion: PendingMigrationSuggestion) {
        pendingSuggestion = suggestion
        pushJsonPayload("window.__onPendingMigrationData", json.encodeToString(suggestion), "bridge://pending-migration")
    }

    /**
     * Push validation results to the JavaScript layer.
     */
    fun pushValidationData(validationResult: ValidationResult) {
        this.validationResult = validationResult
        pushJsonPayload("window.__onValidationData", json.encodeToString(validationResult), "bridge://validation")
    }

    /**
     * Open a file in the IDE editor by its path.
     */
    private fun openFileInEditor(filePath: String) {
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(filePath) ?: return
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            OpenFileDescriptor(project, virtualFile).navigate(true)
        }
    }

    /**
     * Push settings to the JavaScript layer.
     */
    fun pushSettings(settings: VisualizerSettings.State) {
        settingsState = settings
        // The web UI previews file names, so it gets the pattern new files are actually named with.
        val webState = settings.copy(migrationFileNamePattern = effectiveFileNamePattern(settings))
        pushJsonPayload("window.__onSettingsChanged", VisualizerSettings.webUiJson(webState), "bridge://settings")
    }

    private fun effectiveFileNamePattern(settings: VisualizerSettings.State): String =
        MigrationFileNaming.effectivePattern(
            settings.migrationFileNamePattern,
            schemaVersions.mapNotNull { it.migrationFile?.fileName }
        )

    /**
     * Push the theme to the JavaScript layer: dark or light, and the IDE's panel colours and fonts as
     * CSS custom properties on the root element. Properties from an earlier theme are removed first.
     */
    fun pushTheme(appearance: IdeAppearance) {
        this.appearance = appearance
        val theme = if (appearance.isDark) "dark" else "light"
        val variables = appearance.cssVariables()
        val setProperties = variables.entries.joinToString("") { (name, value) ->
            "root.style.setProperty(${name.asJsStringLiteral()}, ${value.asJsStringLiteral()}); "
        }
        executeJavaScript(
            "(function() { " +
            "var root = document.documentElement; " +
            "root.setAttribute('data-theme', '$theme'); " +
            "for (var i = root.style.length - 1; i >= 0; i--) { " +
            "  var name = root.style[i]; if (name.indexOf('--') === 0) root.style.removeProperty(name); " +
            "} " +
            setProperties +
            "if (window.ERDiagramModule && window.ERDiagramModule.applyTheme) { " +
            "  window.ERDiagramModule.applyTheme(); " +
            "} " +
            "})();",
            "bridge://theme"
        )
    }

    /**
     * Push the default migration directory to JavaScript.
     */
    fun pushMigrationDirectory() {
        val dir = detectMigrationDirectory()
        executeJavaScript(
            "window.__defaultMigrationDir = ${dir.asJsStringLiteral()};",
            "bridge://dir"
        )
    }

    /** Runs one of the panel's own actions, for the tool window's title bar. */
    fun runPanelAction(action: PanelAction) {
        executeJavaScript(
            "window.AppActions && window.AppActions.runHostAction(${action.jsName.asJsStringLiteral()});",
            "bridge://panel-action"
        )
    }

    fun openPendingMigrationComposer() {
        executeJavaScript(
            "window.AppActions && window.AppActions.openMigrationComposer();",
            "bridge://pending-open"
        )
    }

    private fun detectMigrationDirectory(): String {
        return MigrationDirectoryDetector.detect(
            basePath = project.basePath,
            preferredDirectory = settings.state.defaultMigrationDirectory,
            existingMigrationPaths = schemaVersions.mapNotNull { schemaVersion ->
                schemaVersion.migrationFile?.filePath
            },
            configuredDirectories = settings.configuredMigrationDirectories()
        )
    }

    private fun detectPreferredMigrationExtension(): String =
        MigrationScanner.detectPreferredMigrationExtension(
            schemaVersions.mapNotNull { schemaVersion -> schemaVersion.migrationFile?.filePath }
        )

    private fun selectedDialect(): SqlDialect =
        SqlDialect.fromId(settings.state.preferredSqlDialect)

    private fun pushJsonPayload(callbackName: String, payload: String, source: String) {
        executeJavaScript(
            "$callbackName && $callbackName(${payload.asJsStringLiteral()});",
            source
        )
    }

    private fun executeJavaScript(script: String, source: String) {
        if (browser.isDisposed) return
        browser.cefBrowser.executeJavaScript(script, source, 0)
    }

    /**
     * Paths arriving from the JS layer may only address files inside the open project.
     * Canonicalises both sides first: a plain prefix check treats `/foo-other` as living
     * under `/foo`, and leaves `..` segments unresolved.
     *
     * Not applied to the export path — there the destination comes from the user's own
     * Save As dialog, and saving an export outside the project is the point.
     */
    private fun requireWithinProject(path: String) {
        val basePath = project.basePath ?: throw IllegalStateException("Project has no base path")
        val base = File(basePath).canonicalFile
        var cursor: File? = File(path).canonicalFile
        while (cursor != null) {
            if (cursor == base) return
            cursor = cursor.parentFile
        }
        throw IllegalArgumentException("Path is outside the project: $path")
    }

    private fun undoableCommand(name: String, action: () -> Unit) =
        MigrationFileActions.undoableCommand(project, name, action)

    /** Writes [content] to the file at [filePath], creating it if needed. Call inside [undoableCommand]. */
    private fun writeUtf8FileUndoably(filePath: String, content: String): VirtualFile {
        val ioFile = File(filePath)
        val parentPath = ioFile.parent ?: throw IllegalArgumentException("Parent directory not found for $filePath")
        val parentDir = VfsUtil.createDirectoryIfMissing(parentPath)
            ?: throw IllegalStateException("Unable to create directory $parentPath")
        val virtualFile = parentDir.findChild(ioFile.name) ?: parentDir.createChildData(this, ioFile.name)
        MigrationFileActions.write(virtualFile, content)
        return virtualFile
    }

    /**
     * Runs a file action on the EDT, where writes have to happen, and calls back the page once its
     * outcome is known: `window.<onSuccess>([successArgument])` or `window.<onFailure>(message)`.
     * The query itself has long returned by then, so its own response says nothing about the write.
     */
    private fun runFileAction(
        onSuccess: String,
        onFailure: String,
        successArgument: String,
        afterSuccess: () -> Unit = {},
        action: () -> Unit
    ) {
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            MigrationFileActions.reportOutcome(
                action,
                onSuccess = {
                    callPage(onSuccess, successArgument)
                    afterSuccess()
                },
                onFailure = { message -> callPage(onFailure, message) }
            )
        }
    }

    private fun callPage(callback: String, argument: String) {
        executeJavaScript("window.$callback && window.$callback(${argument.asJsStringLiteral()});", "bridge://file-action")
    }

    private fun writeUtf8File(filePath: String, content: String): VirtualFile {
        val ioFile = File(filePath)
        val parentPath = ioFile.parent ?: throw IllegalArgumentException("Parent directory not found for $filePath")
        val parentDir = VfsUtil.createDirectoryIfMissing(parentPath)
            ?: throw IllegalStateException("Unable to create directory $parentPath")
        val virtualFile = parentDir.findChild(ioFile.name) ?: parentDir.createChildData(this, ioFile.name)
        VfsUtil.saveText(virtualFile, content)
        return virtualFile
    }

    private fun writeBinaryFile(filePath: String, content: ByteArray): VirtualFile {
        val ioFile = File(filePath)
        val parentPath = ioFile.parent ?: throw IllegalArgumentException("Parent directory not found for $filePath")
        val parentDir = VfsUtil.createDirectoryIfMissing(parentPath)
            ?: throw IllegalStateException("Unable to create directory $parentPath")
        val virtualFile = parentDir.findChild(ioFile.name) ?: parentDir.createChildData(this, ioFile.name)
        virtualFile.setBinaryContent(content)
        return virtualFile
    }

    private fun JsonObject.requireVersion(key: String): MigrationVersion {
        val text = this[key]?.jsonPrimitive?.content ?: throw IllegalArgumentException("Missing $key")
        return MigrationVersion.parse(text) ?: throw IllegalArgumentException("Not a migration version: $text")
    }

    private fun String.asJsStringLiteral(): String =
        buildString(length + 2) {
            append('\'')
            this@asJsStringLiteral.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '\'' -> append("\\'")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    else -> append(ch)
                }
            }
            append('\'')
        }

    fun dispose() {
        openFileQuery.dispose()
        requestRefreshQuery.dispose()
        generateMigrationQuery.dispose()
        saveMigrationQuery.dispose()
        saveFileQuery.dispose()
        createMigrationQuery.dispose()
        browseDirectoryQuery.dispose()
        deleteMigrationQuery.dispose()
        renumberMigrationQuery.dispose()
        saveErLayoutQuery.dispose()
        dismissPendingMigrationQuery.dispose()
        openRelatedSchemaSourceQuery.dispose()
        saveDiffSelectionQuery.dispose()
    }
}
