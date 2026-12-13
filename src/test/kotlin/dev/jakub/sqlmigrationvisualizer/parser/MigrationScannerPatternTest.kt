package dev.jakub.sqlmigrationvisualizer.parser

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.ValidationIssueCode
import dev.jakub.sqlmigrationvisualizer.validator.MigrationValidator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MigrationScannerPatternTest {

    @Test
    fun `recognizes common migration filename patterns`() {
        assertEquals(MigrationVersion.of(1), MigrationScanner.parseMigrationVersion("1.sql"))
        assertEquals(MigrationVersion.of(2), MigrationScanner.parseMigrationVersion("2.sqm"))
        assertEquals(MigrationVersion.of(3), MigrationScanner.parseMigrationVersion("3_add_users.sql"))
        assertEquals(MigrationVersion.of(4), MigrationScanner.parseMigrationVersion("V4__add_posts.sql"))
        assertEquals(MigrationVersion.of(12), MigrationScanner.parseMigrationVersion("v12__seed_data.sqm"))
    }

    @Test
    fun `reads Flyway dotted underscored and timestamp versions`() {
        assertEquals(MigrationVersion.parse("1.1"), MigrationScanner.parseMigrationVersion("V1.1__add_index.sql"))
        assertEquals(MigrationVersion.parse("1.1"), MigrationScanner.parseMigrationVersion("V1_1__add_index.sql"))
        assertEquals(MigrationVersion.parse("2.0.1"), MigrationScanner.parseMigrationVersion("V2_0_1__fix.sqm"))
        assertEquals(MigrationVersion.parse("202401151030"), MigrationScanner.parseMigrationVersion("V202401151030__create_users.sql"))
        assertEquals(MigrationVersion.parse("20240115103045"), MigrationScanner.parseMigrationVersion("20240115103045_create_users.sql"))
        assertEquals(MigrationVersion.of(2), MigrationScanner.parseMigrationVersion("V2.0__init.sql"))
        assertEquals(null, MigrationScanner.parseMigrationVersion("V1..2__broken.sql"))
    }

    @Test
    fun `versioned Flyway files are migrations, not schema files`() {
        assertTrue(MigrationScanner.isMigrationFileName("V1.1__add_index.sql"))
        assertFalse(MigrationScanner.isSchemaFileName("V1.1__add_index.sql"))
        assertFalse(MigrationScanner.isSchemaFileName("V202401151030__create_users.sql"))
    }

    @Test
    fun `Flyway repeatable undo and baseline files are neither migrations nor schema files`() {
        for (name in listOf("R__refresh_views.sql", "U3__undo_orders.sql", "u1.1__undo.sql", "B5__baseline.sql")) {
            assertFalse(MigrationScanner.isMigrationFileName(name), name)
            assertFalse(MigrationScanner.isSchemaFileName(name), name)
        }
        assertTrue(MigrationScanner.isSchemaFileName("Reports.sql"))
    }

    @Test
    fun `golang-migrate down scripts are neither migrations nor schema files`() {
        assertEquals(MigrationVersion.of(2), MigrationScanner.parseMigrationVersion("000002_add_email.up.sql"))
        for (name in listOf("000002_add_email.down.sql", "20240115103045_create_users.down.sqm", "3_x.DOWN.SQL")) {
            assertFalse(MigrationScanner.isMigrationFileName(name), name)
            assertFalse(MigrationScanner.isSchemaFileName(name), name)
        }
    }

    @Test
    fun `a golang-migrate folder replays only the up scripts, without duplicate versions`() {
        val files = scanned(
            "000001_create_users.down.sql" to "DROP TABLE users;",
            "000001_create_users.up.sql" to "CREATE TABLE users (id INTEGER PRIMARY KEY);",
            "000002_add_email.up.sql" to "ALTER TABLE users ADD COLUMN email TEXT;",
            "000002_add_email.down.sql" to "ALTER TABLE users DROP COLUMN email;"
        )

        assertEquals(listOf("000001_create_users.up.sql", "000002_add_email.up.sql"), files.map { it.fileName })
        val timeline = SqlParser().buildSchemaTimeline(emptyList(), files)
        assertEquals(listOf("id", "email"), timeline.last().tables.getValue("users").columns.map { it.name })
        val issues = MigrationValidator().validate(files, timeline).issues
        assertTrue(issues.none { it.code == ValidationIssueCode.DUPLICATE_VERSION }, issues.toString())
    }

    @Test
    fun `only the up section of a goose migration is applied`() {
        val content = """
            -- Created by goose; this line comes before the Up marker
            DROP TABLE users;

            -- +goose Up
            -- +goose StatementBegin
            CREATE TABLE users (id INTEGER PRIMARY KEY, note TEXT DEFAULT '-- +goose Down');
            -- +goose StatementEnd

            -- +GOOSE DOWN
            -- +goose StatementBegin
            DROP TABLE users;
            -- +goose StatementEnd
        """.trimIndent()

        val files = scanned("20240115103045_create_users.sql" to content)

        assertEquals(1, files.single().statements.size)
        assertTrue(files.single().statements.single().startsWith("CREATE TABLE users"))
        assertEquals(content, files.single().rawContent)
        assertEquals(listOf("users"), SqlParser().buildSchemaTimeline(emptyList(), files).last().tables.keys.toList())
    }

    @Test
    fun `only the up section of a dbmate migration is applied`() {
        val content = "-- migrate:up transaction:false\r\n" +
            "CREATE TABLE users (id INTEGER PRIMARY KEY);\r\n" +
            "ALTER TABLE users ADD COLUMN email TEXT;\r\n\r\n" +
            "  -- Migrate:Down\r\n" +
            "ALTER TABLE users DROP COLUMN email;\r\n" +
            "DROP TABLE users;\r\n"

        val files = scanned("20240115103045_create_users.sql" to content)

        assertEquals(2, files.single().statements.size)
        assertEquals(
            listOf("id", "email"),
            SqlParser().buildSchemaTimeline(emptyList(), files).last().tables.getValue("users").columns.map { it.name }
        )
    }

    @Test
    fun `a down marker needs a comment line of its own`() {
        val content = "CREATE TABLE users (id INTEGER); -- +goose Down\n-- migrate:downgrade notes\nALTER TABLE users ADD COLUMN email TEXT;"

        assertEquals(content, MigrationScanner.upSection(content))
        assertEquals("CREATE TABLE users (id INTEGER);\n", MigrationScanner.upSection("CREATE TABLE users (id INTEGER);\n-- +goose down\nDROP TABLE users;"))
    }

    @Test
    fun `migrations with one version keep a fixed order whatever order the folders were walked in`() {
        fun file(path: String) = MigrationFile(
            version = MigrationVersion.of(2), filePath = path, fileName = path.substringAfterLast('/'),
            statements = emptyList(), rawContent = ""
        )
        val walked = listOf(
            file("/p/b/2_b.sql"), file("/p/z/2_a.sql"), file("/p/a/2_b.sql"),
            MigrationFile(MigrationVersion.of(1), "/p/z/1.sql", "1.sql", emptyList(), "")
        )
        val expected = listOf("/p/z/1.sql", "/p/z/2_a.sql", "/p/a/2_b.sql", "/p/b/2_b.sql")

        assertEquals(expected, walked.sortedWith(MigrationScanner.timelineOrder).map { it.filePath })
        assertEquals(expected, walked.reversed().sortedWith(MigrationScanner.timelineOrder).map { it.filePath })
    }

    private fun scanned(vararg files: Pair<String, String>): List<MigrationFile> =
        files.mapNotNull { (name, content) -> MigrationScanner.migrationFileOf("/db/$name", name, content, editable = true) }
            .sortedWith(MigrationScanner.timelineOrder)

    @Test
    fun `does not treat plain schema files as migrations`() {
        assertFalse(MigrationScanner.isMigrationFileName("schema.sql"))
        assertFalse(MigrationScanner.isMigrationFileName("Tables.sq"))
        assertFalse(MigrationScanner.isMigrationFileName("users.ddl"))
        assertTrue(MigrationScanner.isSchemaFileName("schema.sql"))
        assertTrue(MigrationScanner.isSchemaFileName("Tables.sq"))
        assertTrue(MigrationScanner.isSchemaFileName("users.ddl"))
    }

    @Test
    fun `prefers existing migration extension when available`() {
        assertEquals(
            "sqm",
            MigrationScanner.detectPreferredMigrationExtension(listOf("/tmp/1.sqm", "/tmp/2.sqm"))
        )
        assertEquals(
            "sql",
            MigrationScanner.detectPreferredMigrationExtension(listOf("/tmp/V1__init.sql"))
        )
        assertEquals(
            "sql",
            MigrationScanner.detectPreferredMigrationExtension(emptyList())
        )
    }

    @Test
    fun `splits statements without breaking on semicolons inside strings comments and dollar quotes`() {
        val sql = """
            -- leading comment;
            CREATE TABLE users (
              id INTEGER PRIMARY KEY,
              note TEXT DEFAULT 'semi;colon'
            );
            /* block; comment */
            CREATE FUNCTION demo() RETURNS trigger AS $$
            BEGIN
              RAISE NOTICE 'hello;world';
              RETURN NEW;
            END;
            $$ LANGUAGE plpgsql;
            INSERT INTO users(note) VALUES ('still;one;statement');
        """.trimIndent()

        val statements = MigrationScanner.parseStatements(sql)

        assertEquals(3, statements.size)
        assertTrue(statements[0].startsWith("CREATE TABLE users"))
        assertTrue(statements[1].startsWith("CREATE FUNCTION demo()"))
        assertTrue(statements[2].startsWith("INSERT INTO users"))
    }

    @Test
    fun `a UTF-8 byte order mark is stripped when a file is read`() {
        val sql = "CREATE TABLE users (id INTEGER PRIMARY KEY);\nALTER TABLE users ADD COLUMN name TEXT;"
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + sql.toByteArray(Charsets.UTF_8)

        val content = MigrationScanner.decodeFileContent(withBom)

        assertEquals(sql, content)
        assertTrue(MigrationScanner.parseStatements(content).first().startsWith("CREATE TABLE"))
        assertEquals(sql, MigrationScanner.decodeFileContent(sql.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `the first table of a schema file saved with a byte order mark reaches the timeline`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "DROP TABLE legacy;\nCREATE TABLE users (id INTEGER PRIMARY KEY);".toByteArray(Charsets.UTF_8)
        val migration = MigrationFile(
            version = MigrationVersion.of(1), filePath = "/tmp/1.sql", fileName = "1.sql", rawContent = "",
            statements = MigrationScanner.parseStatements(MigrationScanner.decodeFileContent(bytes))
        )

        val timeline = SqlParser().buildSchemaTimeline(listOf("CREATE TABLE legacy (id INTEGER)"), listOf(migration))

        assertEquals(listOf("users"), timeline.last().tables.keys.toList())
    }

    @Test
    fun `a changed file makes the scan that reads it stale`() {
        val base = "/work/app"

        assertEquals(ScanImpact(migrations = true), MigrationScanner.scanImpactOf(base, "$base/db/V2__add_posts.sql", isDirectory = false))
        assertEquals(ScanImpact(baseline = true), MigrationScanner.scanImpactOf(base, "$base/src/main/sqldelight/Users.sq", isDirectory = false))
        assertEquals(
            ScanImpact(migrations = true, baseline = true),
            MigrationScanner.scanImpactOf(base, "$base/db/R__refresh_views.sql", isDirectory = false)
        )
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "$base/README.md", isDirectory = false))
    }

    @Test
    fun `a renamed moved or deleted directory makes both scans stale`() {
        val base = "/work/app"

        assertEquals(ScanImpact(migrations = true, baseline = true), MigrationScanner.scanImpactOf(base, "$base/db/migrations", isDirectory = true))
        assertEquals(ScanImpact(migrations = true, baseline = true), MigrationScanner.scanImpactOf(base, "$base/src", isDirectory = true))
    }

    @Test
    fun `directories the scans never enter and paths outside the project change nothing`() {
        val base = "/work/app"

        for (path in listOf("$base/build/tmp/kotlin", "$base/.git/objects", "$base/web/node_modules/pkg", "$base/.gradle")) {
            assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, path, isDirectory = true), path)
        }
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "/work/app-other/db", isDirectory = true))
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "/work/app-other/1.sql", isDirectory = false))
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "/elsewhere/db", isDirectory = true))
    }

    @Test
    fun `additional migration directories are scanned only where the project walk does not reach`() {
        val base = "/work/app"
        val roots = MigrationScanner.extraMigrationRoots(
            base,
            listOf("db/migrations", ".db/migrations", "build/generated/migrations", "/shared/migrations", "  ", "../common/sql", ".db/migrations/")
        )
        assertEquals(
            listOf("/work/app/.db/migrations", "/work/app/build/generated/migrations", "/shared/migrations", "/work/common/sql"),
            roots
        )
    }

    @Test
    fun `changes in an additional migration directory make the migration scan stale`() {
        val base = "/work/app"
        val extra = listOf("/work/app/.db/migrations", "/shared/migrations")

        assertEquals(ScanImpact(migrations = true), MigrationScanner.scanImpactOf(base, "/shared/migrations/V3__x.sql", false, extra))
        assertEquals(ScanImpact(migrations = true), MigrationScanner.scanImpactOf(base, "/work/app/.db/migrations/4.sqm", false, extra))
        assertEquals(ScanImpact(migrations = true), MigrationScanner.scanImpactOf(base, "/work/app/.db", true, extra))
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "/shared/migrations/notes.txt", false, extra))
        // Without the setting, a path outside the project is ignored, as before.
        assertEquals(ScanImpact(), MigrationScanner.scanImpactOf(base, "/shared/migrations/V3__x.sql", false))
    }

    @Test
    fun `a migration in an additional directory outside the project can be opened`() {
        val top = kotlin.io.path.createTempDirectory("smv-open").toFile()
        try {
            val project = java.io.File(top, "app").apply { mkdirs() }
            val shared = java.io.File(top, "shared-migrations").apply { mkdirs() }
            val beside = java.io.File(top, "app-other").apply { mkdirs() }
            val base = project.path
            val configured = listOf(shared.path)

            assertTrue(MigrationScanner.isOpenable(base, configured, java.io.File(project, "db/V1__init.sql").path))
            assertTrue(MigrationScanner.isOpenable(base, configured, java.io.File(shared, "V2__users.sql").path))
            assertTrue(MigrationScanner.isOpenable(base, listOf("../shared-migrations"), java.io.File(shared, "V2__users.sql").path))
            assertFalse(MigrationScanner.isOpenable(base, emptyList(), java.io.File(shared, "V2__users.sql").path))
            assertFalse(MigrationScanner.isOpenable(base, configured, java.io.File(beside, "V3.sql").path))
            assertFalse(MigrationScanner.isOpenable(base, configured, java.io.File(shared, "../secret.txt").path))
        } finally {
            top.deleteRecursively()
        }
    }

    @Test
    fun `an additional directory typed in another letter case still notices changes where case is ignored`() {
        assertTrue(MigrationScanner.isAtOrUnder("/Users/me/Shared/DB/V3__x.sql", "/Users/me/shared/db", caseSensitive = false))
        assertFalse(MigrationScanner.isAtOrUnder("/Users/me/Shared/DB/V3__x.sql", "/Users/me/shared/db", caseSensitive = true))
        assertTrue(MigrationScanner.isAtOrUnder("/Users/me/shared/db", "/Users/me/shared/db/", caseSensitive = true))
        // A sibling that merely starts with the same letters is not inside.
        assertFalse(MigrationScanner.isAtOrUnder("/Users/me/shared/db-old/V1.sql", "/Users/me/shared/db", caseSensitive = false))
    }

    @Test
    fun `a change in an additional directory reaches the scan whatever case it was typed in, on this machine`() {
        if (com.intellij.openapi.util.SystemInfo.isFileSystemCaseSensitive) return
        assertEquals(
            ScanImpact(migrations = true),
            MigrationScanner.scanImpactOf("/work/app", "/Users/me/Shared/DB/V3__x.sql", isDirectory = false, listOf("/Users/me/shared/db"))
        )
    }

    @Test
    fun `only additional directories outside the project need watch roots of their own`() {
        val top = kotlin.io.path.createTempDirectory("smv-watch").toFile()
        try {
            val project = java.io.File(top, "app").apply { mkdirs() }
            val shared = java.io.File(top, "shared-migrations").apply { mkdirs() }
            val roots = MigrationScanner.extraRootsOutsideProject(
                project.path,
                listOf("build/generated/db", ".db", shared.path, "../shared-migrations", "${shared.path}/", "../app/.db", "  ")
            )
            assertEquals(listOf(shared.path), roots)
        } finally {
            top.deleteRecursively()
        }
    }

    @Test
    fun `a symlink to an additional directory is watched once, by the path the scan reads`() {
        val top = kotlin.io.path.createTempDirectory("smv-watch-link").toFile()
        try {
            val project = java.io.File(top, "app").apply { mkdirs() }
            val shared = java.io.File(top, "shared-migrations").apply { mkdirs() }
            val link = java.io.File(top, "linked-migrations")
            runCatching { java.nio.file.Files.createSymbolicLink(link.toPath(), shared.toPath()) }.getOrElse { return }
            assertEquals(
                listOf(link.path),
                MigrationScanner.extraRootsOutsideProject(project.path, listOf(link.path, shared.path))
            )
        } finally {
            top.deleteRecursively()
        }
    }

    @Test
    fun `no project means every additional directory is outside it`() {
        assertEquals(listOf("/shared/db"), MigrationScanner.extraRootsOutsideProject(null, listOf("/shared/db", "/shared/db/")))
    }

    @Test
    fun `only a migration inside the project is offered for editing`() {
        val top = kotlin.io.path.createTempDirectory("smv-edit").toFile()
        try {
            val project = java.io.File(top, "app").apply { mkdirs() }
            val shared = java.io.File(top, "shared-migrations").apply { mkdirs() }
            val beside = java.io.File(top, "app-other").apply { mkdirs() }
            assertTrue(MigrationScanner.isWithinProject(project.path, java.io.File(project, "build/db").path))
            assertFalse(MigrationScanner.isWithinProject(project.path, shared.path))
            assertFalse(MigrationScanner.isWithinProject(project.path, beside.path))
            assertFalse(MigrationScanner.isWithinProject(project.path, java.io.File(project, "../shared-migrations").path))
            assertFalse(MigrationScanner.isWithinProject(null, project.path))
        } finally {
            top.deleteRecursively()
        }
    }
}
