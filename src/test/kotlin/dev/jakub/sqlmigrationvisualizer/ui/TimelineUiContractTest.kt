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
        assertContains(timelineJs, "table-history-close")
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
    fun `delete confirmation names the down script deleted with an up script`() {
        val timelineJs = resourceText("/web/timeline.js")

        assertContains(timelineJs, "' Also deletes ' + version.migrationFile.downTwinFileName + '.'")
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

    @Test
    fun `inline click handlers pass every value as a quoted, escaped string`() {
        // A version written bare into a handler is read as a JavaScript number: 1.10 becomes 1.1, 010 becomes 8,
        // and 1.2.3 is a syntax error that leaves the button dead.
        val handler = Regex("""\bon[a-z]+="([^"]*)"""")
        val interpolation = Regex("""\$\{[^}]*}""")
        val bare = listOf("/web/timeline.js", "/web/schema-diff.js", "/web/app.js").flatMap { path ->
            val source = resourceText(path)
            handler.findAll(source).flatMap { attribute ->
                val code = attribute.groupValues[1]
                interpolation.findAll(code)
                    .filterNot { match ->
                        match.value.startsWith("\${escapeJs(") &&
                            code.getOrNull(match.range.first - 1) == '\'' &&
                            code.getOrNull(match.range.last + 1) == '\''
                    }
                    .map { "$path: ${it.value}" }
            }.toList()
        }
        assertEquals(emptyList(), bare)
    }

    @Test
    fun `the diagram is one stage that the dock's panels open over and close from`() {
        val html = resourceText("/web/index.html")
        val appJs = resourceText("/web/app.js")

        assertFalse(html.contains("data-tab=\"er-diagram\""))
        assertEquals(3, Regex("data-close-panel").findAll(html).count())
        assertEquals(3, Regex("aria-pressed=").findAll(html.substringAfter("id=\"tab-bar\"").substringBefore("</div>")).count())
        assertContains(appJs, "tabId === state.activeTab ? NO_PANEL : tabId")
    }

    @Test
    fun `every dialog has a role and a title and opens through the shared focus handling`() {
        val html = resourceText("/web/index.html")

        val dialogs = Regex("<div class=\"modal-content[^>]*>").findAll(html).map { it.value }.toList()
        assertEquals(3, dialogs.size)
        dialogs.forEach { dialog ->
            assertContains(dialog, Regex("role=\"(?:alert)?dialog\" aria-modal=\"true\""))
            val title = Regex("aria-labelledby=\"([^\"]+)\"").find(dialog)?.groupValues?.get(1)
            assertContains(html, "<h3 id=\"$title\"")
        }
        listOf("/web/app.js", "/web/create-migration.js", "/web/schema-diff.js").forEach { path ->
            assertFalse(resourceText(path).contains("modal.style.display = "), path)
        }
    }

    @Test
    fun `a new migration always goes through the dialog`() {
        val sources = listOf("/web/app.js", "/web/timeline.js", "/web/index.html").map(::resourceText)

        assertFalse(sources.any { it.contains("__bridge.createMigration(") })
    }

    @Test
    fun `the diagram and the SQL export get a schema, not a version two files can share`() {
        val appJs = resourceText("/web/app.js")

        assertContains(appJs, "ERDiagramModule.render(state, schema)")
        assertContains(appJs, "exportSchemaAsSql(stageSchema())")
    }

    private fun resourceText(path: String): String =
        javaClass.getResourceAsStream(path)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Missing resource: $path")
}
