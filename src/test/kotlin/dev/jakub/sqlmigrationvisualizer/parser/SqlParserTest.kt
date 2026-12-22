package dev.jakub.sqlmigrationvisualizer.parser

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationRiskLevel
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.model.SchemaVersion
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
    fun `schema statements the model doesn't hold are listed on the version`() {
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf(
                "CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT)",
                "ALTER TABLE users ADD COLUMN name TEXT",
                "CREATE UNIQUE INDEX idx_users_email\n    ON users (email)",
                "create view active_users as select * from users",
                "RENAME TABLE users TO accounts",
                "INSERT INTO users (id) VALUES (1)",
                "PRAGMA foreign_keys = ON",
                "DROP INDEX idx_old"
            ),
            rawContent = ""
        )

        val summary = parser.buildSchemaTimeline(emptyList(), listOf(migration)).last().changesSummary

        assertEquals(
            listOf(
                "CREATE UNIQUE INDEX idx_users_email ON users (email)",
                "create view active_users as select * from users",
                "RENAME TABLE users TO accounts",
                "DROP INDEX idx_old"
            ),
            summary?.unmodeledStatements
        )
    }

    @Test
    fun `data statements are listed apart from schema and session statements`() {
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf(
                "BEGIN",
                "SET search_path TO app",
                "CREATE TABLE users (id INTEGER)",
                "CREATE VIEW all_users AS SELECT * FROM users",
                "UPDATE users\n   SET id = 2",
                "insert into users values (1)",
                "SELECT setval('users_id_seq', 10)",
                "PRAGMA foreign_keys=ON",
                "COMMIT"
            ),
            rawContent = ""
        )

        val summary = parser.buildSchemaTimeline(emptyList(), listOf(migration)).last().changesSummary

        assertEquals(
            listOf("UPDATE users SET id = 2", "insert into users values (1)", "SELECT setval('users_id_seq', 10)"),
            summary?.dataStatements
        )
        assertEquals(listOf("CREATE VIEW all_users AS SELECT * FROM users"), summary?.unmodeledStatements)
    }

    @Test
    fun `a long unmodeled statement is cut to one readable line`() {
        val longView = "CREATE VIEW report AS SELECT " + (1..40).joinToString(", ") { "column_$it" } + " FROM t"
        val migration = MigrationFile(
            version = MigrationVersion.of(1),
            filePath = "/tmp/1.sql",
            fileName = "1.sql",
            statements = listOf(longView),
            rawContent = ""
        )

        val listed = parser.buildSchemaTimeline(emptyList(), listOf(migration)).last()
            .changesSummary?.unmodeledStatements.orEmpty()

        assertEquals(1, listed.size)
        assertTrue(listed.single().length <= 80)
        assertTrue(listed.single().startsWith("CREATE VIEW report AS SELECT column_1"))
        assertTrue(listed.single().endsWith("…"))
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

    @Test
    fun `renaming a table is recorded as a rename and is medium risk`() {
        val version = applyToBlog("ALTER TABLE users RENAME TO accounts")

        assertEquals(mapOf("users" to "accounts"), version.changesSummary?.renames?.tables)
        assertEquals(MigrationRiskLevel.MEDIUM, version.risk?.level)
        assertEquals(listOf("Table renamed"), version.risk?.items?.map { it.title })
        assertEquals("accounts", version.tables["posts"]?.foreignKeys?.single()?.referencedTable)
    }

    @Test
    fun `renaming a column is recorded as a rename and is medium risk`() {
        val version = applyToBlog(
            "ALTER TABLE users RENAME COLUMN id TO user_id",
            "ALTER TABLE users CHANGE COLUMN name full_name TEXT NOT NULL"
        )

        assertEquals(
            mapOf("users" to mapOf("id" to "user_id", "name" to "full_name")),
            version.changesSummary?.renames?.columns
        )
        assertEquals(MigrationRiskLevel.MEDIUM, version.risk?.level)
        assertEquals(listOf("Column renamed", "Column renamed"), version.risk?.items?.map { it.title })
    }

    @Test
    fun `renames are followed through a chain and across a table rename`() {
        val version = applyToBlog(
            "ALTER TABLE users RENAME COLUMN name TO title",
            "ALTER TABLE users RENAME TO people",
            "ALTER TABLE people RENAME COLUMN title TO full_name",
            "ALTER TABLE people RENAME TO accounts"
        )

        val renames = assertNotNull(version.changesSummary).renames
        assertEquals(mapOf("users" to "accounts"), renames.tables)
        assertEquals(mapOf("accounts" to mapOf("name" to "full_name")), renames.columns)
        assertEquals(listOf("Table renamed", "Column renamed"), version.risk?.items?.map { it.title })
    }

    @Test
    fun `a column renamed and then dropped is still a dropped column`() {
        val version = applyToBlog(
            "ALTER TABLE users RENAME COLUMN name TO full_name",
            "ALTER TABLE users DROP COLUMN full_name"
        )

        assertTrue(assertNotNull(version.changesSummary).renames.columns.isEmpty())
        assertEquals(MigrationRiskLevel.HIGH, version.risk?.level)
        assertTrue(version.risk?.items?.any { it.title == "Column dropped" } == true)
    }

    @Test
    fun `a table rebuilt under a temporary name is not recorded as a rename`() {
        val version = applyToBlog(
            "CREATE TABLE users__new (id INTEGER PRIMARY KEY, full_name TEXT NOT NULL)",
            "INSERT INTO users__new (id, full_name) SELECT id, name FROM users",
            "DROP TABLE users",
            "ALTER TABLE users__new RENAME TO users",
            "CREATE TABLE drafts (id INTEGER PRIMARY KEY)",
            "ALTER TABLE drafts RENAME TO notes"
        )

        val renames = assertNotNull(version.changesSummary).renames
        assertTrue(renames.tables.isEmpty())
        assertTrue(renames.columns.isEmpty())
        assertTrue(version.risk?.items?.any { it.title == "Column dropped" } == true)
        assertFalse(version.risk?.items?.any { it.title == "Table renamed" } == true)
    }

    private fun applyToBlog(vararg statements: String): SchemaVersion {
        val migration = MigrationFile(
            version = MigrationVersion.of(1), filePath = "/tmp/1.sql", fileName = "1.sql", rawContent = "",
            statements = statements.toList()
        )
        return parser.buildSchemaTimeline(
            listOf(
                "CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT NOT NULL)",
                "CREATE TABLE posts (id INTEGER PRIMARY KEY, user_id INTEGER REFERENCES users(id))"
            ),
            listOf(migration)
        ).last()
    }

    @Test
    fun `column constraints the model does not hold are kept as written`() {
        val table = createTable(
            """
            CREATE TABLE users (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              email TEXT NOT NULL UNIQUE COLLATE NOCASE
                CHECK (email LIKE '%@%' AND email IS NOT NULL),
              org_id INTEGER REFERENCES orgs(id) ON DELETE SET NULL ON UPDATE CASCADE,
              owner_id INTEGER DEFAULT 1 REFERENCES users(id) ON DELETE SET DEFAULT,
              name TEXT CONSTRAINT name_required NOT NULL DEFAULT 'n/a',
              nickname TEXT NULL DEFAULT NULL,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """.trimIndent()
        )
        val unmodeled = table.columns.associate { it.name to it.unmodeledConstraints }

        assertEquals("AUTOINCREMENT", unmodeled["id"])
        assertEquals("UNIQUE COLLATE NOCASE CHECK (email LIKE '%@%' AND email IS NOT NULL)", unmodeled["email"])
        assertEquals("ON DELETE SET NULL ON UPDATE CASCADE", unmodeled["org_id"])
        assertEquals("ON DELETE SET DEFAULT", unmodeled["owner_id"])
        assertEquals(null, unmodeled["name"])
        assertEquals(null, unmodeled["nickname"])
        assertEquals(null, unmodeled["created_at"])
        assertEquals("1", table.columns.first { it.name == "owner_id" }.defaultValue)
        assertEquals("'n/a'", table.columns.first { it.name == "name" }.defaultValue)
    }

    @Test
    fun `table constraints the model does not hold are kept as written`() {
        val table = createTable(
            """
            CREATE TABLE memberships (
              user_id INTEGER NOT NULL,
              org_id  INTEGER NOT NULL,
              role    TEXT,
              PRIMARY KEY (user_id, org_id),
              FOREIGN KEY (user_id) REFERENCES users(id),
              CONSTRAINT fk_org FOREIGN KEY (org_id) REFERENCES orgs(id)
                ON DELETE CASCADE,
              UNIQUE (org_id, role),
              CONSTRAINT role_known CHECK (role IN ('admin', 'member')),
              KEY idx_role (role)
            )
            """.trimIndent()
        )

        assertEquals(
            listOf(
                "CONSTRAINT fk_org FOREIGN KEY (org_id) REFERENCES orgs(id) ON DELETE CASCADE",
                "UNIQUE (org_id, role)",
                "CONSTRAINT role_known CHECK (role IN ('admin', 'member'))",
                "KEY idx_role (role)"
            ),
            table.unmodeledConstraints
        )
        assertEquals(2, table.foreignKeys.size)
        assertEquals(listOf("user_id", "org_id"), table.primaryKey)
    }

    @Test
    fun `constraints added and dropped by ALTER TABLE follow the table`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD CONSTRAINT users_name_key UNIQUE (name)",
            "ALTER TABLE users ADD CONSTRAINT name_filled CHECK (name <> '')",
            "ALTER TABLE users ADD INDEX idx_legacy (legacy)",
            "ALTER TABLE users ADD COLUMN org_id INTEGER",
            "ALTER TABLE users ADD CONSTRAINT fk_org FOREIGN KEY (org_id) REFERENCES users(id) ON DELETE CASCADE",
            "ALTER TABLE users ADD COLUMN email TEXT UNIQUE",
            "ALTER TABLE users DROP CONSTRAINT users_name_key",
            "ALTER TABLE users DROP INDEX idx_legacy"
        )

        assertEquals(
            listOf(
                "CONSTRAINT name_filled CHECK (name <> '')",
                "CONSTRAINT fk_org FOREIGN KEY (org_id) REFERENCES users(id) ON DELETE CASCADE"
            ),
            users.unmodeledConstraints
        )
        assertEquals("UNIQUE", users.columns.first { it.name == "email" }.unmodeledConstraints)
    }

    private fun createTable(statement: String): TableSchema =
        parser.buildSchemaTimeline(listOf(statement), emptyList()).single().tables.values.single()

    @Test
    fun `a column named key with a space before its size is still a column`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD key varchar (255)",
            "ALTER TABLE users ADD index nvarchar (MAX)",
            "ALTER TABLE users ADD KEY idx_name (name)",
            "ALTER TABLE users ADD INDEX ((lower(name)))"
        )

        assertEquals(listOf("id", "name", "legacy", "key", "index"), users.columns.map { it.name })
        assertEquals(2, users.unmodeledConstraints.size)
    }

    @Test
    fun `a constraint goes with its dropped column and follows a renamed one`() {
        val users = applyToUsers(
            "ALTER TABLE users ADD CONSTRAINT legacy UNIQUE (name)",
            "ALTER TABLE users ADD UNIQUE (legacy, id)",
            "ALTER TABLE users ADD CONSTRAINT name_ok CHECK (name <> 'legacy' AND length(name) > 0)",
            "ALTER TABLE users DROP COLUMN legacy",
            "ALTER TABLE users RENAME COLUMN name TO login"
        )

        assertEquals(
            listOf("CONSTRAINT legacy UNIQUE (login)", "CONSTRAINT name_ok CHECK (login <> 'legacy' AND length(login) > 0)"),
            users.unmodeledConstraints
        )
    }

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
