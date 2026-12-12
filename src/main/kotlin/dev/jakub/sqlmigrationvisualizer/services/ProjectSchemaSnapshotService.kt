package dev.jakub.sqlmigrationvisualizer.services

import dev.jakub.sqlmigrationvisualizer.model.BaselineSchemaFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.parser.MigrationScanner
import dev.jakub.sqlmigrationvisualizer.parser.ScanImpact
import dev.jakub.sqlmigrationvisualizer.settings.VisualizerSettings
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent

data class ProjectSchemaSnapshot(
    val migrations: List<MigrationFile> = emptyList(),
    val baselineStatements: List<String> = emptyList(),
    val baselineFiles: List<BaselineSchemaFile> = emptyList()
)

@Service(Service.Level.PROJECT)
class ProjectSchemaSnapshotService(
    private val project: Project
) : Disposable {

    private val scanner = MigrationScanner(project) { VisualizerSettings.getInstance(project).configuredMigrationDirectories() }
    private val lock = Any()

    @Volatile
    private var migrationsDirty = true

    @Volatile
    private var baselineDirty = true

    @Volatile
    private var cachedMigrations: List<MigrationFile> = emptyList()

    @Volatile
    private var cachedBaselineStatements: List<String> = emptyList()

    @Volatile
    private var cachedBaselineFiles: List<BaselineSchemaFile> = emptyList()

    init {
        project.messageBus.connect(this).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    synchronized(lock) {
                        events.forEach(::invalidateForEvent)
                    }
                }
            }
        )
    }

    fun invalidate() {
        synchronized(lock) {
            migrationsDirty = true
            baselineDirty = true
        }
    }

    fun getSnapshot(): ProjectSchemaSnapshot =
        ApplicationManager.getApplication().runReadAction(ThrowableComputable<ProjectSchemaSnapshot, Throwable> {
            getSnapshotUnderReadAction()
        })

    fun getSnapshotUnderReadAction(): ProjectSchemaSnapshot {
        if (!migrationsDirty && !baselineDirty) {
            return ProjectSchemaSnapshot(
                migrations = cachedMigrations,
                baselineStatements = cachedBaselineStatements,
                baselineFiles = cachedBaselineFiles
            )
        }

        synchronized(lock) {
            if (migrationsDirty) {
                cachedMigrations = scanner.scanMigrations()
                migrationsDirty = false
            }
            if (baselineDirty) {
                cachedBaselineFiles = scanner.scanBaselineSchemaFiles()
                cachedBaselineStatements = cachedBaselineFiles.flatMap { it.createStatements }
                baselineDirty = false
            }
            return ProjectSchemaSnapshot(
                migrations = cachedMigrations,
                baselineStatements = cachedBaselineStatements,
                baselineFiles = cachedBaselineFiles
            )
        }
    }

    fun findRelatedSchemaFile(tableName: String, columnName: String? = null): String? =
        ApplicationManager.getApplication().runReadAction(ThrowableComputable<String?, Throwable> {
            val snapshot = getSnapshotUnderReadAction()
            val normalizedTable = tableName.trim().lowercase()
            if (normalizedTable.isEmpty()) return@ThrowableComputable null

            val directMatches = snapshot.baselineFiles.filter { file ->
                file.createStatements.any { statement ->
                    Regex(
                        """CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?[`"\[]?${Regex.escape(tableName)}[`"\]]?(?:\s|\()""",
                        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                    ).containsMatchIn(statement)
                }
            }
            if (directMatches.isEmpty()) return@ThrowableComputable null

            val normalizedColumn = columnName?.trim()?.lowercase().orEmpty()
            val preferredMatch = directMatches.firstOrNull { file ->
                normalizedColumn.isNotEmpty() &&
                    Regex("""\b${Regex.escape(columnName!!.trim())}\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(file.rawContent)
            }
            preferredMatch?.filePath ?: directMatches.first().filePath
        })

    private fun invalidateForEvent(event: VFileEvent) {
        val impact = impactOf(event) ?: return
        if (impact.migrations) migrationsDirty = true
        if (impact.baseline) baselineDirty = true
    }

    /**
     * What [event] makes stale in this project, the *Additional migration directories* included.
     * The panel's auto-refresh asks the same question: until 1.6.3 it left those directories out,
     * so a migration added or edited in one outside the project reached the cache but never the
     * timeline, until something else refreshed it.
     */
    internal fun impactOf(event: VFileEvent): ScanImpact? {
        val basePath = project.basePath ?: return null
        val extraRoots = MigrationScanner.extraMigrationRoots(
            basePath,
            VisualizerSettings.getInstance(project).configuredMigrationDirectories()
        )
        return scanImpactOf(event, basePath, extraRoots)
    }

    override fun dispose() = Unit

    companion object {
        /**
         * What [event] makes stale in a project at [basePath]. A move or a rename counts
         * at both ends: a migration renamed to `notes.txt`, or moved out of the project,
         * has to leave the cache just as one arriving has to enter it.
         */
        internal fun scanImpactOf(event: VFileEvent, basePath: String, extraRoots: List<String> = emptyList()): ScanImpact {
            val isDirectory = (event as? VFileCreateEvent)?.isDirectory ?: (event.file?.isDirectory == true)
            val paths = when {
                event is VFileMoveEvent -> listOf(event.oldPath, event.newPath)
                // propertyName rather than isRename: isRename is experimental API before 2026.1.
                event is VFilePropertyChangeEvent && event.propertyName == VirtualFile.PROP_NAME -> listOf(event.oldPath, event.newPath)
                event is VFilePropertyChangeEvent && isDirectory -> emptyList()
                else -> listOf(event.path)
            }
            return paths.fold(ScanImpact()) { impact, path ->
                impact + MigrationScanner.scanImpactOf(basePath, path, isDirectory, extraRoots)
            }
        }
    }
}
