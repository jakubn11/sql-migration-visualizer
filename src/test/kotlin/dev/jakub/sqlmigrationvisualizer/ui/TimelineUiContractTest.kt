package dev.jakub.sqlmigrationvisualizer.ui

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class TimelineUiContractTest {

    @Test
    fun `timeline history keeps explicit clear controls without renderer clearing focus`() {
        val timelineJs = resourceText("/web/timeline.js")

        assertContains(timelineJs, "clearTableHistory()")
        assertContains(timelineJs, "Clear Focus")
        assertFalse(timelineJs.contains("state.ui.timelineFocus = null"))
    }

    @Test
    fun `timeline history keeps current table history controls`() {
        val panelSource = resourceText("/web/timeline.js")
        assertContains(panelSource, "Table History")
        assertContains(panelSource, "Selected table is not in this version")
        assertContains(panelSource, "Open SQL")
        assertContains(panelSource, "Column Lineage")
        assertContains(panelSource, "Lineage")
    }

    @Test
    fun `timeline escapes file names and table names before writing markup`() {
        val timelineJs = resourceText("/web/timeline.js")

        assertContains(timelineJs, "escapeHtml(version.migrationFile.fileName)")
        assertContains(timelineJs, "escapeHtml(focusedTableName)")
        val rawInMarkup = Regex("""\$\{[^}]*\bfileName\b[^}]*}""").findAll(timelineJs)
            .map { it.value }
            .filterNot { it.contains("escapeHtml(") }
            .toList()
        assertEquals(emptyList(), rawInMarkup)
    }

    private fun resourceText(path: String): String =
        javaClass.getResourceAsStream(path)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Missing resource: $path")
}
