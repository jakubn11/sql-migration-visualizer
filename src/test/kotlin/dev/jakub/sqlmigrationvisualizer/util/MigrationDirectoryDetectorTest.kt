package dev.jakub.sqlmigrationvisualizer.util

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class MigrationDirectoryDetectorTest {

    @Test
    fun `preferred directory wins even when relative`() {
        val projectDir = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = "custom/migrations",
                existingMigrationPaths = emptyList()
            )

            assertEquals(File(projectDir, "custom/migrations").absolutePath, detected)
        } finally {
            projectDir.deleteRecursively()
        }
    }

    @Test
    fun `existing migration directory wins over scanned schema files`() {
        val projectDir = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val existingDir = File(projectDir, "src/main/sqldelight/app")
            existingDir.mkdirs()
            File(existingDir, "1.sqm").writeText("-- migration")

            val schemaDir = File(projectDir, "src/commonMain/sqldelight/other")
            schemaDir.mkdirs()
            File(schemaDir, "Tables.sq").writeText("CREATE TABLE users (id INTEGER PRIMARY KEY);")

            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = "",
                existingMigrationPaths = listOf(File(existingDir, "1.sqm").absolutePath)
            )

            assertEquals(existingDir.absolutePath, detected)
        } finally {
            projectDir.deleteRecursively()
        }
    }

    @Test
    fun `schema directory is discovered when no migrations exist yet`() {
        val projectDir = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val schemaDir = File(projectDir, "src/main/resources/schema")
            schemaDir.mkdirs()
            File(schemaDir, "schema.sql").writeText("CREATE TABLE users (id INTEGER PRIMARY KEY);")

            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = "",
                existingMigrationPaths = emptyList()
            )

            assertEquals(schemaDir.absolutePath, detected)
        } finally {
            projectDir.deleteRecursively()
        }
    }

    @Test
    fun `configured directory hints are used before conventional fallback`() {
        val projectDir = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = "",
                existingMigrationPaths = emptyList(),
                configuredDirectories = listOf("db/custom_migrations")
            )

            assertEquals(File(projectDir, "db/custom_migrations").absolutePath, detected)
        } finally {
            projectDir.deleteRecursively()
        }
    }

    @Test
    fun `migrations outside the project are not the default for a new one`() {
        val parent = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val projectDir = File(parent, "app").apply { mkdirs() }
            val shared = File(parent, "shared/migrations").apply { mkdirs() }
            File(shared, "V1__init.sql").writeText("CREATE TABLE a (id INT);")
            val inside = File(projectDir, "db/migrations").apply { mkdirs() }
            File(inside, "V2__more.sql").writeText("CREATE TABLE b (id INT);")

            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = "",
                existingMigrationPaths = listOf(File(shared, "V1__init.sql").absolutePath, File(inside, "V2__more.sql").absolutePath),
                configuredDirectories = listOf("../shared/migrations")
            )

            assertEquals(inside.absolutePath, detected)
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test
    fun `a default migration directory outside the project is passed over`() {
        val parent = createTempDirectory("migration-dir-detector-").toFile()
        try {
            val projectDir = File(parent, "app").apply { mkdirs() }
            val shared = File(parent, "shared/migrations").apply { mkdirs() }
            val inside = File(projectDir, "db/migrations").apply { mkdirs() }
            File(inside, "V2__more.sql").writeText("CREATE TABLE b (id INT);")

            val detected = MigrationDirectoryDetector.detect(
                basePath = projectDir.absolutePath,
                preferredDirectory = shared.absolutePath,
                existingMigrationPaths = listOf(File(inside, "V2__more.sql").absolutePath),
            )

            assertEquals(inside.absolutePath, detected)
            // Relative and inside the project, it still wins.
            assertEquals(
                File(projectDir, "sql").absolutePath,
                MigrationDirectoryDetector.detect(projectDir.absolutePath, "sql", listOf(File(inside, "V2__more.sql").absolutePath)),
            )
        } finally {
            parent.deleteRecursively()
        }
    }
}
