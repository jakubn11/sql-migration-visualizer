# SQL Migration Visualizer — Manual Testing

[AGENTS.md](../AGENTS.md) (**Manual Testing**) keeps a short index of these steps. Background for each area is in [implementation-notes.md](implementation-notes.md).

`./gradlew runIde`, then in the sandbox IDE open a project with a SQLDelight or Flyway migrations folder:

## Panel and timeline

1. Open **View → Tool Windows → SQL Migrations**. The panel scans the project and the stats bar shows the number of versions, tables and migrations. In a project with no migrations, the timeline shows **No migrations found yet** with a **Scan Project** button, and the toolbar's **Refresh** rescans. Rename the folder that holds the migrations in the Project view, then move it, then delete it: the timeline follows each time without a restart (it keeps its versions after a rename or a move, and loses them after the delete). **Refresh** always reads the files again, whatever the panel showed before.
2. Click a version on the timeline. The schema detail shows the migration's file name as the title (**Baseline schema** for v0) and a card for each table, with **PK**, **FK** and **NOT NULL** marked as in the legend. Added, modified and removed tables and columns use the green, amber and red marks. Switch the **All tables / Changed only** control: **Changed only** leaves only the tables this version touched. Hover a timeline node: a preview of its changes appears.
3. With a migration selected, click the pencil (**Edit migration file**): the Create Migration dialog opens in edit mode with its SQL and **no Name field**. Click the bin (**Delete migration file**): a confirmation asks first (switch off **Confirm before deleting migration files** in Settings and it deletes straight away). After deleting, a toast names the file and the timeline drops the version. Click **Open SQL** on a table card: the schema file that defines the table opens in the editor.
4. Collapse the pending-migration banner and the timeline strip with their collapse buttons, then close and reopen the panel: they stay collapsed.

## Search

5. Press ⌘F (Ctrl+F) in the panel: focus moves to **Search tables, columns…**. Type part of a column name. The results list the matching tables and columns; ↑/↓ move through them, Enter opens the selected one and Escape closes the list. A timeline result selects that version and highlights the table (and column, as a **Column:** chip in the table history). A diff result opens **Schema Diff** on that version against the previous one.

## Schema Diff

6. Open **Schema Diff** and pick two versions in the from and to dropdowns. Open each dropdown with the keyboard too (Enter, Space or ↓; Home, End and Escape inside the list). The summary and the side-by-side tables show what changed between them. Restart the IDE: with **Remember selected versions in Schema Diff** on, the same pair comes back. Switch off **Show unchanged columns in diff view**: only changed columns remain.
7. Pick two versions that differ and click **Generate migration**. The **Generated Migration** dialog shows the SQL in the dialect chosen in Settings (**Preferred generator dialect**): for SQLite a column change becomes the rebuild wrapped in `PRAGMA foreign_keys` guards, for PostgreSQL an `ALTER COLUMN`. If the changed table has a `UNIQUE` or `CHECK` constraint, an `AUTOINCREMENT` column or an `ON DELETE` action, a `-- WARNING:` comment above the `CREATE TABLE` (or `ADD COLUMN`) lists each of them, and the rebuild warns that indexes and triggers go with the dropped table. A table or column named with a reserved word (`order`, `group`) is quoted. **Copy** copies it with a toast, **Save As…** opens a native save dialog, and **Edit as Draft** moves it into the migration editor.

## ER Diagram

8. Open **ER Diagram**. Tables and their relations are drawn on the canvas, with grid dots unless **Show grid dots on canvas background** is off. Zoom with **+** and **−**: the zoom level changes by steps of ×1.2 and stops at 30% and 300%. Click-drag the canvas to pan; the mouse wheel does not zoom and tables can't be dragged. **Reset view** fits the diagram. The panel never shows scrollbars. Change the version in its dropdown: the diagram redraws for that version.
9. Click **Export PNG**: a native **Save As** dialog offers `er-diagram.png`, and the saved image matches the canvas. From the toolbar's **Export**, save **Schema as JSON** (`schema-versions.json`) and **Schema as SQL** (`schema-v<version>.sql`) and check both files.

## Create Migration

10. Click **Create Migration**. The version is the next free one; **+** and **−** step it, and the field accepts only digits and dots. Click **Directory**: the IDE's own folder chooser opens at the current directory and only lets you pick a folder (check this on Windows or Linux too, where the old dialog picked a file); the chosen folder appears in the field, and cancelling leaves it as it was. Type SQL: it is highlighted as you type, and the editor grows with the text. Autocomplete suggests keywords, tables and columns: ↑/↓ move, Tab or Enter accepts, Escape closes the suggestions without closing the dialog.
11. Press ⌘Enter (Ctrl+Enter): the file is created, a toast names it, and it opens in the editor (unless **Open newly created migration files in the editor** is off). Open the dialog again, type a statement and press Escape: a confirmation asks before throwing the SQL away. With an empty editor, Escape closes it at once.
12. Edit a migration (step 3), change its SQL and save with ⌘Enter: a toast says it was saved and the timeline updates. Press ⌘Z in the editor area (**Edit → Undo Save Migration …**): the file's old SQL is back. Delete a migration from the panel, then **Edit → Undo Delete Migration …**: the file comes back and rejoins the timeline after a refresh. Renumber a duplicate (step 15), then undo: it gets its old name back.

## Pending migrations

13. Change a `CREATE TABLE` in a baseline schema file (e.g. add a column to a SQLDelight `.sq` file) and save it with ⌘S. The **Pending Migration** banner appears with a risk badge. Adding a `NOT NULL` column without a default shows high risk; a nullable column shows low risk. **Review Draft** loads the SQL into the editor, **Create Suggested Migration** writes it to the preferred migration directory (if no directory has been chosen yet, it asks you to choose one first), and **Cancel Pending** dismisses it. Switch off **Suggest pending migration after explicit save**: saving no longer raises the banner.

13a. Open a project that already has migrations and that the plugin has not seen (or click **Reset Cached Baseline** in the settings), e.g. a SQLDelight project whose `.sq` file holds the latest schema and a `1.sqm` that adds a column to it. A notification asks **Where does your migration history start?**, and meanwhile the timeline starts from an empty database. **From an empty database** keeps it that way; **From the current schema files** starts the timeline from the `.sq` file as it was, so the `.sqm` column then appears twice. Reopen the project: the answer is kept and nothing is asked. A project with no migrations when first opened is never asked.

## Validation

14. Open **Validation**. Its tab badge shows the number of issues, and the summary shows only non-zero counts (and disappears when everything is zero). Create a version gap (`1.sql`, `3.sql`), an empty migration, a `BEGIN TRANSACTION`, a `DROP TABLE`, and an `ALTER TABLE` on a table that doesn't exist. Each one is reported. `ALTER TABLE IF EXISTS` is not reported, and neither are dotted (`V1.1__…`) or timestamp versions.
15. Give two migrations the same version. A **Duplicate migration version** issue offers **Renumber … to v&lt;N&gt;** on each file. Click it on one: a toast says it was renumbered to the next free version and the issue clears. Switch off **Run validation automatically on refresh**: **Refresh** no longer updates the issues.

## Settings, theme and layout

16. Open **Settings → Tools → SQL Migration Visualizer**. Set **Default tab on open** to **ER Diagram** and reopen the panel: it opens there. Switch off **Show baseline version (v0) in timeline**: v0 leaves the timeline. Add a folder the project scan skips under **Additional migration directories** (e.g. `.db/migrations` or one under `build/`): its migrations join the timeline as soon as you apply, and a migration added there later shows up without **Refresh**. Lower **Maximum search results**: the search list is capped.
17. Switch the IDE between a light and a dark theme with the panel open: the panel follows straight away. So does it when only the editor colour scheme changes between a light and a dark one (**Settings → Editor → Color Scheme**). With a light theme set, restart the IDE and open the panel: it opens light, not dark. Check that status pills (green added, red removed, amber modified, blue baseline) stay readable in both themes, and that text on coloured badges isn't white in dark theme.
18. Close and reopen the project a few times with the panel open, and hide and show the tool window: the IDE log (**Help → Show Log**) reports no leaked or undisposed JCEF browser, and no exception from the plugin. To see the fallback, start the sandbox IDE with JCEF switched off (registry key `ide.browser.jcef.enabled` off, then restart): the tool window shows a message that names JCEF and how to switch runtime, and the IDE stays usable.
19. Resize the tool window narrower than 860 px, 620 px and 460 px, and lower it below 780 px and 620 px. The layout steps down each time (`compact-width`, `very-compact`, `ultra-compact`, `short-height`, `very-short`): nothing overlaps or is clipped, and the dialogs stay usable. A short dialog (e.g. **Generated Migration** with a one-line statement) fits its content, without empty space below.
