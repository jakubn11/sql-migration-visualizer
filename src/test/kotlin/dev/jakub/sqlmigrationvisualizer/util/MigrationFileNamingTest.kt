package dev.jakub.sqlmigrationvisualizer.util

import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class MigrationFileNamingTest {

    @Test
    fun `default pattern follows the latest Flyway migration`() {
        val pattern = MigrationFileNaming.effectivePattern("{version}", listOf("V1__create_users.sql", "V2__add_orders.sql"))

        assertEquals("V{version}__{name}", pattern)
        assertEquals(
            "V3__add_index.sql",
            MigrationFileNaming.buildFileName(pattern, MigrationVersion.of(3), "add index", "sql")
        )
    }

    @Test
    fun `default pattern keeps a lowercase v and a version_name separator`() {
        assertEquals("v{version}__{name}", MigrationFileNaming.effectivePattern("{version}", listOf("v1__init.sql")))
        assertEquals("{version}_{name}", MigrationFileNaming.effectivePattern("", listOf("20240115103045_create_users.sql")))
        assertEquals("{version}-{name}", MigrationFileNaming.effectivePattern("{version}", listOf("12-add-users.sql")))
    }

    @Test
    fun `default pattern stays for bare versions, golang-migrate files and an empty project`() {
        assertEquals("{version}", MigrationFileNaming.effectivePattern("{version}", listOf("1.sqm", "2.sqm")))
        assertEquals("{version}", MigrationFileNaming.effectivePattern("{version}", listOf("000002_add_orders.up.sql")))
        assertEquals("{version}", MigrationFileNaming.effectivePattern("{version}", emptyList()))
    }

    @Test
    fun `a pattern the user set wins over existing files`() {
        assertEquals(
            "{timestamp}_{name}",
            MigrationFileNaming.effectivePattern("{timestamp}_{name}", listOf("V1__create_users.sql"))
        )
    }

    @Test
    fun `builds migration file names from configurable pattern`() {
        val fileName = MigrationFileNaming.buildFileName(
            pattern = "V{version}__{name}",
            version = MigrationVersion.of(12),
            name = "Add User Audit Log",
            extension = "sql",
            now = LocalDateTime.of(2026, 4, 6, 10, 30, 45)
        )

        assertEquals("V12__add_user_audit_log.sql", fileName)
    }

    @Test
    fun `supports timestamp token and extension placeholder`() {
        val fileName = MigrationFileNaming.buildFileName(
            pattern = "{timestamp}_{name}.{extension}",
            version = MigrationVersion.of(3),
            name = "Seed Roles",
            extension = "sqm",
            now = LocalDateTime.of(2026, 4, 6, 10, 30, 45)
        )

        assertEquals("20260406103045_seed_roles.sqm", fileName)
    }

    @Test
    fun `renumber preserves underscore-suffixed naming`() {
        assertEquals("7_add_users.sql", MigrationFileNaming.renumberFileName("3_add_users.sql", MigrationVersion.of(7)))
    }

    @Test
    fun `renumber preserves Flyway prefix style`() {
        assertEquals("V12__create_orders.sql", MigrationFileNaming.renumberFileName("V3__create_orders.sql", MigrationVersion.of(12)))
        assertEquals("v12__create_orders.sqm", MigrationFileNaming.renumberFileName("v3__create_orders.sqm", MigrationVersion.of(12)))
    }

    @Test
    fun `renumber replaces a dotted or underscored Flyway version`() {
        assertEquals("V2__add_index.sql", MigrationFileNaming.renumberFileName("V1.1__add_index.sql", MigrationVersion.of(2)))
        assertEquals("V1.2__add_index.sql", MigrationFileNaming.renumberFileName("V1_1__add_index.sql", MigrationVersion.parse("1.2")!!))
        assertEquals(
            "V202401151031__create_users.sql",
            MigrationFileNaming.renumberFileName("V202401151030__create_users.sql", MigrationVersion.parse("202401151031")!!)
        )
    }

    @Test
    fun `builds a Flyway name with a dotted version`() {
        val fileName = MigrationFileNaming.buildFileName(
            pattern = "V{version}__{name}",
            version = MigrationVersion.parse("1.2")!!,
            name = "Add Index",
            extension = "sql"
        )

        assertEquals("V1.2__add_index.sql", fileName)
    }

    @Test
    fun `renumbering a golang-migrate up script renames its down script to the same version`() {
        assertEquals("000002_add_email.down.sql", MigrationFileNaming.downTwinName("000002_add_email.up.sql"))
        assertEquals("3_x.DOWN.SQM", MigrationFileNaming.downTwinName("3_x.UP.SQM"))
        assertEquals(null, MigrationFileNaming.downTwinName("3_add_users.sql"))
        assertEquals(null, MigrationFileNaming.downTwinName("V3__setup.sql"))
        assertEquals("000007_add_email.up.sql", MigrationFileNaming.renumberFileName("000002_add_email.up.sql", MigrationVersion.of(7)))
        assertEquals("000007_add_email.down.sql", MigrationFileNaming.renumberFileName("000002_add_email.down.sql", MigrationVersion.of(7)))
    }

    @Test
    fun `renumber keeps a zero-padded version's width`() {
        assertEquals("000003_a.up.sql", MigrationFileNaming.renumberFileName("000002_a.up.sql", MigrationVersion.of(3)))
        assertEquals("0006__x.sql", MigrationFileNaming.renumberFileName("0005__x.sql", MigrationVersion.of(6)))
        assertEquals("0100_x.sql", MigrationFileNaming.renumberFileName("0099_x.sql", MigrationVersion.of(100)))
        assertEquals("0004.sql", MigrationFileNaming.renumberFileName("0003.sql", MigrationVersion.of(4)))
        assertEquals("V0006__x.sql", MigrationFileNaming.renumberFileName("V0005__x.sql", MigrationVersion.of(6)))
    }

    @Test
    fun `renumber takes more digits when the new version is wider than the padding`() {
        assertEquals("1000_x.sql", MigrationFileNaming.renumberFileName("0099_x.sql", MigrationVersion.of(1000)))
        assertEquals("V123__x.sql", MigrationFileNaming.renumberFileName("V01__x.sql", MigrationVersion.of(123)))
    }

    @Test
    fun `renumber leaves an unpadded version unpadded`() {
        assertEquals("3_a.sql", MigrationFileNaming.renumberFileName("2_a.sql", MigrationVersion.of(3)))
        assertEquals("100_a.sql", MigrationFileNaming.renumberFileName("10_a.sql", MigrationVersion.of(100)))
        assertEquals("1_init.sql", MigrationFileNaming.renumberFileName("0_init.sql", MigrationVersion.of(1)))
    }

    @Test
    fun `renumber writes a multi-part Flyway version or a dotted new version unpadded`() {
        assertEquals("V2__x.sql", MigrationFileNaming.renumberFileName("V01.1__x.sql", MigrationVersion.of(2)))
        assertEquals("V2__x.sql", MigrationFileNaming.renumberFileName("V01_1__x.sql", MigrationVersion.of(2)))
        assertEquals("V1.2__x.sql", MigrationFileNaming.renumberFileName("V0001__x.sql", MigrationVersion.parse("1.2")!!))
    }

    @Test
    fun `renumber handles plain numeric file names`() {
        assertEquals("9.sql", MigrationFileNaming.renumberFileName("3.sql", MigrationVersion.of(9)))
    }

    @Test
    fun `renumber returns null for unrecognised name`() {
        assertEquals(null, MigrationFileNaming.renumberFileName("not-a-migration.txt", MigrationVersion.of(5)))
    }

    @Test
    fun `nextFreeVersion returns one past the maximum used`() {
        assertEquals(MigrationVersion.of(4), MigrationFileNaming.nextFreeVersion(versions(1, 2, 3)))
        assertEquals(MigrationVersion.of(11), MigrationFileNaming.nextFreeVersion(versions(10, 3, 7)))
        assertEquals(MigrationVersion.of(1), MigrationFileNaming.nextFreeVersion(emptyList()))
    }

    @Test
    fun `nextFreeVersion is a whole number after dotted and timestamp versions`() {
        assertEquals(MigrationVersion.of(2), MigrationFileNaming.nextFreeVersion(listOf("1", "1.2", "1.10").map { MigrationVersion.parse(it)!! }))
        assertEquals(
            MigrationVersion.parse("202401151031"),
            MigrationFileNaming.nextFreeVersion(listOf("3", "202401151030").map { MigrationVersion.parse(it)!! })
        )
    }

    private fun versions(vararg values: Long) = values.map { MigrationVersion.of(it) }
}
