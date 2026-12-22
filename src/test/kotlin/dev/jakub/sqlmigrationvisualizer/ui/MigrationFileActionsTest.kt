package dev.jakub.sqlmigrationvisualizer.ui

import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.parser.MigrationScanner
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentSynchronizationVetoer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The panel's renumber and delete on real files, through the same undoable command the
 * bridge runs them in. A platform fixture, unlike the rest of the suite: renaming,
 * deleting and undoing need the IDE's file system and undo manager.
 */
class MigrationFileActionsTest : BasePlatformTestCase() {

    private lateinit var dir: VirtualFile

    override fun setUp() {
        super.setUp()
        dir = myFixture.tempDirFixture.findOrCreateDir("db/migrations")
    }

    fun `test renumber renames the up script and its down script in one undoable command`() {
        val up = file("000002_a.up.sql")
        file("000002_a.down.sql")
        file("000002_b.up.sql")

        renumber(up, 3)

        assertEquals(listOf("000002_b.up.sql", "000003_a.down.sql", "000003_a.up.sql"), names())

        undo()

        assertEquals(listOf("000002_a.down.sql", "000002_a.up.sql", "000002_b.up.sql"), names())
    }

    fun `test renumber refuses and renames nothing when the new up name is taken`() {
        val up = file("000002_a.up.sql")
        file("000002_a.down.sql")
        file("000003_a.up.sql")

        assertRefused { renumber(up, 3) }

        assertEquals(listOf("000002_a.down.sql", "000002_a.up.sql", "000003_a.up.sql"), names())
    }

    fun `test renumber refuses and renames nothing when the new down name is taken`() {
        val up = file("000002_a.up.sql")
        file("000002_a.down.sql")
        file("000003_a.down.sql")

        assertRefused { renumber(up, 3) }

        assertEquals(listOf("000002_a.down.sql", "000002_a.up.sql", "000003_a.down.sql"), names())
    }

    fun `test renumber leaves an unpadded up script and its down script unpadded`() {
        val up = file("2_a.up.sql")
        file("2_a.down.sql")

        renumber(up, 10)

        assertEquals(listOf("10_a.down.sql", "10_a.up.sql"), names())
    }

    fun `test delete takes the down script with the up script and one undo brings both back`() {
        val up = file("000002_a.up.sql", "CREATE TABLE a (id INT);")
        file("000002_a.down.sql", "DROP TABLE a;")
        file("000002_b.up.sql")

        delete(up)

        assertEquals(listOf("000002_b.up.sql"), names())

        undo()

        assertEquals(listOf("000002_a.down.sql", "000002_a.up.sql", "000002_b.up.sql"), names())
        assertEquals("CREATE TABLE a (id INT);", text("000002_a.up.sql"))
        assertEquals("DROP TABLE a;", text("000002_a.down.sql"))
    }

    fun `test delete leaves every file that is not the exact down script`() {
        val up = file("000002_a.up.sql")
        file("000002_a.down.sqm")
        file("000002_a.DOWN.sql")
        file("000002_b.down.sql")
        file("000002_a.down.sql.bak")
        val nested = myFixture.tempDirFixture.findOrCreateDir("db/migrations/sub")
        myFixture.tempDirFixture.createFile("db/migrations/sub/000002_a.down.sql", "")

        delete(up)

        assertEquals(
            listOf("000002_a.DOWN.sql", "000002_a.down.sql.bak", "000002_a.down.sqm", "000002_b.down.sql", "sub"),
            names()
        )
        assertNotNull(nested.findChild("000002_a.down.sql"))
    }

    fun `test deleting a down script or a plain migration deletes only that file`() {
        file("000002_a.up.sql")
        val down = file("000002_a.down.sql")
        val plain = file("3_c.sql")
        file("3_c.down.sql")

        delete(down)
        delete(plain)

        assertEquals(listOf("000002_a.up.sql", "3_c.down.sql"), names())
    }

    fun `test the scan names the down script the delete would take`() {
        val up = file("000002_a.up.sql")
        val lone = file("000003_b.up.sql")
        file("000002_a.down.sql")

        assertEquals("000002_a.down.sql", MigrationScanner.downTwinOf(up)?.name)
        assertNull(MigrationScanner.downTwinOf(lone))
    }

    fun `test a finished write is reported as a success after the file has the content`() {
        val target = file("1_a.sql", "SELECT 1;")
        val outcome = write(target, "SELECT 2;") { text("1_a.sql") }

        assertEquals("saved: SELECT 2;", outcome)
    }

    fun `test writing a read-only file is reported as a failure`() {
        val target = file("1_a.sql", "SELECT 1;")
        WriteAction.run<Throwable> { target.isWritable = false }
        try {
            val outcome = write(target, "SELECT 2;") { "" }

            assertTrue(outcome, outcome.startsWith("failed: "))
            assertEquals("SELECT 1;", text("1_a.sql"))
        } finally {
            WriteAction.run<Throwable> { target.isWritable = true }
        }
    }

    fun `test a write that never reaches the disk is reported as a failure`() {
        val target = file("1_a.sql", "SELECT 1;")
        val refuseSaves = object : FileDocumentSynchronizationVetoer() {
            override fun maySaveDocument(document: Document, isSaveExplicit: Boolean): Boolean = false
        }
        val disposable = com.intellij.openapi.util.Disposer.newDisposable(testRootDisposable)
        FileDocumentSynchronizationVetoer.EP_NAME.point.registerExtension(refuseSaves, disposable)
        val outcome = try {
            write(target, "SELECT 2;") { "" }
        } finally {
            com.intellij.openapi.util.Disposer.dispose(disposable)
        }

        assertEquals("failed: 1_a.sql could not be written to disk.", outcome)
    }

    private fun write(target: VirtualFile, content: String, onSaved: () -> String): String {
        var outcome = "nothing reported"
        MigrationFileActions.reportOutcome(
            action = {
                MigrationFileActions.undoableCommand(project, "Save Migration ${target.name}") {
                    MigrationFileActions.write(target, content)
                }
            },
            onSuccess = { outcome = "saved: ${onSaved()}" },
            onFailure = { outcome = "failed: $it" }
        )
        return outcome
    }

    private fun file(name: String, content: String = "SELECT 1;"): VirtualFile =
        myFixture.tempDirFixture.createFile("db/migrations/$name", content)

    private fun names(): List<String> = dir.children.map { it.name }.sorted()

    private fun text(name: String): String = String(dir.findChild(name)!!.contentsToByteArray(), Charsets.UTF_8)

    private fun renumber(file: VirtualFile, version: Long) =
        MigrationFileActions.undoableCommand(project, "Renumber Migration ${file.name}") {
            MigrationFileActions.renumber(file, MigrationVersion.of(version), this)
        }

    private fun delete(file: VirtualFile) =
        MigrationFileActions.undoableCommand(project, "Delete Migration ${file.name}") {
            MigrationFileActions.delete(project, file, this)
        }

    private fun undo() {
        val undoManager = UndoManager.getInstance(project)
        assertTrue(undoManager.isUndoAvailable(null))
        undoManager.undo(null)
    }

    private fun assertRefused(action: () -> Unit) {
        val error = runCatching(action).exceptionOrNull()
        assertTrue("expected the renumber to be refused", error is IllegalStateException)
        assertTrue(error!!.message.orEmpty().contains("already exists"))
    }
}
