package dev.jakub.sqlmigrationvisualizer.parser

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.TableSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SqlParserTest {

    private val parser = SqlParser()

    @Test
    fun `buildSchemaTimeline tracks rename and drop column changes`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE users (
              id INTEGER PRIMARY KEY,
              name TEXT NOT NULL
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sqm",
            fileName = "1.sqm",
            statements = listOf(
                "ALTER TABLE users RENAME COLUMN name TO full_name",
                "ALTER TABLE users DROP COLUMN full_name"
            ),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val versionOne = timeline.last()
        val usersTable = versionOne.tables["users"]

        assertNotNull(usersTable)
        assertEquals(listOf("id"), usersTable.columns.map { it.name })
        assertTrue(versionOne.changesSummary?.tablesModified?.contains("users") == true)
        assertEquals(listOf("name"), versionOne.changesSummary?.columnsRemoved?.get("users"))
    }

    @Test
    fun `buildSchemaTimeline supports postgres alter column statements`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE public.users (
              id BIGINT PRIMARY KEY,
              email TEXT
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf(
                "ALTER TABLE ONLY public.users ALTER COLUMN email TYPE VARCHAR(255)",
                "ALTER TABLE ONLY public.users ALTER COLUMN email SET NOT NULL",
                "ALTER TABLE ONLY public.users ALTER COLUMN email SET DEFAULT 'unknown@example.com'"
            ),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val usersTable = timeline.last().tables["public.users"]

        assertNotNull(usersTable)
        val emailColumn = usersTable.columns.firstOrNull { it.name == "email" }
        assertNotNull(emailColumn)
        assertEquals("VARCHAR(255)", emailColumn.type)
        assertEquals(false, emailColumn.nullable)
        assertEquals("'unknown@example.com'", emailColumn.defaultValue)
    }

    @Test
    fun `buildSchemaTimeline supports common mysql style change column and table rename`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE users (
              id BIGINT PRIMARY KEY
            )
            """.trimIndent(),
            """
            CREATE TABLE posts (
              id BIGINT PRIMARY KEY,
              user_id BIGINT REFERENCES users(id)
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf(
                "ALTER TABLE posts CHANGE COLUMN user_id author_id BIGINT NOT NULL REFERENCES users(id)",
                "ALTER TABLE users RENAME TO app_users"
            ),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val versionOne = timeline.last()
        val postsTable = versionOne.tables["posts"]
        val usersTable = versionOne.tables["app_users"]

        assertNotNull(postsTable)
        assertNotNull(usersTable)
        val authorId = postsTable.columns.firstOrNull { it.name == "author_id" }
        assertNotNull(authorId)
        assertEquals("BIGINT", authorId.type)
        assertEquals(false, authorId.nullable)
        assertEquals(1, postsTable.foreignKeys.size)
        assertEquals(listOf("author_id"), postsTable.foreignKeys.first().columns)
        assertEquals("app_users", postsTable.foreignKeys.first().referencedTable)
        assertEquals(listOf("id"), postsTable.foreignKeys.first().referencedColumns)
    }

    @Test
    fun `buildSchemaTimeline removes dependent foreign keys when referenced column is dropped`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE users (
              id BIGINT PRIMARY KEY,
              external_id TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE sessions (
              id BIGINT PRIMARY KEY,
              user_external_id TEXT REFERENCES users(external_id)
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf("ALTER TABLE users DROP COLUMN external_id"),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val sessionsTable = timeline.last().tables["sessions"]

        assertNotNull(sessionsTable)
        assertTrue(sessionsTable.foreignKeys.isEmpty())
    }

    @Test
    fun `buildSchemaTimeline supports dropping named foreign key constraints`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE orders (
              id BIGINT PRIMARY KEY,
              user_id BIGINT,
              CONSTRAINT fk_orders_users FOREIGN KEY (user_id) REFERENCES users(id)
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf("ALTER TABLE orders DROP CONSTRAINT fk_orders_users"),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val ordersTable = timeline.last().tables["orders"]

        assertNotNull(ordersTable)
        assertTrue(ordersTable.foreignKeys.isEmpty())
    }

    @Test
    fun `buildSchemaTimeline accumulates schema across multiple sequential migrations`() {
        val migration1 = MigrationFile(
            version = MigrationVersion.of(1), filePath = "/tmp/1.sql", fileName = "1.sql", rawContent = "",
            statements = listOf("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
        )
        val migration2 = MigrationFile(
            version = MigrationVersion.of(2), filePath = "/tmp/2.sql", fileName = "2.sql", rawContent = "",
            statements = listOf(
                "CREATE TABLE posts (id INTEGER PRIMARY KEY, user_id INTEGER REFERENCES users(id))",
                "ALTER TABLE users ADD COLUMN email TEXT"
            )
        )

        val timeline = parser.buildSchemaTimeline(emptyList(), listOf(migration1, migration2))

        assertEquals(3, timeline.size)
        val finalState = timeline.last()
        assertNotNull(finalState.tables["users"])
        assertNotNull(finalState.tables["posts"])
        val emailCol = finalState.tables["users"]!!.columns.firstOrNull { it.name == "email" }
        assertNotNull(emailCol)
        assertEquals(1, finalState.tables["posts"]!!.foreignKeys.size)
        assertEquals("users", finalState.tables["posts"]!!.foreignKeys.first().referencedTable)
    }

    @Test
    fun `buildSchemaTimeline parses table-level constraint foreign key`() {
        val baseline = listOf(
            "CREATE TABLE users (id INTEGER PRIMARY KEY)",
            """
            CREATE TABLE orders (
              id INTEGER PRIMARY KEY,
              user_id INTEGER NOT NULL,
              CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES users(id)
            )
            """.trimIndent()
        )

        val timeline = parser.buildSchemaTimeline(baseline, emptyList())
        val ordersTable = timeline.first().tables["orders"]

        assertNotNull(ordersTable)
        assertEquals(1, ordersTable.foreignKeys.size)
        val fk = ordersTable.foreignKeys.first()
        assertEquals(listOf("user_id"), fk.columns)
        assertEquals("users", fk.referencedTable)
        assertEquals(listOf("id"), fk.referencedColumns)
        assertFalse(ordersTable.columns.any { it.name == "CONSTRAINT" })
    }

    @Test
    fun `buildSchemaTimeline supports mysql drop primary key`() {
        val baselineStatements = listOf(
            """
            CREATE TABLE users (
              id BIGINT PRIMARY KEY,
              email TEXT
            )
            """.trimIndent()
        )
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf("ALTER TABLE users DROP PRIMARY KEY"),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val usersTable = timeline.last().tables["users"]

        assertNotNull(usersTable)
        assertTrue(usersTable.primaryKey.isEmpty())
        assertTrue(usersTable.columns.none { it.isPrimaryKey })
    }

    @Test
    fun `alter table resolves the target regardless of identifier case`() {
        val baselineStatements = listOf("CREATE TABLE users (id INTEGER PRIMARY KEY)")
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf("ALTER TABLE Users ADD COLUMN email TEXT"),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))
        val usersTable = timeline.last().tables["users"]

        assertNotNull(usersTable)
        assertEquals(listOf("id", "email"), usersTable.columns.map { it.name })
    }

    @Test
    fun `case-insensitive lookup keeps the originally declared spelling as the key`() {
        val baselineStatements = listOf("CREATE TABLE Orders (id INTEGER PRIMARY KEY)")
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf("ALTER TABLE orders ADD COLUMN total INTEGER"),
            rawContent = ""
        )

        val timeline = parser.buildSchemaTimeline(baselineStatements, listOf(migration))

        assertEquals(listOf("Orders"), timeline.last().tables.keys.toList())
        assertEquals(
            listOf("id", "total"),
            timeline.last().tables["Orders"]?.columns?.map { it.name }
        )
    }

    @Test
    fun `IF NOT EXISTS and IF EXISTS act the way Postgres runs them`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS email TEXT",
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS name VARCHAR(10)",
            "ALTER TABLE IF EXISTS users ADD COLUMN age INTEGER",
            "ALTER TABLE IF EXISTS missing ADD COLUMN ignored TEXT",
            "ALTER TABLE users DROP COLUMN IF EXISTS legacy",
            "ALTER TABLE users DROP COLUMN IF EXISTS never_there"
        )

        assertEquals(listOf("id", "name", "email", "age"), users.columns.map { it.name })
        assertEquals("TEXT", users.columns.first { it.name == "name" }.type)
    }

    @Test
    fun `one ALTER TABLE statement applies each of its comma-separated actions`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD COLUMN email TEXT DEFAULT 'a, b', ADD COLUMN total NUMERIC(10, 2) NOT NULL, DROP COLUMN legacy"
        )

        assertEquals(listOf("id", "name", "email", "total"), users.columns.map { it.name })
        assertEquals("'a, b'", users.columns.first { it.name == "email" }.defaultValue)
        val total = users.columns.first { it.name == "total" }
        assertEquals("NUMERIC(10, 2)", total.type)
        assertFalse(total.nullable)
    }

    @Test
    fun `constraints and indexes added by ALTER TABLE are not read as columns`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD CONSTRAINT users_name_key UNIQUE (name)",
            "ALTER TABLE users ADD UNIQUE (name)",
            "ALTER TABLE users ADD CHECK (id > 0)",
            "ALTER TABLE users ADD CONSTRAINT users_id_positive CHECK (id > 0)",
            "ALTER TABLE users ADD INDEX idx_name (name), ADD KEY idx_id USING BTREE (id)",
            "ALTER TABLE users DROP INDEX idx_name",
            "ALTER TABLE users ADD key VARCHAR(20)"
        )

        assertEquals(listOf("id", "name", "legacy", "key"), users.columns.map { it.name })
    }

    @Test
    fun `DROP TABLE removes every table it lists`() {
        val migration = MigrationFile(
            version = MigrationVersion.of(1), filePath = "/tmp/1.sql", fileName = "1.sql", rawContent = "",
            statements = listOf("DROP TABLE IF EXISTS users, posts CASCADE")
        )

        val timeline = parser.buildSchemaTimeline(
            listOf("CREATE TABLE users (id INTEGER PRIMARY KEY)", "CREATE TABLE posts (id INTEGER PRIMARY KEY)", "CREATE TABLE tags (id INTEGER)"),
            listOf(migration)
        )

        assertEquals(listOf("tags"), timeline.last().tables.keys.toList())
    }

    @Test
    fun `columns whose names start with a constraint keyword are kept in CREATE TABLE`() {
        val table = createTable(
            """
            CREATE TABLE bookings (
              id INTEGER PRIMARY KEY,
              checksum TEXT NOT NULL,
              check_in DATE,
              unique_id TEXT,
              constraint_type TEXT,
              key TEXT,
              index_position INTEGER
            )
            """.trimIndent()
        )

        assertEquals(
            listOf("id", "checksum", "check_in", "unique_id", "constraint_type", "key", "index_position"),
            table.columns.map { it.name }
        )
        assertFalse(table.columns.first { it.name == "checksum" }.nullable)
    }

    @Test
    fun `table constraints in CREATE TABLE are not read as columns`() {
        val table = createTable(
            """
            CREATE TABLE bookings (
              id INTEGER,
              room INTEGER,
              nights INTEGER,
              UNIQUE (id, room),
              unique(room),
              CHECK (nights > 0),
              check(nights < 100),
              CONSTRAINT bookings_room_positive CHECK (room > 0)
            )
            """.trimIndent()
        )

        assertEquals(listOf("id", "room", "nights"), table.columns.map { it.name })
    }

    @Test
    fun `MySQL index lines in CREATE TABLE are not read as columns`() {
        val table = createTable(
            """
            CREATE TABLE `users` (
              `id` INT NOT NULL,
              `email` VARCHAR(255),
              `name` VARCHAR(100),
              `key` VARCHAR(10),
              PRIMARY KEY (`id`),
              KEY `idx_email` (`email`),
              INDEX idx_name (name),
              KEY idx_both(email, name),
              INDEX `idx_prefix`(`name`(10)),
              UNIQUE KEY `uk_email` (`email`),
              FULLTEXT KEY `ft_name` (`name`),
              KEY `idx_hash` USING HASH (`email`)
            )
            """.trimIndent()
        )

        assertEquals(listOf("id", "email", "name", "key"), table.columns.map { it.name })
        assertEquals("VARCHAR(10)", table.columns.first { it.name == "key" }.type)
        assertEquals(listOf("id"), table.primaryKey)
    }

    private fun createTable(statement: String): TableSchema =
        parser.buildSchemaTimeline(listOf(statement), emptyList()).single().tables.values.single()

    private fun applyToUsers(vararg statements: String): TableSchema {
        val migration = MigrationFile(
            version = MigrationVersion.of(1), filePath = "/tmp/1.sql", fileName = "1.sql", rawContent = "",
            statements = statements.toList()
        )
        val timeline = parser.buildSchemaTimeline(
            listOf("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT NOT NULL, legacy TEXT)"),
            listOf(migration)
        )
        return assertNotNull(timeline.last().tables["users"])
    }
}
