package dev.jakub.sqlmigrationvisualizer.watcher

import dev.jakub.sqlmigrationvisualizer.model.MigrationFile

internal data class SchemaChangeSnapshot(
    val migrations: List<MigrationFile>,
    val baselineStatements: List<String>,
    val currentHash: String,
    val migrationFingerprint: String
)

internal data class SchemaChangeCalculation(
    val nextState: SchemaChangePromptService.State,
    val shouldShowPrompt: Boolean,
    val shouldExpireNotification: Boolean
)

/**
 * Where the timeline's first version comes from when the project already had migrations the first time the
 * plugin saw it. Before that moment nothing recorded what the database looked like, so the schema files alone
 * can't say: they may be the state before the first migration (a baseline dump), or the latest state with every
 * migration already folded in (SQLDelight's `.sq` files), in which case replaying the migrations on top of them
 * repeats every change. The user is asked once and the answer is kept with the project's state.
 */
internal object HistoryBaselineChoice {
    /** No question needed: the plugin saw the project before its first migration, or the state predates the question. */
    const val NONE = ""

    /** Waiting for the user's answer; the timeline starts from an empty database meanwhile. */
    const val ASK = "ask"

    /** The migrations build the schema from an empty database. */
    const val EMPTY = "empty"

    /** The schema files as they were when the plugin first saw the project are the state before the first migration. */
    const val SCHEMA_FILES = "schema-files"
}

internal object SchemaChangePromptStateCalculator {

    /**
     * The statements the timeline starts from. Nothing while the question is open or when the user said the
     * migrations start from an empty database; otherwise the recorded history baseline, then the tracked one.
     */
    /**
     * The state a check stores: [next], computed on a background thread from [before], unless the
     * user answered where the history starts while it ran ([current] holds the answer). The answer
     * is kept; overwritten, the question came back.
     */
    fun keepChoiceMadeMeanwhile(
        before: SchemaChangePromptService.State,
        current: SchemaChangePromptService.State,
        next: SchemaChangePromptService.State
    ): SchemaChangePromptService.State =
        if (current.historyBaselineChoice != before.historyBaselineChoice) {
            next.copy(historyBaselineChoice = current.historyBaselineChoice)
        } else {
            next
        }

    fun timelineBaseline(state: SchemaChangePromptService.State, hasMigrations: Boolean): List<String> {
        if (!hasMigrations) return emptyList()
        if (state.historyBaselineChoice == HistoryBaselineChoice.ASK ||
            state.historyBaselineChoice == HistoryBaselineChoice.EMPTY
        ) {
            return emptyList()
        }
        if (state.historyBaselineStatements.isNotEmpty()) return state.historyBaselineStatements
        return state.trackedBaselineStatements
    }

    fun calculate(
        currentState: SchemaChangePromptService.State,
        snapshot: SchemaChangeSnapshot,
        trigger: SchemaChangePromptService.SuggestionTrigger,
        generatedSql: String?
    ): SchemaChangeCalculation {
        if (snapshot.baselineStatements.isEmpty()) {
            return SchemaChangeCalculation(
                nextState = clearTrackedBaseline(currentState, snapshot.currentHash, snapshot.migrationFingerprint),
                shouldShowPrompt = false,
                shouldExpireNotification = true
            )
        }

        // First sight of a project that already has migrations: the schema files may or may not be the state
        // before the first one, so the user is asked (HistoryBaselineChoice).
        val firstSightWithMigrations = currentState.trackedBaselineHash.isBlank() &&
            snapshot.migrations.isNotEmpty() &&
            currentState.historyBaselineStatements.isEmpty() &&
            currentState.historyBaselineChoice == HistoryBaselineChoice.NONE

        var nextState = currentState

        if (snapshot.migrations.isNotEmpty() && nextState.historyBaselineStatements.isEmpty()) {
            val historyStatements = if (nextState.trackedBaselineStatements.isNotEmpty()) {
                nextState.trackedBaselineStatements
            } else {
                snapshot.baselineStatements
            }
            val historyHash = if (nextState.trackedBaselineHash.isNotBlank()) {
                nextState.trackedBaselineHash
            } else {
                snapshot.currentHash
            }
            nextState = nextState.copy(
                historyBaselineHash = historyHash,
                historyBaselineStatements = historyStatements
            )
        }

        if (nextState.trackedBaselineHash.isBlank()) {
            val initialized = initializeTrackedState(nextState, snapshot)
            return SchemaChangeCalculation(
                nextState = if (firstSightWithMigrations) {
                    initialized.copy(historyBaselineChoice = HistoryBaselineChoice.ASK)
                } else {
                    initialized
                },
                shouldShowPrompt = false,
                shouldExpireNotification = true
            )
        }

        if (snapshot.migrationFingerprint != nextState.lastMigrationFingerprint) {
            if (
                nextState.lastMigrationFingerprint.isBlank() &&
                snapshot.migrations.isNotEmpty() &&
                nextState.historyBaselineStatements.isEmpty()
            ) {
                nextState = nextState.copy(
                    historyBaselineHash = nextState.trackedBaselineHash,
                    historyBaselineStatements = nextState.trackedBaselineStatements
                )
            }

            nextState = acknowledgeSnapshot(nextState, snapshot.baselineStatements, snapshot.currentHash, snapshot.migrationFingerprint)
        } else {
            nextState = nextState.copy(lastMigrationFingerprint = snapshot.migrationFingerprint)
        }

        if (snapshot.currentHash == nextState.trackedBaselineHash) {
            return SchemaChangeCalculation(
                nextState = clearPendingSuggestion(nextState),
                shouldShowPrompt = false,
                shouldExpireNotification = true
            )
        }

        if (generatedSql == null) {
            return SchemaChangeCalculation(
                nextState = clearPendingSuggestion(nextState),
                shouldShowPrompt = false,
                shouldExpireNotification = true
            )
        }

        nextState = nextState.copy(
            pendingBaselineHash = snapshot.currentHash,
            pendingMigrationSql = generatedSql
        )

        val shouldPrompt = shouldPrompt(
            state = nextState,
            trigger = trigger
        )

        if (shouldPrompt) {
            nextState = nextState.copy(lastNotificationHash = nextState.pendingBaselineHash)
        }

        return SchemaChangeCalculation(
            nextState = nextState,
            shouldShowPrompt = shouldPrompt,
            shouldExpireNotification = false
        )
    }

    private fun initializeTrackedState(
        currentState: SchemaChangePromptService.State,
        snapshot: SchemaChangeSnapshot
    ): SchemaChangePromptService.State {
        val historyStatements = if (snapshot.migrations.isNotEmpty()) {
            snapshot.baselineStatements
        } else {
            currentState.historyBaselineStatements
        }
        val historyHash = if (snapshot.migrations.isNotEmpty()) {
            snapshot.currentHash
        } else {
            currentState.historyBaselineHash
        }
        return currentState.copy(
            trackedBaselineHash = snapshot.currentHash,
            trackedBaselineStatements = snapshot.baselineStatements,
            historyBaselineHash = historyHash,
            historyBaselineStatements = historyStatements,
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = "",
            lastMigrationFingerprint = snapshot.migrationFingerprint
        )
    }

    private fun acknowledgeSnapshot(
        currentState: SchemaChangePromptService.State,
        baselineStatements: List<String>,
        currentHash: String,
        migrationFingerprint: String
    ): SchemaChangePromptService.State =
        currentState.copy(
            trackedBaselineHash = currentHash,
            trackedBaselineStatements = baselineStatements,
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = "",
            lastMigrationFingerprint = migrationFingerprint
        )

    private fun clearPendingSuggestion(
        currentState: SchemaChangePromptService.State
    ): SchemaChangePromptService.State =
        currentState.copy(
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = ""
        )

    private fun clearTrackedBaseline(
        currentState: SchemaChangePromptService.State,
        currentHash: String,
        migrationFingerprint: String
    ): SchemaChangePromptService.State =
        currentState.copy(
            trackedBaselineHash = currentHash,
            trackedBaselineStatements = emptyList(),
            historyBaselineHash = currentHash,
            historyBaselineStatements = emptyList(),
            pendingBaselineHash = "",
            pendingMigrationSql = "",
            lastNotificationHash = "",
            lastMigrationFingerprint = migrationFingerprint
        )

    private fun shouldPrompt(
        state: SchemaChangePromptService.State,
        trigger: SchemaChangePromptService.SuggestionTrigger
    ): Boolean {
        if (trigger != SchemaChangePromptService.SuggestionTrigger.SAVE) return false
        if (state.pendingBaselineHash.isBlank()) return false
        return state.pendingBaselineHash != state.lastNotificationHash
    }
}
