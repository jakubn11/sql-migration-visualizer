# SQL Migration Visualizer — Implementation Notes

The long form of [AGENTS.md](../AGENTS.md): the full maps, reference tables and explanations behind its rules. AGENTS.md keeps the short rules and points here. Read the section for the code you are changing before changing it. Section names in bold, like **Commands**, refer to AGENTS.md.

## Package Map

Moved here word for word from AGENTS.md (2026-11-28).

```
dev.jakub.sqlmigrationvisualizer/
├── MigrationVisualizerToolWindowFactory  # entry point, creates tool window
├── actions/          RefreshMigrationsAction, ValidateMigrationsAction
├── analyzer/         SchemaChangeRiskAnalyzer   — scores HIGH/MEDIUM/LOW risk
├── generator/        MigrationGenerator, SqlDialect (GENERIC/POSTGRESQL/MYSQL/SQLITE)
├── model/            all @Serializable data classes (JSON bridge)
├── parser/           SqlParser (DDL → SchemaVersion list), MigrationScanner
├── services/         ProjectSchemaSnapshotService, VisualizerPanelManager
├── settings/         VisualizerSettings, VisualizerConfigurable
├── startup/          SchemaChangePromptStartupActivity
├── ui/               VisualizerPanel (JCEF host), JcefBridge (JS↔Kotlin), MigrationFileActions (delete, renumber)
├── util/             MigrationDirectoryDetector, MigrationFileNaming
├── validator/        MigrationValidator
└── watcher/          SchemaChangePromptService, SchemaChangePromptStateCalculator
```

**Additional migration directories outside the project** (`ProjectSchemaSnapshotService`). The IDE's file watcher covers only the project, so the service adds watch roots for these folders (`MigrationScanner.extraRootsOutsideProject`: outside the project, canonicalised to drop duplicates, kept as the path the scan reads so the watcher's events match `scanImpactOf`) and swaps them when the setting is applied; they're removed on dispose. Refresh (toolbar, action, settings apply) goes through `refreshExtraRootsFromDisk`: on a pooled thread, never in a read action, it finds the folders with `refreshAndFindFileByPath`, marks them dirty (a refresh only re-reads dirty files, and nothing marks an unwatched one) and refreshes them with an async `RefreshQueue`, whose finish invalidates the cache and refreshes the panel on the EDT. With no such folder it invalidates at once, as before. The project itself is left to the IDE.

**Where the timeline starts** (`HistoryBaselineChoice`, in `watcher/SchemaChangePromptStateCalculator.kt`). The timeline's v0 is the history baseline: the schema files as they were when the plugin first saw the project. That is right when the project had no migrations then — every migration since was written against it. When migrations already existed, the schema files can be either the state before the first one (a baseline dump) or the latest state with every migration folded in (SQLDelight's `.sq`), and replaying the migrations onto the latter repeats each change. The true start can't be recovered in general, so the user is asked once (`historyBaselineChoice`: `ask` → `empty` or `schema-files`), and v0 is empty while the question is open. State saved before 1.5.12 has the choice `""` and keeps its recorded start. **Reset Cached Baseline** clears the state, which asks again.

## Migration File Patterns Recognised

Moved here word for word from AGENTS.md (2026-11-28).

- `1.sql`, `2.sqm`
- `12_add_users.sql`, `20240115103045_create_users.sql`
- `V3__create_orders.sql`, `V1.1__x.sql`, `V1_1__x.sql`, `V202401151030__x.sql` (Flyway)
- `000002_x.up.sql` (golang-migrate), and goose / dbmate files under the `{version}_{name}` pattern

Flyway's `R__`, `U<v>__` and `B<v>__` files are neither migrations nor schema files (`MigrationScanner.otherFlywayFilePattern`); without that exclusion `isSchemaFileName` would fold them into version 0. golang-migrate's `*.down.sql` / `*.down.sqm` are skipped the same way (`downMigrationFilePattern`, both behind `isNonTimelineFileName`); the `.up.sql` twin is an ordinary `{version}_{name}` migration. The panel's renumber and delete (`ui/MigrationFileActions`, which `JcefBridge` calls inside its undoable command) take the down twin with the up script, in the same command, so one undo restores both. Renumber finds the twin by `MigrationFileNaming.downTwinName` ignoring case, and refuses, renaming nothing, if either new name is taken. `MigrationFileNaming.renumberFileName` keeps a zero-padded version's width (`000002` → `000003`, `V0099__` → `V0100__`; a wider number just takes more digits). Padding counts only when the old version is a single number with a leading zero and more than one digit, and the new version is whole: an unpadded `2_` stays unpadded, and a multi-part Flyway version (`V01.1__`, `V1_1__`) is replaced unpadded, since there is no single width to keep. Create Migration writes `{version}` unpadded. Its pattern is the setting's, except at the default `{version}`, where `MigrationFileNaming.effectivePattern` follows the latest migration: `V{version}__{name}` (or `v…`) after a Flyway file, `{version}_{name}` / `{version}-{name}` after a versioned one, and the default after a bare version or a golang-migrate `.up.sql` (whose padding a pattern can't express). `JcefBridge.pushSettings` sends the web UI that effective pattern, so its file name preview matches. Delete is stricter: only `MigrationScanner.downTwinOf`, the file in the same folder with exactly that name, is deleted. The scan puts its name in `MigrationFile.downTwinFileName`, which the delete confirmation shows. `MigrationFileActionsTest` runs both on real files under a `BasePlatformTestCase`, undo included.

goose and dbmate keep the down migration in the same file. `MigrationScanner.upSection` cuts it before `parseStatements` (which drops comments, markers included): after the first up marker (`-- +goose Up`, `-- migrate:up`) if there is one, up to the next down marker (`-- +goose Down`, `-- migrate:down`). A marker counts only as a whole comment line, any letter case, trailing options allowed (`-- migrate:up transaction:false`). `statements` is the cut; `rawContent` stays the whole file, since the panel shows and edits the file.

`scanMigrations` returns `MigrationScanner.timelineOrder`: version, then file name, then path, so equal versions never come out in folder-walk order.

Versions are `MigrationVersion`, never `Int`: BigInteger parts, canonical with trailing zero parts dropped (`1.0` == `1`, as Flyway treats them), compared part by part. It serialises as a JSON **string** so a 14-digit timestamp isn't rounded by JavaScript; the web UI compares versions with `window.MigrationVersions` (top of `app.js`), which mirrors the Kotlin rules with `BigInt`. The next free version is always whole (first part + 1) so it fits every file name pattern; a dotted version only survives `V{version}__{name}`, which both `create-migration.js` validation and `JcefBridge.createMigration` enforce.

Auto-detected directories: `db/migrations`, `migrations`, `src/main/sqldelight/**`, `src/main/resources/db/migrations`, etc.

## Model Highlights

Moved here word for word from AGENTS.md (2026-11-28).

All models are `@Serializable` (kotlinx-serialization-json 1.7.3):

- `SchemaVersion` — full DB state at one version; has `tables`, `migrationFile`, `changesSummary`, `risk`
- `TableSchema` — `name`, `columns: List<ColumnDef>`, `primaryKey`, `foreignKeys`, `unmodeledConstraints`
- `SchemaRenames` (in `ChangesSummary.renames`) — `tables`: old name → new name; `columns`: the table's new name → (old column → new column). Chains inside one migration are collapsed (`a → b → c` is `a → c`); a table the migration creates or drops is never a rename source, so a SQLite rebuild (`CREATE t__new` … `DROP t` … `RENAME t__new TO t`) records nothing. `tablesAdded` / `tablesRemoved` / `columnsRemoved` still list both sides of a rename, which is what the timeline draws
- `ChangesSummary.unmodeledStatements` — the migration's `CREATE` / `ALTER` / `DROP` / `RENAME` statements that aren't `CREATE TABLE`, `ALTER TABLE` or `DROP TABLE` (indexes, views, types, triggers, MySQL's `RENAME TABLE`), each on one line and cut to 80 characters (`SqlParser.unmodeledStatementSummary`). The timeline shows them above a version's tables. It goes by the statement's kind, not by whether a pattern matched, so a table statement the parser can't read (`CREATE TABLE … AS SELECT`) isn't listed
- `ChangesSummary.dataStatements` — the rest that isn't transaction control, a session setting or maintenance (`INSERT`, `UPDATE`, `SELECT setval(…)`, `CALL`, …), in the same short form. Diff lists both under the tables as statements it doesn't compare
- `ColumnDef` — `name`, `type`, `nullable`, `defaultValue`, `isPrimaryKey`, `unmodeledConstraints`
- `unmodeledConstraints` is the part of a definition the other fields don't hold, as written and on one line: on a column what is left of its constraints once `NOT NULL`, `DEFAULT …`, `PRIMARY KEY` and `REFERENCES t(c)` are taken out (`UNIQUE`, `CHECK (…)`, `COLLATE …`, `AUTOINCREMENT`, `ON DELETE …`), on a table its `UNIQUE` / `CHECK` / index lines and any key with a trailing clause. Nothing interprets it. `MigrationGenerator` prints it in a `-- WARNING:` above every statement that defines the column or table anew, because it cannot write it back; a change to it alone is not a schema change as far as the diff, the risk analyser and the generator are concerned
- `ValidationIssue` — codes: `NO_MIGRATIONS`, `VERSION_GAP`, `DUPLICATE_VERSION`, `EMPTY_MIGRATION`, `ALTER_TABLE_TARGET_MISSING`, `TRANSACTION_STATEMENT`, `DROP_TABLE_STATEMENT`, `FOREIGN_KEY_TARGET_MISSING`
- `MigrationRisk` — `level` (LOW/MEDIUM/HIGH), `score`, `headline`, `items`
- `PendingMigrationSuggestion` — `hasPendingChanges`, `generatedSql`, `suggestedVersion`, `suggestedName`
- `MigrationVersion` — `parts: List<BigInteger>`, `isSinglePart`, `isTimestampLike` (one part ≥ 10,000,000), `nextWhole()`; `parse()` returns null for anything that isn't digits separated by `.` or `_`

## Validator Issue Codes

Moved here word for word from AGENTS.md (2026-11-28).

`NO_MIGRATIONS`, `VERSION_GAP`, `DUPLICATE_VERSION`, `EMPTY_MIGRATION`, `ALTER_TABLE_TARGET_MISSING`, `TRANSACTION_STATEMENT`, `DROP_TABLE_STATEMENT`, `FOREIGN_KEY_TARGET_MISSING`

`VERSION_GAP` is a warning (Flyway and most tools run migrations with skipped numbers); it only compares neighbouring single-part versions and skips a pair of timestamp-like ones, so Flyway's dotted and timestamp schemes aren't flagged; a small version followed by a timestamp still is (as "Large version gap", enumerating at most `MAX_GAP_ENUMERATION` missing versions).

`ALTER_TABLE_TARGET_MISSING` checks against the previous version's tables plus any the same migration created (or renamed to) in an earlier statement, and skips `ALTER TABLE IF EXISTS`. `ALTER_TABLE_TARGET_MISSING` and `DROP_TABLE_STATEMENT` resolve their target using the same qualified-identifier pattern as `SqlParser`, matched case-insensitively — a bare `(\w+)` stops at the dot and reports the schema of `public.users` as a missing table. `TRANSACTION_STATEMENT` fires at most once per file, and is suppressed entirely when the migration contains a `PRAGMA foreign_keys` guard, since that is the SQLite rebuild `MigrationGenerator` emits itself.

## VisualizerSettings Fields

Moved here word for word from AGENTS.md (2026-11-28).

`VisualizerSettings.State` (stored in `SqlMigrationVisualizer.xml`); access via `VisualizerSettings.getInstance(project)`. Three fields are per person and live in `VisualizerWorkspaceState` (the workspace file) instead: `erTablePositions`, `lastDiffFromVersion` and `lastDiffToVersion` are kotlinx-`@Transient` here, and `VisualizerSettings` reads and writes them through the workspace component while still handing them out in `state`. The IDE stores a kotlinx-`@Serializable` state as JSON through its generated serializer, so only kotlinx annotations count; xmlb ones such as `@get:Transient` or `@OptionTag` are ignored (1.6.0 relied on them). `VisualizerSettings.webUiJson` puts the three fields back into what the bridge sends the web UI. The `legacy…` fields (`@SerialName`d to the old keys) read the values 1.6.0 and earlier wrote to the shared file, once; `loadState` moves them to the workspace and empties them, and the IDE leaves default values out, so the next save doesn't write them. `VisualizerWorkspaceState` is a `PersistentStateComponent<Element>` writing plain XML (`<diff from to/>`, `<layout version><table name x y/></layout>`): as a bean, a kotlinx-`@Serializable` value nested in it (`ErTablePosition`) is written as JSON and read back as null. It also reads the bean form 1.6.0 wrote. Test persistence through the IDE's own `serializeState` / `deserializeStateWithController` (see `VisualizerSettingsTest`), not `XmlSerializer`, which binds these classes differently. `SchemaChangePromptService`'s state is in the workspace file too, with `SqlDelightSchemaChangePrompt.xml` kept as a deprecated storage so old state is read once:

| Field | Type | Default |
|-------|------|---------|
| `showBaselineInTimeline` | Boolean | true |
| `defaultTab` | String | `"timeline"` |
| `preferredSqlDialect` | String | `"generic"` |
| `erShowGrid` | Boolean | true |
| `erLayoutColumns` | Int | 0 |
| `erTablePositions` | Map | empty |
| `diffShowUnchangedColumns` | Boolean | true |
| `rememberDiffSelections` | Boolean | true |
| `lastDiffFromVersion` | String | `""` (canonical version text) |
| `lastDiffToVersion` | String | `""` (canonical version text) |
| `searchResultLimit` | Int | 20 |
| `validateOnRefresh` | Boolean | true |
| `suggestPendingMigrationOnSave` | Boolean | true |
| `confirmBeforeDeleteMigration` | Boolean | true |
| `autoOpenCreatedMigration` | Boolean | true |
| `defaultMigrationDirectory` | String | `""` |
| `additionalMigrationDirectories` | String | `""` |
| `migrationFileNamePattern` | String | `"{version}"` (at the default, new files follow the latest migration's style) |

## CSS Variables (key tokens)

Moved here word for word from AGENTS.md (2026-11-28).

| Variable | Usage |
|----------|-------|
| `--accent-primary` | Indigo accent (`#7c95ff` dark, `#3b5bdb` light) — borders, focus rings, active states |
| `--bg-primary` / `--bg-secondary` / `--bg-tertiary` | Surface hierarchy |
| `--text-primary` / `--text-secondary` / `--text-muted` | Text hierarchy |
| `--border-default` | Neutral borders |
| `--radius-sm` / `--radius-md` / `--radius-lg` | Border radii |
| `--space-sm` / `--space-md` / `--space-lg` | Spacing scale |
| `--font-mono` | Monospace stack for SQL and code |
| `--transition-fast` | `0.15s ease` — use on hover/focus transitions |

## Checks — run mentally before every commit

Moved here word for word from AGENTS.md (2026-11-28).

- Does any new code inject a string into `innerHTML` without `escapeHtml`? → Fix it.
- Does any new bridge handler use a received file path without validating it's within the project? → Add a check. (`openFile` alone may also open a file in a configured Additional migration directory, via `MigrationScanner.isOpenable`; never a write.)
- Does any new code add a `console.log` that could leak file paths or schema content? → Remove it.
- Does any new Kotlin code touch the file system from a JCEF callback without a `WriteCommandAction`? → Fix the threading.
