package dev.jakub.sqlmigrationvisualizer.parser

import dev.jakub.sqlmigrationvisualizer.model.BaselineSchemaFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.util.MigrationFileNaming
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileVisitor
import java.io.File

/** Which of the two scans a changed path makes stale. */
internal data class ScanImpact(val migrations: Boolean = false, val baseline: Boolean = false) {
    operator fun plus(other: ScanImpact): ScanImpact =
        ScanImpact(migrations || other.migrations, baseline || other.baseline)
}

/**
 * Scans the project for versioned migration files and baseline schema files.
 * Supports SQLDelight conventions as well as common generic SQL migration layouts.
 */
class MigrationScanner(
    private val project: Project,
    /** The *Additional migration directories* setting, read at each scan. */
    private val additionalMigrationDirectories: () -> List<String> = { emptyList() }
) {

    companion object {
        private val migrationPatterns = listOf(
            Regex("""^(\d+)\.(sqm|sql)$""", RegexOption.IGNORE_CASE),
            Regex("""^(\d+)[._-].+\.(sqm|sql)$""", RegexOption.IGNORE_CASE),
            Regex("""^[Vv](\d+(?:[._]\d+)*)__.+\.(sqm|sql)$""", RegexOption.IGNORE_CASE)
        )
        // Flyway's other file kinds: repeatable (R__), undo (U1__) and baseline (B1__)
        // migrations. They aren't versioned steps of the timeline, and reading them as
        // baseline schema files would fold an undo's DROP TABLE into version 0.
        private val otherFlywayFilePattern =
            Regex("""^(?:R|[UB]\d+(?:[._]\d+)*)__.+\.(sqm|sql)$""", RegexOption.IGNORE_CASE)
        // golang-migrate's down scripts (`000002_x.down.sql`). Read as steps, their DROPs
        // ran after the matching `.up.sql`, which also showed up as a duplicate version.
        private val downMigrationFilePattern = Regex("""^.+\.down\.(sqm|sql)$""", RegexOption.IGNORE_CASE)
        // goose (`-- +goose Up` / `-- +goose Down`) and dbmate (`-- migrate:up` /
        // `-- migrate:down`) keep both directions in one file, each marker on a comment line.
        private val upMarker =
            Regex("""^[ \t]*--[ \t]*(?:\+goose[ \t]+up|migrate:up)(?:[ \t].*)?$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        private val downMarker =
            Regex("""^[ \t]*--[ \t]*(?:\+goose[ \t]+down|migrate:down)(?:[ \t].*)?$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        private val schemaExtensions = setOf("sq", "sql", "ddl")

        internal fun parseMigrationVersion(fileName: String): MigrationVersion? =
            if (isNonTimelineFileName(fileName)) null else migrationPatterns.firstNotNullOfOrNull { pattern ->
                pattern.matchEntire(fileName)?.groupValues?.getOrNull(1)?.let(MigrationVersion::parse)
            }

        internal fun isMigrationFileName(fileName: String): Boolean =
            parseMigrationVersion(fileName) != null

        internal fun isSchemaFileName(fileName: String): Boolean {
            val extension = fileName.substringAfterLast('.', "").lowercase()
            return extension in schemaExtensions && !isMigrationFileName(fileName) &&
                !isNonTimelineFileName(fileName)
        }

        /** Migration-tool files that are neither timeline steps nor schema files. */
        private fun isNonTimelineFileName(fileName: String): Boolean =
            otherFlywayFilePattern.matches(fileName) || downMigrationFilePattern.matches(fileName)

        /**
         * The part of a migration file that moves the schema forward: everything before a
         * goose or dbmate down marker, and after the up marker when there is one.
         */
        internal fun upSection(content: String): String {
            val start = upMarker.find(content)?.range?.last?.plus(1) ?: 0
            val end = downMarker.find(content, start)?.range?.first ?: content.length
            return content.substring(start, end)
        }

        /** [fileName] as a timeline step, or null when it isn't one. */
        internal fun migrationFileOf(filePath: String, fileName: String, content: String, editable: Boolean): MigrationFile? {
            val version = parseMigrationVersion(fileName) ?: return null
            return MigrationFile(
                version = version,
                filePath = filePath,
                fileName = fileName,
                statements = parseStatements(upSection(content)),
                rawContent = content,
                editable = editable
            )
        }

        /**
         * The down script beside [upFile] named exactly as [MigrationFileNaming.downTwinName] gives it, if
         * there is one. Deleting an up script from the panel deletes this file too, so nothing looser matches.
         */
        internal fun downTwinOf(upFile: VirtualFile): VirtualFile? {
            val twinName = MigrationFileNaming.downTwinName(upFile.name) ?: return null
            return upFile.parent?.children?.firstOrNull { !it.isDirectory && it.name == twinName }
        }

        /** Timeline order: by version, and equal versions by file name, then path, so a folder walk's order never shows. */
        internal val timelineOrder: Comparator<MigrationFile> =
            compareBy<MigrationFile> { it.version }.thenBy { it.fileName }.thenBy { it.filePath }

        // Build output, dependencies, and hidden directories such as .git, .gradle and .idea.
        internal fun isSkippedDirectoryName(name: String): Boolean =
            name == "build" || name == "node_modules" || name.startsWith(".")

        /**
         * What a created, changed, moved, renamed or deleted [path] makes stale. A file
         * counts by its name. A directory takes every file below it along, and those
         * files get no events of their own — so it counts for both scans, unless it
         * lies somewhere the scans never look.
         */
        internal fun scanImpactOf(
            basePath: String,
            path: String,
            isDirectory: Boolean,
            extraRoots: List<String> = emptyList()
        ): ScanImpact = projectScanImpactOf(basePath, path, isDirectory) + extraRootImpactOf(path, isDirectory, extraRoots)

        /**
         * The *Additional migration directories* the project walk would miss: outside
         * the project, or under a directory it skips (`build/`, `node_modules/`, a
         * dot-folder). A relative entry is from the project root. A folder the walk
         * already reaches is left out, so its migrations aren't read twice.
         */
        internal fun extraMigrationRoots(basePath: String?, configured: List<String>): List<String> =
            configured.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { entry ->
                    val file = File(entry)
                    val resolved = if (file.isAbsolute || basePath.isNullOrBlank()) file else File(basePath, entry)
                    FileUtil.toSystemIndependentName(resolved.normalize().path).trimEnd('/')
                }
                .filter { it.isNotEmpty() && !reachedByProjectWalk(basePath, it) }
                .distinct()
                .toList()

        /**
         * Whether [path] is a file the panel may open: inside the project, or inside one of the
         * *Additional migration directories* outside it, whose migrations are on the timeline too.
         * Canonicalised on both sides, so `..` and a `/foo-other` beside `/foo` don't pass.
         */
        internal fun isOpenable(basePath: String?, configured: List<String>, path: String): Boolean {
            val roots = listOfNotNull(basePath?.takeIf { it.isNotBlank() }) + extraMigrationRoots(basePath, configured)
            val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
            return roots.any { root ->
                val base = runCatching { File(root).canonicalFile }.getOrNull() ?: return@any false
                generateSequence(target) { it.parentFile }.any { it == base }
            }
        }

        /**
         * The *Additional migration directories* outside the project. The IDE's file watcher
         * covers only the project, so these need watch roots of their own, and Refresh reads
         * them from disk. Each path is kept as the scan reads it — the watcher maps its events
         * back to the path it was given, so they keep matching [scanImpactOf] — and two entries
         * naming one folder (`..`, a symlink) count once.
         */
        internal fun extraRootsOutsideProject(basePath: String?, configured: List<String>): List<String> =
            extraMigrationRoots(basePath, configured)
                .filterNot { isWithinProject(basePath, it) }
                .distinctBy { root -> runCatching { File(root).canonicalPath }.getOrDefault(root) }

        private fun reachedByProjectWalk(basePath: String?, path: String): Boolean {
            if (basePath.isNullOrBlank()) return false
            if (!isAtOrUnder(path, basePath)) return false
            return path.substring(basePath.length).split('/').filter { it.isNotEmpty() }.none(::isSkippedDirectoryName)
        }

        /**
         * Whether [path] is [root] or below it. An *Additional migration directory* is compared as
         * it was typed, and the file system's paths carry the case on disk: on a file system that
         * ignores case (macOS's default) `~/shared/db` is `~/Shared/DB`, and until 1.6.3 changes in
         * it were never noticed.
         */
        internal fun isAtOrUnder(
            path: String,
            root: String,
            caseSensitive: Boolean = SystemInfo.isFileSystemCaseSensitive
        ): Boolean {
            val base = root.trimEnd('/')
            val ignoreCase = !caseSensitive
            return path.equals(base, ignoreCase) ||
                (path.length > base.length && path.startsWith(base, ignoreCase) && path[base.length] == '/')
        }

        /**
         * Whether [path] is inside the project at [basePath], canonicalised as the bridge's write
         * check is: what this says is editable, the bridge lets the panel write.
         */
        internal fun isWithinProject(basePath: String?, path: String): Boolean {
            if (basePath.isNullOrBlank()) return false
            val base = runCatching { File(basePath).canonicalFile }.getOrNull() ?: return false
            val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
            return generateSequence(target) { it.parentFile }.any { it == base }
        }

        /** Changes in, or above, an extra root: only migrations are read from there. */
        private fun extraRootImpactOf(path: String, isDirectory: Boolean, extraRoots: List<String>): ScanImpact {
            val inside = extraRoots.any { isAtOrUnder(path, it) }
            val above = isDirectory && extraRoots.any { it.length > path.length && isAtOrUnder(it, path) }
            if (!inside && !above) return ScanImpact()
            if (isDirectory) return ScanImpact(migrations = true)
            val fileName = path.substringAfterLast('/')
            return ScanImpact(migrations = isMigrationFileName(fileName) || fileName.endsWith(".sql"))
        }

        private fun projectScanImpactOf(basePath: String, path: String, isDirectory: Boolean): ScanImpact {
            if (!isAtOrUnder(path, basePath)) return ScanImpact()
            val segments = path.substring(basePath.length).split('/').filter { it.isNotEmpty() }
            if (isDirectory) {
                val scanned = segments.none(::isSkippedDirectoryName)
                return ScanImpact(migrations = scanned, baseline = scanned)
            }
            val fileName = segments.lastOrNull() ?: return ScanImpact()
            return when {
                isMigrationFileName(fileName) -> ScanImpact(migrations = true)
                isSchemaFileName(fileName) -> ScanImpact(baseline = true)
                fileName.endsWith(".sql") || fileName.endsWith(".ddl") -> ScanImpact(migrations = true, baseline = true)
                else -> ScanImpact()
            }
        }

        internal fun detectPreferredMigrationExtension(existingMigrationPaths: List<String>): String =
            existingMigrationPaths
                .asSequence()
                .map { path -> path.substringAfterLast('.', "").lowercase() }
                .firstOrNull { it == "sql" || it == "sqm" }
                ?: "sql"

        // A UTF-8 byte order mark decodes to U+FEFF, which `trim()` keeps: left in, the
        // file's first statement no longer starts with `CREATE TABLE` or `ALTER TABLE`.
        internal fun decodeFileContent(bytes: ByteArray): String =
            String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")

        internal fun parseStatements(content: String): List<String> {
            val statements = mutableListOf<String>()
            val current = StringBuilder()
            var index = 0
            var inSingleQuote = false
            var inDoubleQuote = false
            var inBacktickQuote = false
            var inBracketQuote = false
            var inLineComment = false
            var inBlockComment = false
            var dollarQuoteTag: String? = null

            while (index < content.length) {
                val ch = content[index]
                val next = content.getOrNull(index + 1)

                if (inLineComment) {
                    if (ch == '\n') {
                        inLineComment = false
                        current.append(ch)
                    }
                    index += 1
                    continue
                }

                if (inBlockComment) {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false
                        index += 2
                    } else {
                        index += 1
                    }
                    continue
                }

                val activeDollarQuote = dollarQuoteTag
                if (activeDollarQuote != null) {
                    if (content.startsWith(activeDollarQuote, index)) {
                        current.append(activeDollarQuote)
                        index += activeDollarQuote.length
                        dollarQuoteTag = null
                    } else {
                        current.append(ch)
                        index += 1
                    }
                    continue
                }

                if (inSingleQuote) {
                    current.append(ch)
                    if (ch == '\'' && next == '\'') {
                        current.append(next)
                        index += 2
                    } else {
                        if (ch == '\'') inSingleQuote = false
                        index += 1
                    }
                    continue
                }

                if (inDoubleQuote) {
                    current.append(ch)
                    if (ch == '"' && next == '"') {
                        current.append(next)
                        index += 2
                    } else {
                        if (ch == '"') inDoubleQuote = false
                        index += 1
                    }
                    continue
                }

                if (inBacktickQuote) {
                    current.append(ch)
                    if (ch == '`') inBacktickQuote = false
                    index += 1
                    continue
                }

                if (inBracketQuote) {
                    current.append(ch)
                    if (ch == ']') inBracketQuote = false
                    index += 1
                    continue
                }

                if (ch == '-' && next == '-') {
                    inLineComment = true
                    index += 2
                    continue
                }

                if (ch == '/' && next == '*') {
                    inBlockComment = true
                    index += 2
                    continue
                }

                val detectedDollarQuote = detectDollarQuoteStart(content, index)
                if (detectedDollarQuote != null) {
                    dollarQuoteTag = detectedDollarQuote
                    current.append(detectedDollarQuote)
                    index += detectedDollarQuote.length
                    continue
                }

                when (ch) {
                    '\'' -> {
                        inSingleQuote = true
                        current.append(ch)
                    }
                    '"' -> {
                        inDoubleQuote = true
                        current.append(ch)
                    }
                    '`' -> {
                        inBacktickQuote = true
                        current.append(ch)
                    }
                    '[' -> {
                        inBracketQuote = true
                        current.append(ch)
                    }
                    ';' -> {
                        val statement = current.toString().trim()
                        if (statement.isNotBlank()) {
                            statements += statement
                        }
                        current.clear()
                    }
                    else -> current.append(ch)
                }
                index += 1
            }

            val trailingStatement = current.toString().trim()
            if (trailingStatement.isNotBlank()) {
                statements += trailingStatement
            }

            return statements
        }

        private fun detectDollarQuoteStart(content: String, index: Int): String? {
            if (content[index] != '$') return null
            val closing = content.indexOf('$', startIndex = index + 1)
            if (closing == -1) return null
            val candidate = content.substring(index, closing + 1)
            return if (candidate.matches(Regex("""\$[A-Za-z0-9_]*\$"""))) candidate else null
        }
    }

    /**
     * Scan the entire project for versioned migration files.
     * Returns them in [timelineOrder].
     */
    fun scanMigrations(): List<MigrationFile> {
        val migrationFiles = mutableListOf<MigrationFile>()
        projectBaseDir()?.let { collectMigrations(it, migrationFiles, editable = true) }
        for (path in extraMigrationRoots(project.basePath, additionalMigrationDirectories())) {
            val dir = LocalFileSystem.getInstance().findFileByPath(path)?.takeIf { it.isDirectory } ?: continue
            collectMigrations(dir, migrationFiles, editable = isWithinProject(project.basePath, dir.path))
        }
        return migrationFiles.distinctBy { it.filePath }.sortedWith(timelineOrder)
    }

    /**
     * Every migration under [root]. The root itself is always entered, which is what
     * lets an additional directory sit under `build/` or a dot-folder; below it the
     * usual directories are skipped.
     */
    private fun collectMigrations(root: VirtualFile, migrationFiles: MutableList<MigrationFile>, editable: Boolean) {
        VfsUtilCore.visitChildrenRecursively(root, object : VirtualFileVisitor<Unit>() {
            override fun visitFile(file: VirtualFile): Boolean {
                if (file.isDirectory) return file == root || !isSkippedDirectoryName(file.name)

                if (isMigrationFileName(file.name)) {
                    val content = decodeFileContent(file.contentsToByteArray())
                    migrationFileOf(file.path, file.name, content, editable)
                        ?.let { it.copy(downTwinFileName = downTwinOf(file)?.name) }
                        ?.let(migrationFiles::add)
                }
                return true
            }
        })
    }

    /**
     * Scan the project for schema definition files and extract CREATE TABLE statements
     * to establish the baseline schema (version 0).
     */
    fun scanBaselineSchema(): List<String> {
        return scanBaselineSchemaFiles().flatMap { it.createStatements }
    }

    fun scanBaselineSchemaFiles(): List<BaselineSchemaFile> {
        val baseDir = projectBaseDir() ?: return emptyList()
        val schemaFiles = mutableListOf<BaselineSchemaFile>()

        VfsUtilCore.visitChildrenRecursively(baseDir, object : VirtualFileVisitor<Unit>() {
            override fun visitFile(file: VirtualFile): Boolean {
                if (file.isDirectory) return !isSkippedDirectoryName(file.name)

                if (isSchemaFileName(file.name)) {
                    val content = decodeFileContent(file.contentsToByteArray())
                    val statements = parseStatements(content)
                    val createStatements = statements
                        .filter { it.trim().uppercase().startsWith("CREATE TABLE") }
                    if (createStatements.isNotEmpty()) {
                        schemaFiles.add(
                            BaselineSchemaFile(
                                filePath = file.path,
                                fileName = file.name,
                                createStatements = createStatements,
                                rawContent = content
                            )
                        )
                    }
                }
                return true
            }
        })

        return schemaFiles.sortedBy { it.filePath }
    }

    private fun projectBaseDir(): VirtualFile? =
        project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }

}
