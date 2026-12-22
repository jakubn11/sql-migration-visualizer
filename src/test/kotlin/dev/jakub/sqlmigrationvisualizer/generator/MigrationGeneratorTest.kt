package dev.jakub.sqlmigrationvisualizer.generator

import dev.jakub.sqlmigrationvisualizer.model.ColumnDef
import dev.jakub.sqlmigrationvisualizer.model.ForeignKey
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.SchemaRenames
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
import dev.jakub.sqlmigrationvisualizer.model.TableSchema
import dev.jakub.sqlmigrationvisualizer.parser.SqlParser
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test
    fun `reserved words are quoted and other names stay bare`() {
        val orders = TableSchema(
            name = "order",
            columns = listOf(
                ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                ColumnDef(name = "group", type = "TEXT"),
                ColumnDef(name = "key", type = "TEXT"),
                ColumnDef(name = "user_id", type = "INTEGER")
            ),
            primaryKey = listOf("id"),
            foreignKeys = listOf(ForeignKey(listOf("user_id"), "user", listOf("id"), constraintName = "fk_order_user"))
        )
        val from = SchemaVersion(MigrationVersion.of(1), emptyMap(), null)
        val to = schemaVersion(2, orders)

        val generic = generator.generateMigration(from, to)
        val mysql = generator.generateMigration(from, to, SqlDialect.MYSQL)

        assertContains(generic, "CREATE TABLE \"order\" (")
        assertContains(generic, "    \"group\" TEXT,")
        assertContains(generic, "    key TEXT,")
        assertContains(generic, "    CONSTRAINT fk_order_user FOREIGN KEY (user_id) REFERENCES \"user\"(id)")
        assertContains(mysql, "CREATE TABLE `order` (")
        assertContains(mysql, "    `group` TEXT,")
        assertContains(mysql, "    `key` TEXT,")
        assertContains(mysql, "REFERENCES `user`(id)")
        assertFalse(generic.contains("WARNING"), "nothing is left out of this table")
    }

    @Test
    fun `reserved words are quoted in alter drop and rebuild statements`() {
        val before = TableSchema(
            name = "order",
            columns = listOf(
                ColumnDef(name = "id", type = "INTEGER", nullable = false, isPrimaryKey = true),
                ColumnDef(name = "group", type = "TEXT"),
                ColumnDef(name = "limit", type = "INTEGER")
            ),
            primaryKey = listOf("id")
        )
        val rebuilt = before.copy(columns = before.columns.dropLast(1) + ColumnDef(name = "select", type = "TEXT", defaultValue = "'x'"))
        val grown = before.copy(columns = before.columns + ColumnDef(name = "where", type = "TEXT"))

        val rebuild = generator.generateMigration(schemaVersion(1, before), schemaVersion(2, rebuilt), SqlDialect.SQLITE)
        val addColumn = generator.generateMigration(schemaVersion(1, before), schemaVersion(2, grown), SqlDialect.POSTGRESQL)
        val drop = generator.generateMigration(schemaVersion(1, before), SchemaVersion(MigrationVersion.of(2), emptyMap(), null))

        assertContains(rebuild, "CREATE TABLE order__new (")
        assertContains(rebuild, "INSERT INTO order__new (id, \"group\", \"select\")\nSELECT id, \"group\", 'x'\nFROM \"order\";")
        assertContains(rebuild, "DROP TABLE \"order\";")
        assertContains(rebuild, "ALTER TABLE order__new RENAME TO \"order\";")
        assertContains(addColumn, "ALTER TABLE \"order\" ADD COLUMN \"where\" TEXT;")
        assertContains(drop, "DROP TABLE IF EXISTS \"order\";")
    }

    @Test
    fun `renaming a schema-qualified table back from its rebuild name drops the schema from the new name`() {
        val before = TableSchema("public.users", listOf(ColumnDef("id", "BIGINT"), ColumnDef("legacy", "TEXT")))
        val after = TableSchema("public.users", listOf(ColumnDef("id", "BIGINT")))

        val sql = generator.generateMigration(schemaVersion(1, before), schemaVersion(2, after), SqlDialect.POSTGRESQL)

        assertContains(sql, "CREATE TABLE public.users__new (")
        assertContains(sql, "ALTER TABLE public.users__new RENAME TO users;")
    }

    @Test
    fun `create table warns about the constraints it cannot write`() {
        val to = parsed(
            """
            CREATE TABLE users (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              email TEXT NOT NULL UNIQUE COLLATE NOCASE,
              org_id INTEGER REFERENCES orgs(id) ON DELETE CASCADE,
              age INTEGER,
              CHECK (age >= 0),
              UNIQUE (org_id, email)
            )
            """.trimIndent()
        )

        val sql = generator.generateMigration(SchemaVersion(MigrationVersion.of(1), emptyMap(), null), to, SqlDialect.SQLITE)

        assertContains(
            sql,
            """
            -- WARNING: the statement below leaves out parts of users that this draft cannot write. Add them back by hand before running it:
            --   id: AUTOINCREMENT
            --   email: UNIQUE COLLATE NOCASE
            --   org_id: ON DELETE CASCADE
            --   CHECK (age >= 0)
            --   UNIQUE (org_id, email)
            CREATE TABLE users (
            """.trimIndent()
        )
        assertContains(sql, "    email TEXT NOT NULL,")
    }

    @Test
    fun `table rebuild warns about lost constraints indexes and triggers`() {
        val from = parsed("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT UNIQUE, legacy TEXT, CHECK (email <> ''))")
        val to = parsed("CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT UNIQUE, CHECK (email <> ''))")

        val sql = generator.generateMigration(from, to)

        assertContains(sql, "-- WARNING: dropping users also drops its indexes and triggers")
        assertContains(
            sql,
            """
            -- WARNING: the statement below leaves out parts of users that this draft cannot write. Add them back by hand before running it:
            --   email: UNIQUE
            --   CHECK (email <> '')
            CREATE TABLE users__new (
            """.trimIndent()
        )
    }

    @Test
    fun `add column and MySQL modify column warn about the constraints they cannot write`() {
        val from = parsed("CREATE TABLE users (id INT PRIMARY KEY AUTO_INCREMENT, name VARCHAR(50) COLLATE utf8mb4_bin)")
        val to = parsed(
            "CREATE TABLE users (id BIGINT PRIMARY KEY AUTO_INCREMENT, name VARCHAR(50) COLLATE utf8mb4_bin, email VARCHAR(255) UNIQUE, age INT)"
        )

        val sql = generator.generateMigration(from, to, SqlDialect.MYSQL)

        assertContains(sql, "--   id: AUTO_INCREMENT\nALTER TABLE users MODIFY COLUMN id BIGINT PRIMARY KEY;")
        assertContains(sql, "--   email: UNIQUE\nALTER TABLE users ADD COLUMN email VARCHAR(255);")
        assertContains(sql, "\n\nALTER TABLE users ADD COLUMN age INT;")
        assertFalse(sql.contains("name:"), "an untouched column needs no warning")
    }

    @Test
    fun `MySQL rebuild says which foreign key names it could not keep`() {
        val fk = ForeignKey(listOf("org_id"), "orgs", listOf("id"), constraintName = "fk_users_org")
        val before = TableSchema("users", listOf(ColumnDef("org_id", "INT"), ColumnDef("legacy", "TEXT")), foreignKeys = listOf(fk))
        val after = TableSchema("users", listOf(ColumnDef("org_id", "INT")), foreignKeys = listOf(fk))

        val mysql = generator.generateMigration(schemaVersion(1, before), schemaVersion(2, after), SqlDialect.MYSQL)
        val postgres = generator.generateMigration(schemaVersion(1, before), schemaVersion(2, after), SqlDialect.POSTGRESQL)

        assertContains(mysql, "--   foreign key name fk_users_org")
        assertContains(mysql, "    FOREIGN KEY (org_id) REFERENCES orgs(id)")
        assertFalse(mysql.contains("CONSTRAINT fk_users_org"))
        assertContains(postgres, "    CONSTRAINT fk_users_org FOREIGN KEY (org_id) REFERENCES orgs(id)")
    }

    @Test
    fun `creates referenced tables first and drops them last`() {
        val tables = parsed(
            "CREATE TABLE accounts (id INTEGER PRIMARY KEY, org_id INTEGER REFERENCES orgs(id));",
            "CREATE TABLE orgs (id INTEGER PRIMARY KEY);"
        ).tables
        val empty = SchemaVersion(MigrationVersion.of(1), emptyMap(), null)
        val full = SchemaVersion(MigrationVersion.of(2), tables, null)

        val create = generator.generateMigration(empty, full)
        val drop = generator.generateMigration(full, empty)

        assertTrue(create.indexOf("CREATE TABLE orgs") < create.indexOf("CREATE TABLE accounts"))
        assertTrue(drop.indexOf("DROP TABLE IF EXISTS accounts") < drop.indexOf("DROP TABLE IF EXISTS orgs"))
    }

    @Test
    fun `adds a key that closes a cycle after both tables exist`() {
        val a = TableSchema(
            name = "a",
            columns = listOf(ColumnDef("id", "INTEGER", nullable = false, isPrimaryKey = true), ColumnDef("b_id", "INTEGER")),
            primaryKey = listOf("id"),
            foreignKeys = listOf(ForeignKey(listOf("b_id"), "b", listOf("id")))
        )
        val b = TableSchema(
            name = "b",
            columns = listOf(ColumnDef("id", "INTEGER", nullable = false, isPrimaryKey = true), ColumnDef("a_id", "INTEGER")),
            primaryKey = listOf("id"),
            foreignKeys = listOf(ForeignKey(listOf("a_id"), "a", listOf("id")))
        )
        val sql = generator.generateMigration(
            SchemaVersion(MigrationVersion.of(1), emptyMap(), null),
            SchemaVersion(MigrationVersion.of(2), mapOf("a" to a, "b" to b), null),
            SqlDialect.POSTGRESQL
        )

        assertTrue(sql.indexOf("CREATE TABLE b") < sql.indexOf("CREATE TABLE a"))
        assertContains(sql, "ALTER TABLE b ADD FOREIGN KEY (a_id) REFERENCES a(id);")
        assertEquals(1, Regex("REFERENCES a\\(id\\)").findAll(sql).count())
    }

    @Test
    fun `creates a new table before an existing table gains a key to it`() {
        val sql = generator.generateMigration(
            parsedVersion(1, "CREATE TABLE orders (id INTEGER PRIMARY KEY);"),
            parsedVersion(
                2,
                "CREATE TABLE orders (id INTEGER PRIMARY KEY, vendor_id INTEGER REFERENCES vendors(id));",
                "CREATE TABLE vendors (id INTEGER PRIMARY KEY);"
            ),
            SqlDialect.POSTGRESQL
        )

        val create = sql.indexOf("CREATE TABLE vendors")
        val firstReference = sql.indexOf("REFERENCES vendors(id)")
        assertTrue(create >= 0 && firstReference > create, sql)
    }

    @Test
    fun `adds a new table's key to a column an existing table only gains here after that change`() {
        val sql = generator.generateMigration(
            parsedVersion(1, "CREATE TABLE orders (id INTEGER PRIMARY KEY);"),
            parsedVersion(
                2,
                "CREATE TABLE orders (id INTEGER PRIMARY KEY, code TEXT UNIQUE);",
                "CREATE TABLE notes (id INTEGER PRIMARY KEY, order_code TEXT REFERENCES orders(code));"
            ),
            SqlDialect.POSTGRESQL
        )

        assertContains(sql, "ALTER TABLE notes ADD FOREIGN KEY (order_code) REFERENCES orders(code);")
        assertTrue(sql.indexOf("ALTER TABLE notes ADD FOREIGN KEY") > sql.indexOf("code TEXT"), sql)
        assertFalse(sql.substringAfter("CREATE TABLE notes").substringBefore(");").contains("REFERENCES"), sql)
    }

    @Test
    fun `adds a new table's key to a table rebuilt here after the rebuild`() {
        val sql = generator.generateMigration(
            parsedVersion(1, "CREATE TABLE orders (id INTEGER PRIMARY KEY, legacy TEXT);"),
            parsedVersion(
                2,
                "CREATE TABLE orders (id INTEGER PRIMARY KEY);",
                "CREATE TABLE refunds (id INTEGER PRIMARY KEY, order_id INTEGER REFERENCES orders(id));"
            ),
            SqlDialect.POSTGRESQL
        )

        val key = sql.indexOf("ALTER TABLE refunds ADD FOREIGN KEY (order_id) REFERENCES orders(id);")
        assertTrue(key >= 0, sql)
        val change = Regex("ALTER TABLE orders|DROP TABLE orders").find(sql)?.range?.first ?: -1
        assertTrue(change in 0 until key, sql)
        assertFalse(sql.substringAfter("CREATE TABLE refunds").substringBefore(");").contains("REFERENCES"), sql)
    }

    @Test
    fun `postgres takes keys off a rebuilt table before the drop and puts them back after the rename`() {
        val sql = generator.generateMigration(
            parsedVersion(
                1,
                "CREATE TABLE customers (id INTEGER PRIMARY KEY, legacy TEXT, parent_id INTEGER REFERENCES customers(id));",
                "CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id) ON DELETE CASCADE);",
                "CREATE TABLE notes (id INTEGER PRIMARY KEY, customer_id INTEGER, CONSTRAINT note_owner FOREIGN KEY (customer_id) REFERENCES customers(id));",
                "CREATE TABLE audits (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id));"
            ),
            parsedVersion(
                2,
                "CREATE TABLE customers (id INTEGER PRIMARY KEY, parent_id INTEGER REFERENCES customers(id));",
                "CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id) ON DELETE CASCADE);",
                "CREATE TABLE notes (id INTEGER PRIMARY KEY, customer_id INTEGER, CONSTRAINT note_owner FOREIGN KEY (customer_id) REFERENCES customers(id));"
            ),
            SqlDialect.POSTGRESQL
        )

        assertInOrder(
            sql,
            "orders_customer_id_fkey is the name PostgreSQL gives it by default",
            "ALTER TABLE orders DROP CONSTRAINT orders_customer_id_fkey;",
            "ALTER TABLE audits DROP CONSTRAINT audits_customer_id_fkey;",
            "CREATE TABLE customers__new (",
            "DROP TABLE customers;",
            "ALTER TABLE customers__new RENAME TO customers;",
            "ALTER TABLE customers ADD CONSTRAINT customers_parent_id_fkey FOREIGN KEY (parent_id) REFERENCES customers(id);",
            "--   customer_id: ON DELETE CASCADE\nALTER TABLE orders ADD CONSTRAINT orders_customer_id_fkey",
            "DROP TABLE IF EXISTS audits;"
        )
        assertInOrder(
            sql,
            "ALTER TABLE notes DROP CONSTRAINT note_owner;",
            "DROP TABLE customers;",
            "ALTER TABLE notes ADD CONSTRAINT note_owner FOREIGN KEY (customer_id) REFERENCES customers(id);"
        )
        assertFalse(sql.contains("ALTER TABLE audits ADD"), sql)
        assertFalse(sql.substringAfter("CREATE TABLE customers__new (").substringBefore(");").contains("REFERENCES"), sql)
    }

    @Test
    fun `a postgres rebuild leaves the timeline with the keys of the target schema`() {
        val before = listOf(
            "CREATE TABLE customers (id INTEGER PRIMARY KEY, legacy TEXT, parent_id INTEGER REFERENCES customers(id));",
            "CREATE TABLE orders (id INTEGER PRIMARY KEY, old TEXT, customer_id INTEGER REFERENCES customers(id));"
        )
        val target = parsedVersion(
            2,
            "CREATE TABLE customers (id INTEGER PRIMARY KEY, parent_id INTEGER REFERENCES customers(id));",
            "CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id));"
        )
        val sql = generator.generateMigration(parsedVersion(1, *before.toTypedArray()), target, SqlDialect.POSTGRESQL)
        val statements = sql.lines().filterNot { it.startsWith("--") }.joinToString("\n")
            .split(";").map { it.trim() }.filter { it.isNotEmpty() }

        val result = parsed(*(before + statements).toTypedArray())

        fun keys(version: SchemaVersion) = version.tables.mapValues { (_, table) ->
            table.foreignKeys.map { Triple(it.columns, it.referencedTable, it.referencedColumns) }
        }
        assertEquals(keys(target), keys(result))
    }

    @Test
    fun `postgres names a long unnamed key the way the server cuts it`() {
        val table = "a_table_name_that_is_long_enough_to_matter_here"
        val column = "a_column_name_that_is_long_too"
        val sql = generator.generateMigration(
            parsedVersion(
                1,
                "CREATE TABLE t (id INTEGER PRIMARY KEY, legacy TEXT);",
                "CREATE TABLE $table (id INTEGER PRIMARY KEY, $column INTEGER REFERENCES t(id));"
            ),
            parsedVersion(
                2,
                "CREATE TABLE t (id INTEGER PRIMARY KEY);",
                "CREATE TABLE $table (id INTEGER PRIMARY KEY, $column INTEGER REFERENCES t(id));"
            ),
            SqlDialect.POSTGRESQL
        )

        assertContains(sql, "DROP CONSTRAINT a_table_name_that_is_long_eno_a_column_name_that_is_long_t_fkey;")
    }

    @Test
    fun `MySQL pauses its key checks only around the drop of a table that keys point at`() {
        val orders = "CREATE TABLE orders (id INT PRIMARY KEY, customer_id INT, FOREIGN KEY (customer_id) REFERENCES customers(id));"
        val from = arrayOf("CREATE TABLE customers (id INT PRIMARY KEY, legacy TEXT);", orders)
        val to = arrayOf("CREATE TABLE customers (id INT PRIMARY KEY);", orders)

        val referenced = generator.generateMigration(parsedVersion(1, *from), parsedVersion(2, *to), SqlDialect.MYSQL)
        val alone = generator.generateMigration(parsedVersion(1, from[0]), parsedVersion(2, to[0]), SqlDialect.MYSQL)

        assertContains(
            referenced,
            "SET FOREIGN_KEY_CHECKS=0;\n\nDROP TABLE customers;\n\nRENAME TABLE customers__new TO customers;\n\nSET FOREIGN_KEY_CHECKS=1;"
        )
        assertFalse(alone.contains("FOREIGN_KEY_CHECKS"), alone)
    }

    @Test
    fun `a generic rebuild warns about the keys that point at the table`() {
        val orders = "CREATE TABLE orders (id INTEGER PRIMARY KEY, customer_id INTEGER REFERENCES customers(id));"

        val sql = generator.generateMigration(
            parsedVersion(1, "CREATE TABLE customers (id INTEGER PRIMARY KEY, legacy TEXT);", orders),
            parsedVersion(2, "CREATE TABLE customers (id INTEGER PRIMARY KEY);", orders)
        )

        assertContains(sql, "-- WARNING: foreign keys point at customers (orders.customer_id)")
    }

    private fun assertInOrder(text: String, vararg parts: String) {
        var from = 0
        parts.forEach { part ->
            val at = text.indexOf(part, from)
            assertTrue(at >= 0, "expected after position $from: $part\n\n$text")
            from = at + part.length
        }
    }

    private fun parsedVersion(version: Int, vararg statements: String): SchemaVersion =
        parsed(*statements).copy(version = MigrationVersion.of(version.toLong()), migrationFile = null)

    private fun parsed(vararg statements: String): SchemaVersion =
        SqlParser().buildSchemaTimeline(statements.toList(), emptyList()).single()

    private fun schemaVersion(version: Int, table: TableSchema): SchemaVersion =
        SchemaVersion(
            version = MigrationVersion.of(version.toLong()),
            tables = mapOf(table.name to table),
            migrationFile = null
        )
}
