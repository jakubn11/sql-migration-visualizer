package dev.jakub.sqlmigrationvisualizer.ui

import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.parser.MigrationScanner
import dev.jakub.sqlmigrationvisualizer.util.MigrationFileNaming
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile

/**
 * The panel's save, delete and renumber on a migration's file, apart from `JcefBridge` so they
 * can be run without a browser. Delete and renumber take a golang-migrate up script's down script with it.
 */
internal object MigrationFileActions {

    /**
     * Runs a panel action on project files as a named, project-wide undoable command, so
     * Edit | Undo (⌘Z) takes it back from anywhere in the IDE, not only from the file's
     * editor: a deleted migration comes back, a renumbered one gets its name back, a
     * save is reverted. A plain write action records nothing to undo.
     */
    fun undoableCommand(project: Project, name: String, action: () -> Unit) {
        WriteCommandAction.writeCommandAction(project)
            .withName(name)
            .withGlobalUndo()
            .run<Throwable> { action() }
    }

    /**
     * Runs [action] and reports how it ended: [onSuccess] only once it has finished, [onFailure] with
     * the reason if it threw. The panel says "saved" from here, never when the action is only queued.
     */
    fun reportOutcome(action: () -> Unit, onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            onFailure(e.message ?: e.javaClass.simpleName)
            return
        }
        onSuccess()
    }

    /**
     * Writes through the file's document rather than straight to disk, which is what
     * makes the change undoable (and keeps an open editor in step). The document wants
     * `\n` line breaks; the file's own separator is restored when it is saved.
     */
    fun write(file: VirtualFile, content: String) {
        val documentManager = FileDocumentManager.getInstance()
        val document = documentManager.getDocument(file)
        if (document == null) {
            VfsUtil.saveText(file, content)
            return
        }
        document.setText(StringUtil.convertLineSeparators(content))
        documentManager.saveDocument(document)
        // saveDocument shows a disk error in a dialog of its own instead of throwing it.
        check(!documentManager.isDocumentUnsaved(document)) { "${file.name} could not be written to disk." }
    }

    /**
     * Renames [file] to [newVersion], and its down script with it. Refuses, renaming
     * nothing, when either new name is taken. Call inside [undoableCommand].
     */
    fun renumber(file: VirtualFile, newVersion: MigrationVersion, requestor: Any) {
        val newName = MigrationFileNaming.renumberFileName(file.name, newVersion)
            ?: throw IllegalStateException("Unrecognised migration file name: ${file.name}")
        val parent = file.parent
        val downTwin = MigrationFileNaming.downTwinName(file.name)?.let { twinName ->
            parent?.children?.firstOrNull { !it.isDirectory && it.name.equals(twinName, ignoreCase = true) }
        }
        val newTwinName = downTwin?.let { MigrationFileNaming.renumberFileName(it.name, newVersion) }
        for (name in listOfNotNull(newName, newTwinName)) {
            if (parent?.findChild(name) != null) {
                throw IllegalStateException("A file named '$name' already exists in this directory.")
            }
        }
        file.rename(requestor, newName)
        if (downTwin != null && newTwinName != null) downTwin.rename(requestor, newTwinName)
        parent?.refresh(false, true)
    }

    /**
     * Deletes [file], and with an up script its down script ([MigrationScanner.downTwinOf]:
     * exact name, same folder). Call inside [undoableCommand].
     */
    fun delete(project: Project, file: VirtualFile, requestor: Any) {
        val parent = file.parent
        val downTwin = MigrationScanner.downTwinOf(file)
        val editors = FileEditorManager.getInstance(project)
        for (target in listOfNotNull(file, downTwin)) {
            editors.closeFile(target)
            target.delete(requestor)
        }
        parent?.refresh(false, true)
    }
}
