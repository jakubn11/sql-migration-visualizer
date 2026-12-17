package dev.jakub.sqlmigrationvisualizer.util

import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal object MigrationFileNaming {

    private val timestampFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    const val DEFAULT_PATTERN = "{version}"

    private val flywayFileName = Regex("""^([Vv])\d+(?:[._]\d+)*__.+\.(sqm|sql)$""")
    private val versionedFileName = Regex("""^\d+([_-]).+\.(sqm|sql)$""", RegexOption.IGNORE_CASE)
    private val upMigrationFileName = Regex("""\.up\.(sqm|sql)$""", RegexOption.IGNORE_CASE)

    /**
     * The pattern a new migration is named with. A pattern the user set wins. Left at the default,
     * it follows the latest existing migration, so a Flyway project gets `V8__name.sql` (Flyway
     * skips a bare `8.sql`) and a `{version}_{name}` project keeps its separator.
     * golang-migrate's `.up.sql` files keep the default: their zero padding can't be expressed here.
     */
    fun effectivePattern(configured: String, existingFileNamesInOrder: List<String>): String {
        val pattern = configured.trim().ifBlank { DEFAULT_PATTERN }
        if (pattern != DEFAULT_PATTERN) return pattern
        val latest = existingFileNamesInOrder.lastOrNull() ?: return pattern
        flywayFileName.matchEntire(latest)?.let { return it.groupValues[1] + "{version}__{name}" }
        if (upMigrationFileName.containsMatchIn(latest)) return pattern
        versionedFileName.matchEntire(latest)?.let { return "{version}" + it.groupValues[1] + "{name}" }
        return pattern
    }

    fun buildFileName(
        pattern: String,
        version: MigrationVersion,
        name: String?,
        extension: String,
        now: LocalDateTime = LocalDateTime.now()
    ): String {
        val safeExtension = extension.trim().removePrefix(".").ifBlank { "sql" }
        val normalizedPattern = pattern.trim().ifBlank { "{version}" }
        val safeName = slugify(name).ifBlank { "migration" }

        var fileName = normalizedPattern
            .replace("{version}", version.toString())
            .replace("{name}", safeName)
            .replace("{timestamp}", timestampFormatter.format(now))
            .replace("{extension}", safeExtension)

        fileName = fileName
            .replace(Regex("""[\\/]+"""), "_")
            .replace(Regex("""\s+"""), "_")
            .trim()
            .trim('_', '.')

        if (fileName.isBlank()) {
            fileName = "$version.$safeExtension"
        } else if (!fileName.contains('.')) {
            fileName += ".$safeExtension"
        } else if (!normalizedPattern.contains("{extension}")) {
            fileName += ".$safeExtension"
        }

        return fileName
    }

    fun slugify(value: String?): String =
        value.orEmpty()
            .trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')

    /**
     * Rebuild a migration file name with a new version, preserving the original
     * naming style. Recognises the three supported patterns:
     *
     *   123.sql          → newVersion.sql
     *   123_foo.sql      → newVersion_foo.sql
     *   V123__foo.sql    → Vnewversion__foo.sql  (also V1.2__ and V1_2__)
     *
     * A zero-padded version keeps its width (`000002_a.up.sql` → `000003_a.up.sql`,
     * `V0099__x.sql` → `V0100__x.sql`); a new version too wide for it just takes more
     * digits. Only a single-part version is padded, and only to a single-part new version:
     * a dotted or underscored Flyway version (`V01.1__`, `V1_1__`) is written unpadded,
     * as before. An unpadded version stays unpadded.
     *
     * Returns null if the original name doesn't match any recognised pattern,
     * so the caller can decide how to recover.
     */
    fun renumberFileName(originalName: String, newVersion: MigrationVersion): String? {
        val flyway = Regex("""^([Vv])(\d+(?:[._]\d+)*)(__.+)$""").matchEntire(originalName)
        if (flyway != null) {
            val (prefix, oldVersion, suffix) = flyway.destructured
            return "$prefix${versionText(newVersion, oldVersion)}$suffix"
        }
        val numericPrefix = Regex("""^(\d+)([._\-].*)?$""").matchEntire(originalName)
        if (numericPrefix != null) {
            val (oldVersion, suffix) = numericPrefix.destructured
            return "${versionText(newVersion, oldVersion)}$suffix"
        }
        return null
    }

    /**
     * [newVersion] as written in place of [oldVersionText]: zero-padded to its width when
     * that is a single zero-padded number (`0005`) and [newVersion] is whole.
     */
    private fun versionText(newVersion: MigrationVersion, oldVersionText: String): String {
        val padded = oldVersionText.length > 1 && oldVersionText.startsWith('0') && oldVersionText.all { it.isDigit() }
        return if (padded && newVersion.isSinglePart) {
            newVersion.toString().padStart(oldVersionText.length, '0')
        } else {
            newVersion.toString()
        }
    }

    /**
     * The golang-migrate down script paired with [upFileName] (`000002_x.up.sql` →
     * `000002_x.down.sql`), or null when the name isn't an up script. Renumbering an up
     * script renames its down script with it, so the pair keeps sharing one version.
     */
    fun downTwinName(upFileName: String): String? {
        val match = Regex("""^(.+)\.(up)\.(sqm|sql)$""", RegexOption.IGNORE_CASE).matchEntire(upFileName) ?: return null
        val (stem, up, extension) = match.destructured
        val down = if (up == up.uppercase()) "DOWN" else "down"
        return "$stem.$down.$extension"
    }

    /**
     * The next whole version after every used one: the highest version's first
     * part plus one (`12` → `13`, `1.2` → `2`). Returns 1 for an empty collection.
     */
    fun nextFreeVersion(usedVersions: Collection<MigrationVersion>): MigrationVersion =
        MigrationVersion.nextAfter(usedVersions)
}
