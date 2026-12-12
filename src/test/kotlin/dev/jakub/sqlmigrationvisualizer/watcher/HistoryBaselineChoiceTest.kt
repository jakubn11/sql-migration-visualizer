package dev.jakub.sqlmigrationvisualizer.watcher

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile
import dev.jakub.sqlmigrationvisualizer.model.MigrationVersion
import dev.jakub.sqlmigrationvisualizer.parser.SqlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A project that already has migrations the first time the plugin sees it: the schema files can't say what the
 * database looked like before the first migration, so the user is asked where the history starts.
 */
class HistoryBaselineChoiceTest {

    // SQLDelight style: the .sq file is the latest schema, with migration 1's column already in it.
    private val latestSchema = listOf("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT, email TEXT)")
    private val addEmail = MigrationFile(
        version = MigrationVersion.of(1),
        filePath = "/tmp/1.sqm",
        fileName = "1.sqm",
        statements = listOf("ALTER TABLE users ADD COLUMN email TEXT"),
        rawContent = "ALTER TABLE users ADD COLUMN email TEXT;"
    )

    @Test
    fun `first sight of a project with migrations asks where the history starts`() {
        val calculation = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail))

        assertEquals(HistoryBaselineChoice.ASK, calculation.nextState.historyBaselineChoice)
        // The schema files are kept, for the answer "from the current schema files".
        assertEquals(latestSchema, calculation.nextState.historyBaselineStatements)
        // Until the answer, the timeline starts empty rather than replaying the migration onto the latest schema.
        assertEquals(emptyList(), SchemaChangePromptStateCalculator.timelineBaseline(calculation.nextState, true))
    }

    @Test
    fun `the question no longer produces a duplicate column from the latest schema`() {
        val asked = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail)).nextState
        val schemaFilesAnswer = asked.copy(historyBaselineChoice = HistoryBaselineChoice.SCHEMA_FILES)
        val parser = SqlParser()

        // The old behaviour, still what "from the current schema files" means: email twice.
        val replayed = parser.buildSchemaTimeline(
            SchemaChangePromptStateCalculator.timelineBaseline(schemaFilesAnswer, true),
            listOf(addEmail)
        ).last()
        assertEquals(2, replayed.tables.getValue("users").columns.count { it.name == "email" })

        // While asking (and after "from an empty database") the migration is not replayed onto the latest schema.
        val pending = parser.buildSchemaTimeline(
            SchemaChangePromptStateCalculator.timelineBaseline(asked, true),
            listOf(addEmail)
        ).last()
        assertTrue(pending.tables["users"]?.columns.orEmpty().count { it.name == "email" } <= 1)
    }

    @Test
    fun `an answer is kept through later checks`() {
        val asked = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail)).nextState

        for (choice in listOf(HistoryBaselineChoice.EMPTY, HistoryBaselineChoice.SCHEMA_FILES)) {
            val answered = asked.copy(historyBaselineChoice = choice)
            val later = calculate(answered, migrations = listOf(addEmail), migrationFingerprint = "mig-2").nextState
            assertEquals(choice, later.historyBaselineChoice)
        }
    }

    @Test
    fun `the timeline start follows the answer`() {
        val asked = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail)).nextState

        assertEquals(
            emptyList(),
            SchemaChangePromptStateCalculator.timelineBaseline(
                asked.copy(historyBaselineChoice = HistoryBaselineChoice.EMPTY), true
            )
        )
        assertEquals(
            latestSchema,
            SchemaChangePromptStateCalculator.timelineBaseline(
                asked.copy(historyBaselineChoice = HistoryBaselineChoice.SCHEMA_FILES), true
            )
        )
        // Without migrations the timeline never uses a recorded start.
        assertEquals(emptyList(), SchemaChangePromptStateCalculator.timelineBaseline(asked, false))
    }

    @Test
    fun `a project first seen without migrations is not asked`() {
        val preMigrationSchema = listOf("CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT)")
        val first = calculate(SchemaChangePromptService.State(), migrations = emptyList(), statements = preMigrationSchema)
        assertEquals(HistoryBaselineChoice.NONE, first.nextState.historyBaselineChoice)

        // The first migration arrives later: the schema seen before it is the true start, no question needed.
        val later = calculate(first.nextState, migrations = listOf(addEmail), migrationFingerprint = "mig-1")
        assertEquals(HistoryBaselineChoice.NONE, later.nextState.historyBaselineChoice)
        assertEquals(
            preMigrationSchema,
            SchemaChangePromptStateCalculator.timelineBaseline(later.nextState, true)
        )
    }

    @Test
    fun `state saved before the question keeps its recorded start`() {
        val saved = SchemaChangePromptService.State(
            trackedBaselineHash = "baseline-1",
            trackedBaselineStatements = latestSchema,
            historyBaselineHash = "baseline-1",
            historyBaselineStatements = latestSchema,
            lastMigrationFingerprint = "mig-0"
        )
        val calculation = calculate(saved, migrations = listOf(addEmail))

        assertEquals(HistoryBaselineChoice.NONE, calculation.nextState.historyBaselineChoice)
        assertEquals(latestSchema, SchemaChangePromptStateCalculator.timelineBaseline(calculation.nextState, true))
    }

    @Test
    fun `a reset state asks again`() {
        val answered = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail)).nextState
            .copy(historyBaselineChoice = HistoryBaselineChoice.EMPTY)
        assertEquals(HistoryBaselineChoice.EMPTY, answered.historyBaselineChoice)

        // Reset Cached Baseline replaces the state with a fresh one.
        val afterReset = calculate(SchemaChangePromptService.State(), migrations = listOf(addEmail))
        assertEquals(HistoryBaselineChoice.ASK, afterReset.nextState.historyBaselineChoice)
    }

    private fun calculate(
        state: SchemaChangePromptService.State,
        migrations: List<MigrationFile>,
        statements: List<String> = latestSchema,
        migrationFingerprint: String = "mig-0"
    ) = SchemaChangePromptStateCalculator.calculate(
        currentState = state,
        snapshot = SchemaChangeSnapshot(
            migrations = migrations,
            baselineStatements = statements,
            currentHash = "baseline-1",
            migrationFingerprint = migrationFingerprint
        ),
        trigger = SchemaChangePromptService.SuggestionTrigger.INITIALIZE,
        generatedSql = null
    )

    @Test
    fun `an answer given while a check runs is not overwritten by it`() {
        val before = SchemaChangePromptService.State()
        val asked = calculate(before, migrations = listOf(addEmail)).nextState
        val answered = asked.copy(historyBaselineChoice = HistoryBaselineChoice.EMPTY)
        // The next check started before the answer and finished after it.
        val next = calculate(asked, migrations = listOf(addEmail)).nextState

        val stored = SchemaChangePromptStateCalculator.keepChoiceMadeMeanwhile(asked, answered, next)

        assertEquals(HistoryBaselineChoice.EMPTY, stored.historyBaselineChoice)
        assertEquals(next, SchemaChangePromptStateCalculator.keepChoiceMadeMeanwhile(asked, asked, next))
    }
}
