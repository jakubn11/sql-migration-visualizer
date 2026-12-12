package dev.jakub.sqlmigrationvisualizer.generator

import dev.jakub.sqlmigrationvisualizer.model.ColumnDef
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.SchemaRenames
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.TableSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MigrationGeneratorTest {

    private val generator = MigrationGenerator()

    @Test
    fun `uses add column for simple additive change`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true)
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "TEXT", nullable = false, defaultValue = "'unknown'")
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to)

        assertContains(sql, "ALTER TABLE users ADD COLUMN email TEXT NOT NULL DEFAULT 'unknown';")
    }

    @Test
    fun `rebuild plan adds todo for new required column without default`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "name", type = "TEXT", nullable = false)
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "full_name", type = "TEXT", nullable = false),
                    ColumnDef(name = "email", type = "TEXT", nullable = false)
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to)

        assertContains(sql, "CREATE TABLE users__new")
        assertContains(sql, "-- TODO: Provide a value for required column users.email before running this migration.")
        assertContains(sql, "DROP TABLE users;")
        assertContains(sql, "ALTER TABLE users__new RENAME TO users;")
    }

    @Test
    fun `postgres dialect uses alter column statements for simple definition changes`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "BIGINT", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "TEXT")
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "BIGINT", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "VARCHAR(255)", nullable = false, defaultValue = "'unknown@example.com'")
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to, SqlDialect.POSTGRESQL)

        assertContains(sql, "ALTER TABLE users ALTER COLUMN email TYPE VARCHAR(255);")
        assertContains(sql, "ALTER TABLE users ALTER COLUMN email SET NOT NULL;")
        assertContains(sql, "ALTER TABLE users ALTER COLUMN email SET DEFAULT 'unknown@example.com';")
    }

    @Test
    fun `mysql dialect uses change column for rename and modify column for definition updates`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "BIGINT", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "name", type = "TEXT"),
                    ColumnDef(name = "email", type = "TEXT")
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "BIGINT", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "full_name", type = "TEXT"),
                    ColumnDef(name = "email", type = "VARCHAR(255)", nullable = false)
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to, SqlDialect.MYSQL)

        assertContains(sql, "ALTER TABLE users CHANGE COLUMN name full_name TEXT;")
        assertContains(sql, "ALTER TABLE users MODIFY COLUMN email VARCHAR(255) NOT NULL;")
    }

    @Test
    fun `sqlite dialect uses plain add column for additive change`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true)
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "TEXT", nullable = false, defaultValue = "'unknown'")
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to, SqlDialect.SQLITE)

        assertContains(sql, "ALTER TABLE users ADD COLUMN email TEXT NOT NULL DEFAULT 'unknown';")
        assertFalse(sql.contains("PRAGMA foreign_keys"), "additive change should not trigger the rebuild dance")
    }

    @Test
    fun `sqlite dialect forces rebuild with pragma wrap when column type changes`() {
        val from = schemaVersion(
            version = 1,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "TEXT")
                ),
                primaryKey = listOf("id")
            )
        )
        val to = schemaVersion(
            version = 2,
            table = TableSchema(
                name = "users",
                columns = listOf(
                    ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                    ColumnDef(name = "email", type = "VARCHAR(255)", nullable = false)
                ),
                primaryKey = listOf("id")
            )
        )

        val sql = generator.generateMigration(from, to, SqlDialect.SQLITE)

        assertContains(sql, "PRAGMA foreign_keys=OFF;")
        assertContains(sql, "BEGIN TRANSACTION;")
        assertContains(sql, "-- SQLite cannot ALTER COLUMN type/nullability/default in place")
        assertContains(sql, "CREATE TABLE users__new")
        assertContains(sql, "DROP TABLE users;")
        assertContains(sql, "ALTER TABLE users__new RENAME TO users;")
        assertContains(sql, "COMMIT;")
        assertContains(sql, "PRAGMA foreign_keys=ON;")
        assertFalse(sql.contains("ALTER TABLE users ALTER COLUMN"), "SQLite must not emit ALTER COLUMN")
        assertFalse(sql.contains("MODIFY COLUMN"), "SQLite must not emit MODIFY COLUMN")
    }

    @Test
    fun `detectRenames reports the renames the generated SQL performs`() {
        val id = ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true)
        val columnRename = generator.detectRenames(
            schemaVersion(1, TableSchema("users", listOf(id, ColumnDef("name", "TEXT")), primaryKey = listOf("id"))),
            schemaVersion(2, TableSchema("users", listOf(id, ColumnDef("full_name", "TEXT")), primaryKey = listOf("id")))
        )
        val tableRename = generator.detectRenames(
            schemaVersion(1, TableSchema("users", listOf(id), primaryKey = listOf("id"))),
            schemaVersion(2, TableSchema("accounts", listOf(id), primaryKey = listOf("id")))
        )

        assertEquals(SchemaRenames(columns = mapOf("users" to mapOf("name" to "full_name"))), columnRename)
        assertEquals(SchemaRenames(tables = mapOf("users" to "accounts")), tableRename)
    }

    private fun schemaVersion(version: Int, table: TableSchema): SchemaVersion =
        SchemaVersion(
            version = MigrationVersion.of(version.toLong()),
            tables = mapOf(table.name to table),
            migrationFile = null
        )
}
