# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Fixed
- **The diagram shows the migration you picked when two files share a version.** It always showed the first of them. **Schema as SQL** now exports the picked one too.
- **Hovering a table highlights only what it is related to.** Every table with a relationship lit up, and stayed lit after the pointer left.
- **Relationship lines go around tables** instead of passing behind ones they don't belong to.
- **Zoom and Fit work in narrow windows.** Under 860 px wide they were missing; they now sit just above the dock.
- **Diff's header stays on one row at every width.** In a narrow window × and **Generate migration** took rows of their own and pushed the changes out of view. The version lists now scroll, so a long history no longer runs off the panel.
- **Search lists each table and column once**, with the first version that has it. It repeated them for every version. A click or Enter opens the result in Timeline, so its three buttons are gone.
- **Messages no longer cover the dock**, and an error stays until you close it.
- **Light theme text is easier to read.** Column types, SQL strings, functions and comments, and the green, amber and blue status colours are darker, all at least 4.5:1. SQL comments are lighter in the dark theme. With these colours the panel also takes on the classic Light theme's grey background, as it already did in the New UI's.
- **SQL wraps between words**, not in the middle of them.

### Changed
- **Shorter Problems cards.** Each shows the problem and its buttons, with the explanation folded under **Why and how to fix**. For a duplicate version, each file has its own row.
- **A missing version number is a warning**, not an error: migrations still run with one skipped.
- **Diff folds unchanged columns** and says what changed in words ("1 column removed"). **Show unchanged columns in diff view** still hides them entirely.

### Removed
- The **Auto-expand table cards when selecting a version** setting, which did nothing.

## [2.0.1] - 2026-12-22

### Fixed
- **+ always opens the dialog.** With schema changes pending, **+** (and **New Migration** in the title bar) wrote the suggested file straight away. It now opens with the draft filled in, so you can check it first.
- **Success shows only once the file is written.** Creating, saving, deleting and renumbering a migration reported success before the write had run, so a failed write still looked fine. The message now follows the write. If creating or saving fails, the dialog stays open with your SQL and the reason; a failed delete, renumber or export says why.
- **Fit shows every table.** In a large schema it stopped at 30% zoom and left tables off screen. It also fits again when the window changes size, until you zoom or pan.
- **Diagram as image exports the whole diagram**, not only the part on screen.
- **Diff names what it does not compare.** Versions that differ only in a view, an index or data read as "No differences". The view, index and data statements in the range are now listed under the table changes.
- **Dialogs keep keyboard focus.** Tab stays inside the open dialog, Escape closes the Generated Migration dialog too, and closing a dialog returns focus to where you were. A dialog that deletes or discards opens on **Cancel**. Screen readers now announce dialogs as such.
- **Generated PostgreSQL scripts can rebuild a table that other tables point at.** `DROP TABLE` failed because of their foreign keys, or the table's own key to itself. The script now takes those keys off first and puts them back after the rename. Where a key has no name in your migrations it uses PostgreSQL's default name, with a comment asking you to check it. MySQL scripts had the same problem and now pause foreign key checks around the drop; generic scripts warn about it.

## [2.0.0] - 2026-12-22

### Changed
- **One look across every panel and dialog.** Titles share one size and colour, labels are sentence case, notice cards share their corners and padding, form fields and the Diff pickers look like search, every × is the same icon button, **+** is solid accent like the other primary buttons, and fields use the UI font. In table details the types reach the card's edge and **History**, **Open SQL** and **Lineage** float over the row on hover; a long table name is shortened, with the full name on hover. Small text (History meta, column counts, not null, file links) is 11px instead of 10px.
- **One diagram; panels open and close over it.** There is no **Diagram** tab any more: **Timeline**, **Diff** and **Problems** in the dock open their panel over the diagram, and a ×, Esc or the same dock button again closes it, leaving the diagram on its own with zoom in the dock. **Default tab on open** calls that **Diagram only**.
- **A new layout: the schema diagram under floating panels.** The ER diagram now fills the panel and always shows the selected migration, with the tables it added outlined green and the ones it changed amber. Rounded cards float over it: **History** on the left, the open panel on the right and a dock at the bottom with **Timeline**, **Diff**, **Problems**, **Export** and **+** (New Migration). Diagram fit and focus centre the tables in the space the panels leave open.
- **History is a vertical list instead of a dot strip.** Newest first, one row per migration with its name, version and what it changed. A red or amber dot marks a high- or moderate-risk migration, and ✕ or ! marks one with a validation error or warning. **All**, **Risky** and **Issues** filter the list and search sits above it. Schema changes not yet in a migration show as a one-row card at its top (what changed, **Review**, ×); its risk is in the review, and **+** creates it. The `‹` button hides History; **History** brings it back.
- **A quieter details panel.** The selected migration shows only the tables it changed; the rest fold under **N unchanged tables**, which replaces the **All tables / Changed** switch. **History**, **Open SQL** and **Lineage** appear when you hover a table or column (in the diff too), Edit and Delete are a pencil and a bin beside the name, and *not null* is plain text instead of a pill.
- **Diff is a range of History.** Shift-click a second migration (or Shift+↑/↓) to see the changes across the range in a sheet over the dimmed diagram; in the Diff view a click shows that one migration's changes. The From and To pickers are still there.
- **Keyboard:** ↑/↓, Home and End move through History, Shift extends the range, and ←/→ move between the dock's views.
- **Export** in the dock offers the schema as SQL at the shown version, all versions as JSON, or the diagram as PNG.
- **Usable at every window size, down to about 300×220.** Docked at the side (620 px or less), the panel shows one view at a time: a bar at the top names the selected migration, with ↑/↓ to step to a newer or older one and a **Pending** tag when there are schema changes not in a migration; clicking it opens History over the view, and picking a migration (or Enter, or Esc) closes it. Search results span that drawer and Diff puts From → To on one row. Where the diagram between History and the details would be too narrow or too short to read, the details take that space (closing them shows all of it). In a short window (340 px or less) History's head fits in two rows, the selected migration's title and risk shrink to one line, and the dialogs use the whole height and more width so the SQL editor and its buttons stay in view. In the narrowest dock Export is an icon and its menu opens inside the window, so every view and **+** stay in reach; dialog fields wrap instead of running off the edge. Opening a pending migration no longer shows a toast over the dialog's buttons.
- The accent colour is indigo (`#3B5BDB` light, `#7C95FF` dark) and diagram tables have rounder corners.
- The project site describes the new History list, diagram and pending card.

### Fixed
- **Export as SQL keeps composite primary keys.** A key over several columns was dropped from the script; it is now written as `PRIMARY KEY (a, b)`. The details panel marks each of its columns PK too, as the diagram already did.
- **Exported and generated SQL creates referenced tables first.** Tables were written alphabetically, so a script with foreign keys failed on the first table that pointed at one not yet created. Tables now follow their foreign keys (and drops run the other way). In a generated migration, new tables come before the changes to existing ones, so an existing table can gain a key to a new one. Two tables that reference each other, or a new table pointing at an existing table that the same migration changes (it may add the referenced column, or rebuild the table), get that key as an `ALTER TABLE … ADD FOREIGN KEY` once both exist (inline in SQLite, which can't add one later).
- **Long names stay inside their diagram cards.** A long table, column or type name ran over the next one or out of the card; it is now cut with an ellipsis.
- **The diagram follows an IDE theme switch straight away** instead of keeping the old colours until something redrew it.
- **Refreshing keeps your zoom and pan in the diagram.** It is fitted on first load and when you press **Fit**; once you zoom or pan, a refresh or another migration keeps that view.
- **The Problems count is readable on the selected tab** (it was 2.7:1 in the light theme and 1.7:1 in the dark one).
- **An apostrophe in a SQL comment no longer turns the rest of the editor into a string.** Comments and strings are read in one pass, so `--` inside a string stays part of the string too.
- **The panel opens on the Default tab from Settings.** The last tab you used used to win, so the setting did nothing. Its choices now use the tab names: Timeline, Diff, Diagram, Problems.
- **A table's history can be closed.** Its card has a × in the corner (Esc works too) instead of a **Clear Focus** button, and picking another migration in History closes it.
- The IDE no longer logs an error at startup saying **Refresh Migrations** and **Validate Migrations** don't declare their update thread.
- With History hidden, its **History** button no longer covers the start of the Diff sheet's From/To bar or the widened details panel.

## [1.8.1] - 2026-12-17

### Fixed
- **New migrations in a Flyway project get a name Flyway runs.** With the file name pattern left at its default, **New Migration** wrote `8.sql` next to `V7__add_index.sql`, and Flyway skips files that aren't `V<version>__<name>`. At the default the name now follows the latest migration: `V8__add_orders.sql` in a Flyway project, `8_add_orders.sql` where files are `<version>_<name>`. A pattern set in Settings still wins. The suggested name for a pending migration follows the same rule.
- **A new table is no longer flagged as moderate risk.** Every `CREATE TABLE` with a `NOT NULL` column was marked "New table requires complete inserts", so the timeline was amber nearly everywhere and the real high-risk versions stood out less. A new table has no rows to break, so it now reads as low risk.
- **The validation summary reads cleanly.** "Validated 6 migration(s). 1 error(s)," is now "Validated 6 migrations: 1 error."

## [1.8.0] - 2026-12-17

### Added
- **Each version shows its migration risk.** The risk analyser has always scored every migration, but only a pending migration showed the result. A timeline dot now carries a red (high) or amber (moderate) mark, its tooltip gives the headline, and the selected version's detail opens with a banner: the risk, its headline and up to three reasons, such as a required column added without a default.

### Changed
- **One toolbar row instead of three.** The header with the logo and tagline, the search-and-stats row and the tab bar are now a single 34 px row: tabs on the left, the counts and search on the right. **New Migration**, **Refresh**, **Export Schema** (JSON or SQL) and **Settings** moved to the tool window's title bar as icon actions, where IntelliJ keeps a tool window's own actions; they are also in **Find Action**. In a 400 px tool window about 200 px more of the schema is visible.
- **Buttons and fields are IDE-sized.** Controls are 28 px tall (24 px small) with 6 px corners, the primary button is a solid accent colour instead of a gradient, and buttons no longer lift on hover. The counts read "5 versions · 4 tables" and are hidden until a migration is found, so a new project no longer shows "0 versions".

## [1.7.0] - 2026-12-17

### Added
- **The timeline lists the schema statements it doesn't model.** Indexes, views, types, triggers, functions and MySQL's `RENAME TABLE` aren't part of the table model, so they were dropped without a word, and a migration that only adds indexes looked like it did nothing. A version's detail now lists them above the tables ("2 statements not shown in the tables below"), one line each, cut to 80 characters. Data statements, `PRAGMA` and transaction control aren't listed.
- **The panel takes the IDE's own colours and fonts.** With the New UI's Dark or Light theme the panel background, card surfaces and borders now come from the IDE's tool window colours, and text uses the IDE's UI font and SQL the editor font, so the panel no longer looks like a separate web page. Themes whose panel colour would push the panel's text under 4.5:1 contrast (Darcula, classic IntelliJ Light, some custom themes) keep the plugin's own surfaces. A theme change applies straight away. The ER diagram's **Export PNG** fills its background with the panel's colour instead of a fixed one.

### Changed
- The plugin's vendor is Jakub Neděla instead of Schema Tools.
- `./gradlew publishPlugin` reads the JetBrains Marketplace token from the `PUBLISH_TOKEN` environment variable.

### Fixed
- **ER diagram tables no longer overlap.** Rows were laid out 220 px apart whatever the tables held, so a table with ten or more columns ran into the table below it, and with table dragging off there was no way to move them apart. Each row now starts below the tallest table of the row above. The auto layout is no longer remembered per version for the session either, so a table that gains columns is laid out again.
- **Selecting a version no longer replays the timeline animation.** Each click rebuilt the timeline and swept every connector in again, one after another 0.1 s apart, so with 100 migrations the sweep took ten seconds and restarted on every click. Only connectors that weren't on screen before animate now, with the stagger capped at about a second. With the system's *reduce motion* setting on, the panel turns off its animations and smooth scrolling.
- **Timestamp versions are told apart on the timeline.** A dot showed the last four digits of its version, so with 14-digit timestamps (Rails-style, goose, dbmate) the dots read `…3000`, `…3100`, `…3200`. A timestamp version now shows its place in the history (`#1`, `#2`, …); the file name below the dot and its tooltip still give the full version. Whole and dotted versions are shown as before.
- **The light theme no longer keeps dark patches.** The timeline strip, the first-run "No migrations found yet" card and the toasts painted fixed dark colours, so in a light IDE theme they stayed near-black and the card's text fell to about 2:1. They now take the theme's own surfaces.
- **Primary buttons and the selected timeline version are readable in the dark theme.** Their white text sat on the light teal-to-blue gradient at about 2:1; it is now near-black there (7.5:1 or better), and the light theme's gradient is a shade darker so its white text stays above 4.5:1.
- **Muted text, error pills and header counts reach WCAG AA in both themes.** `--text-muted` on input backgrounds, the light theme's error red on its tint and the light theme's header numbers were just under 4.5:1.
- **The plugin description no longer says ER diagram tables can be dragged.** Tables stay where the layout puts them; the diagram pans with click-drag and zooms with the buttons. The description now also links the website, the source code and the issue tracker.

## [1.6.9] - 2026-12-13

### Fixed
- **Renumbering a migration keeps its zero padding.** The duplicate-version quick fix dropped it, so `000002_a.up.sql` became `3_a.up.sql` and `0005__x.sql` became `6__x.sql`, out of line with every other file in the folder. A zero-padded version now keeps its width (`000002` → `000003`, `0099` → `0100`), taking more digits only when the new number needs them; the `.down.sql` twin gets the same name. An unpadded version stays unpadded, and a dotted or underscored Flyway version (`V1.1__`, `V1_1__`) is written as before.

## [1.6.8] - 2026-12-13

### Fixed
- **Deleting a golang-migrate up script deletes its down script too.** Since 1.6.7 the `.down.sql` isn't on the timeline, so deleting `000002_x.up.sql` from the panel left `000002_x.down.sql` behind, with nothing in the panel to show or delete it. It is now deleted with the up script, in the same undoable command, and the confirmation names it ("Also deletes 000002_x.down.sql"). Only the file beside it with exactly that name goes; a `.down.sqm`, a differently cased name or a file in another folder is left alone.
- **The delete confirmation no longer says it can't be undone.** Deleting from the panel has been an IDE command since 1.6.0, so **Edit → Undo** brings the file back; the confirmation now says so.

## [1.6.7] - 2026-12-13

### Fixed
- **golang-migrate's down scripts are no longer replayed.** `000002_x.down.sql` was read as a step of the timeline, so its `DROP`s undid the `000002_x.up.sql` before it, and the pair was flagged as a duplicate version. `*.down.sql` / `*.down.sqm` files are now skipped, like Flyway's undo scripts. Renumbering an `.up.sql` from the duplicate-version quick fix renames its `.down.sql` with it, in the same undoable command.
- **goose and dbmate migrations stop at their down section.** Both keep the down migration in the same file (`-- +goose Down`, `-- migrate:down`), and its `DROP`s ran right after the up section. Only the up section is applied now: what follows the up marker (`-- +goose Up`, `-- migrate:up`) when there is one, up to the down marker. The markers are matched in any letter case, on a comment line of their own. The panel still shows the whole file.
- **Migrations with the same version keep one order.** Two files with one version came out in the order the folders happened to be walked, which could change between scans. They are now ordered by file name, then path.

## [1.6.6] - 2026-12-13

### Fixed
- **Migrations in an Additional migration directory outside the project are read again when they change outside the IDE.** The IDE never watched such a folder, so after a `git pull` there (or any edit made outside the IDE) the timeline kept the old migrations, and even **Refresh** showed them, since it re-read the IDE's cached copy. The folder is now watched like the project, and **Refresh** reads it from disk.

## [1.6.5] - 2026-12-13

### Fixed
- **A new migration's default folder is always inside the project.** A *Default migration directory* setting pointing outside the project was still proposed in Create Migration, which then failed, since the plugin never writes outside the project. The detected folder is proposed instead.
- **A column named `key` or `index` with a space before its size is read as a column.** `key varchar (255)` was taken for an index on a column called `255`, and the column was missing from the table.
- **Constraints follow their columns.** A table-level `UNIQUE`, `CHECK` or index outlived the column it was on when that column was dropped, and kept the old name when it was renamed, so the rebuild draft warned about a constraint on a column that no longer existed. It now goes with a dropped column and follows a renamed one.
- **Your answer to "where does the history start?" sticks.** Answered while a background check of the schema files was running, it was overwritten when the check finished, and the question came back.

## [1.6.4] - 2026-12-12

### Fixed
- **A migration from an Additional directory outside the project is read-only in the panel.** Edit, Delete and Renumber were still offered for it, though the plugin never writes outside the project: Delete did nothing after you confirmed it, and Renumber stayed stuck on "Renaming…". Those controls are now hidden for such a migration; it still opens like any other.

## [1.6.3] - 2026-12-12

### Fixed
- **Changes in an Additional migration directory outside the project update the timeline.** A migration added or edited there reached the plugin's cache, but the panel's own auto-refresh only looked inside the project, so the timeline kept showing the old state until something else refreshed it.
- **An Additional migration directory typed in a different letter case is watched.** On a file system that ignores case, such as macOS's default, `~/shared/db` reads the same folder as `~/Shared/DB`, but changes in it were compared with the path as typed and never noticed.

## [1.6.2] - 2026-12-12

### Fixed
- A migration from an **Additional migration directory** outside the project opens from the panel. It was on the timeline, but clicking it failed with "Path is outside the project". Opening is the only action that reaches outside the project: editing, deleting and renumbering still work only on files inside it.

## [1.6.1] - 2026-12-12

### Fixed

- **The panel broke after a restart once a table had been dragged (1.6.0).** The ER diagram's table positions were saved to the workspace file in a form the IDE wrote but read back as empty entries. After the next restart the settings failed to load, which left the panel, the settings page and every save broken. The positions are now stored as plain XML, and positions 1.6.0 saved are read and kept. An entry that can't be read is skipped instead of failing every later read.
- **The shared settings file stopped changing again (1.6.0).** The IDE stores these settings as JSON and ignored the markers that were meant to leave the table positions and the last compared versions out of `SqlMigrationVisualizer.xml`. So they were still written there on every drag or compare, and on an upgrade from 1.5.13 the saved layouts were dropped instead of being carried over. Both now move to the workspace file as 1.6.0 promised, and values earlier versions left in the shared file are read once and then left out.
- **New migrations aren't proposed for a folder outside the project.** With no default directory set, the Create Migration dialog could pick the folder of a migration from an Additional directory outside the project, and creating there failed with "Path is outside the project". Only folders inside the project are proposed now.

## [1.6.0] - 2026-12-12

### Added

- **Undo for the panel's file actions.** Deleting a migration, renumbering a duplicate, saving an edited migration and creating one from the panel are now named IDE commands that **Edit → Undo** (⌘Z) takes back from anywhere in the IDE: a deleted migration comes back, a renumbered one gets its old name. They were plain writes with nothing to undo, so a delete was final. An edit is written through the file's document, which also keeps an open editor in step.

### Fixed

- **Additional migration directories are read.** The setting only fed the guess for where new migrations go; the scan never looked there, so a folder under `build/`, a dot-folder such as `.db/migrations`, or one outside the project never joined the timeline, although the settings page and the manual tests said it would. Those folders are now scanned and watched (a relative entry starts at the project root), changing the list rescans straight away, and a folder the project scan already reaches isn't read twice. Files outside the project are shown but, as before, can't be edited, deleted or renumbered from the panel.

### Changed

- **Per-person state moved out of the shared settings file.** The ER diagram's table positions, the last two versions compared, and the schema-change tracking (`SqlDelightSchemaChangePrompt.xml`: the starting-schema answer and the hashes of the schema files) changed on almost every drag or save, and lived in `.idea` files teams commit. They are now kept in the workspace file (`.idea/workspace.xml`), which is per person. Values saved by earlier versions are read once and carried over, so nothing is lost; the shared files stop changing.

## [1.5.13] - 2026-12-12

### Fixed

- The version buttons open the version they show. **View Version** and **Compare** in table history, the column and table focus buttons on the timeline, and the focus buttons in Schema Diff wrote the version into the click as a bare number, so the browser read it as one: `1.10` opened version 1.1 (or nothing), `010` was read as 8, a three-part version such as `1.2.3` was a syntax error that left the button dead, and the baseline `0` jumped to the latest version instead. Whole-number and timestamp versions were unaffected. The version is now passed as text, quoted and escaped like the table and column names next to it

## [1.5.12] - 2026-12-12

### Fixed

- A project that already had migrations when the plugin first saw it no longer gets every migration applied twice. The timeline started from the schema files as they were at that moment and replayed the migrations on top, so in a SQLDelight project, whose `.sq` files already hold the latest schema, `ALTER TABLE users ADD COLUMN email` showed `users` with `email` twice and validation reported the duplicate. Nothing records what the database looked like before the first migration, so the plugin now asks once: **From an empty database** (the migrations build the whole schema) or **From the current schema files** (they are the state before the first migration, as with a baseline dump). Until you answer, the timeline starts from an empty database. The answer is kept with the project; **Reset Cached Baseline** in the settings asks again. A project the plugin saw before its first migration is not asked, and neither is one whose start was recorded by an earlier version

## [1.5.11] - 2026-12-12

### Changed

- `bump-version.sh` cuts a release the way AGENTS.md describes it. It refuses to start on a working tree with uncommitted changes or when `[Unreleased]` has no entries, moves those entries under `## [x.y.z] - <date>` (it used to insert an empty section and leave them behind), sets `pluginVersion`, runs `test`, `buildPlugin` and `verifyPlugin`, and only then commits `Release x.y.z` and creates the annotated tag. It no longer pushes: it prints the `git push` and `gh release create` commands instead, and puts both files back if a check fails

### Fixed

- Columns whose names start with `check`, `unique` or `constraint` are no longer dropped from `CREATE TABLE`. `checksum TEXT`, `check_in DATE`, `unique_id TEXT` and `constraint_type TEXT` were taken for table constraints and left out of the table, so they were missing from the timeline, the diff and the ER diagram. MySQL's index lines inside `CREATE TABLE` — `KEY idx (col)`, `INDEX idx (col)`, `FULLTEXT KEY …` — are no longer read as a column called `KEY` or `INDEX`
- Validation no longer reports a foreign key whose target differs from the table's name only by case. `REFERENCES Users` against a table created as `users` raised "Foreign key references non-existent table", once for that version and again for every later one. The check now resolves the name the way the rest of the plugin does, ignoring case
- A file saved with a UTF-8 byte order mark (as Windows editors often do) no longer loses its first statement. The mark stayed in front of the text, so the first `CREATE TABLE` of a schema file was not recognised and its table was missing from the baseline, and a migration starting with `DROP TABLE` did not drop the table
- Renaming a table or a column is no longer scored as dropping it. `ALTER TABLE users RENAME TO accounts`, `RENAME COLUMN name TO full_name` and MySQL's `CHANGE COLUMN` were reported as high risk "Table dropped" / "Column dropped" (and a renamed primary key column as "Primary key changed"), although the data stays where it is. They are now medium risk "Table renamed" / "Column renamed": what breaks is whatever still uses the old name. The pending-migration banner scores a rename the same way when its draft renames instead of dropping
- The panel follows the IDE theme again. Switching between a light and a dark theme with the panel open left it in the old colours, because the panel listened for the change where it is never announced. It now also follows a change of the editor colour scheme alone, and a panel opened in a light IDE no longer starts out dark: the theme is applied again once the page has loaded
- The panel's embedded browser is released when the tool window or the project closes. It was never disposed, so a closed project could leave its browser behind. On an IDE runtime without JCEF the tool window now shows a message saying so, with how to switch runtime, instead of failing with an exception
- Choosing the migration directory in the Create Migration dialog works on Windows and Linux. The dialog only picked folders on macOS; elsewhere it asked for a file, and the file's path was then used as the directory, so the migration could not be created. It is now the IDE's own folder chooser on every platform
- Renaming, moving or deleting a folder of migrations or schema files updates the timeline. Only changes to the files themselves were noticed, so after the folder was deleted the panel went on showing its migrations, and **Refresh** did not help because it reused the same remembered scan. A migration renamed to a name that is no longer a migration, or moved out of the project, now leaves the timeline too, and **Refresh** (in the panel toolbar and as the IDE action) always reads the files again
- Generated migrations no longer drop constraints without saying so. The draft's `CREATE TABLE` and table rebuild wrote only names, types, `NOT NULL`, defaults and keys, so a rebuilt table silently lost its `UNIQUE` and `CHECK` constraints, `AUTOINCREMENT`, `COLLATE` and `ON DELETE` / `ON UPDATE` actions. The draft still cannot write those, but each statement that would lose them (`CREATE TABLE`, a rebuild, `ADD COLUMN`, MySQL's `MODIFY` / `CHANGE COLUMN`) now has a `-- WARNING:` above it listing them as they were written, and every rebuild warns that the table's indexes and triggers are dropped with it
- Generated SQL quotes table and column names that are reserved words (`"order"`, `"group"`, MySQL `` `key` ``), keeps a foreign key's constraint name, and renames a schema-qualified table back from its rebuild name without repeating the schema (`ALTER TABLE public.users__new RENAME TO users`, which is what PostgreSQL accepts)

## [1.5.10] - 2026-12-12

### Security

- A migration file's name is escaped before it is drawn in the timeline. It was written into the page as markup, so a project containing a file named like `1_<img src=x onerror=…>.sql` ran that script inside the tool window as soon as the timeline was shown, with access to the plugin's own actions (saving and deleting migration files). The table name in the "Selected table is not in this version" message is escaped the same way, and version labels in the timeline, table history, validation and search results now go through the same escaping as every other value

## [1.5.9] - 2026-12-02

### Changed

- Plugin ID and Kotlin package are now `dev.jakub.sqlmigrationvisualizer` (was `io.github.jakub.sqlmigrationvisualizer`), matching the `dev.jakub.<app>` scheme used by the other projects. The IDE sees it as a different plugin, so uninstall a build installed under the old ID.

## [1.5.8] - 2026-11-28

### Fixed

- Postgres' `IF EXISTS` and `IF NOT EXISTS` in `ALTER TABLE` are understood. `ADD COLUMN IF NOT EXISTS email TEXT` added a column called `IF` with the type `NOT EXISTS EMAIL TEXT`, `DROP COLUMN IF EXISTS name` left `name` in place, and `ALTER TABLE IF EXISTS users …` was ignored and reported as altering a missing table called `IF`. `ADD COLUMN IF NOT EXISTS` now leaves an existing column as it is, and `ALTER TABLE IF EXISTS` is never reported for a missing table
- An `ALTER TABLE` with several comma-separated actions applies each of them. `ADD COLUMN email TEXT, ADD COLUMN age INTEGER` gave `email` the type `TEXT, ADD COLUMN AGE INTEGER` and never added `age`, and `DROP COLUMN a, DROP COLUMN b` dropped only `a`. A comma inside a quoted default (`DEFAULT 'a, b'`) no longer splits a column in `CREATE TABLE` either
- Constraints and indexes added by `ALTER TABLE` no longer show up as columns: `ADD CONSTRAINT … UNIQUE`, `ADD UNIQUE (…)`, `ADD CHECK (…)`, `ADD CONSTRAINT … CHECK`, and MySQL's `ADD INDEX` / `ADD KEY` each added a column such as `CONSTRAINT USERS_NAME_KEY`. MySQL's `DROP INDEX` no longer tries to drop a column called `INDEX`
- `DROP TABLE a, b` drops every table in the list, not only the first
- Validation no longer reports `ALTER TABLE` on a table that the same migration creates (or renames to) a few statements earlier. Dumped schemas create every table first and add their constraints with `ALTER TABLE` afterwards, so an initial migration was full of false "non-existent table" errors

## [1.5.7] - 2026-11-27

### Changed

- Build tooling moved to Gradle 9.9.3 and IntelliJ Platform Gradle Plugin 2.20.1. The Plugin Verifier still passes on every released IntelliJ IDEA from 2024.1 to 2026.3

### Fixed

- Flyway migrations with a version that isn't a plain whole number are now read as migrations: dotted and underscored versions (`V1.1__add_index.sql`, `V1_1__add_index.sql`) and timestamps (`V202401151030__create_users.sql`, too large for the old 32-bit version). None of them matched a pattern, so they were read as baseline schema files and folded into version 0, and the timeline showed their tables as present from the start. Versions now compare part by part, as in Flyway (`1.2` < `1.10` < `2`), `1.0` and `1` count as the same version, and a timestamp reaches the web UI as text, so no digits are rounded away
- Flyway's repeatable (`R__`), undo (`U1__`) and baseline (`B1__`) scripts are no longer read as baseline schema files. They aren't steps of the timeline, and an undo script's `DROP TABLE` ended up in version 0
- Validation no longer reports a gap between two timestamp versions or next to a dotted one, since those skip numbers by design. A jump from a small version to a timestamp is still reported as a large gap, because it usually means two naming styles are mixed
- Create Migration takes timestamp-sized versions, where the version field stopped at 9 digits, and a dotted version (`1.2`) when the file name pattern is Flyway's `V{version}__{name}`; with any other pattern a dotted version would be read back as a different one, so the dialog explains that instead. The suggested next version is one past the highest version's first number (`1.2` → `2`, `202401151030` → `202401151031`)

## [1.5.6] - 2026-11-26

### Fixed

- The IDE's Plugins list shows the plugin's logo instead of the default plugin icon. Since 1.5.0 it was shipped only as `pluginIcon.png`, which IntelliJ ignores, so the list showed the default plugin icon. It is now `pluginIcon.svg`, the same brand logo

## [1.5.5] - 2026-11-26

### Changed

- Builds with Kotlin 2.1.21, the version the sibling plugins use. Kotlin 2.0.21's Gradle plugin declared dependency "Usage" attributes with legacy values (`java-api-jars`, `java-runtime-jars`) that Gradle 9 deprecates and Gradle 10 turns into a build error. The plugin ZIP still ships no Kotlin stdlib, and the Plugin Verifier still passes on every released IntelliJ IDEA from 2024.1 to 2026.3

## [1.5.4] - 2026-11-07

### Changed

- Reading the schema and opening migration files no longer use APIs that IntelliJ 2026.3 deprecates, so a later IDE that removes them won't break the plugin. Checked against every released IntelliJ IDEA from 2024.1 to 2026.3
- Build tooling moved to Gradle 9.6.1 and IntelliJ Platform Gradle Plugin 2.19.0, matching the sibling plugins. The plugin ZIP no longer bundles `kotlin-stdlib` and `annotations`, because the IDE provides them

## [1.5.3] - 2026-08-01

### Fixed

- The validation count badge on the tab bar was unreadable in dark theme — white text sat on `--color-error`, which is a light pastel there, for a contrast ratio of 1.97:1 against the WCAG AA floor of 4.5:1 (the warnings-only amber variant was worse at 1.62:1). Both now use `--text-inverse`, reaching 9.44:1 and 11.53:1. The same white-on-pastel mistake in the validation summary icon is fixed with it
- Light theme's `--color-warning` darkened from `#B56A00` to `#A35F00`. The old value failed AA both as badge background with white text (4.18:1) and as body text on the light page background (3.90:1); the new value clears both at 5.01:1 and 4.67:1
- ER diagram table borders no longer look pinched around the title on hover. The header was filled *after* the border was stroked, and since a canvas stroke straddles its path, the fill covered the inner half — so the 2px hover border rendered at 1px alongside the header while the rest of the card kept full width. The border is now stroked last
- Three light-theme tokens failed the WCAG AA 4.5:1 floor as body text and are now darkened, hue preserved: `--text-muted` `#79889E → #627187` (3.36:1 → 4.63:1, the default color for empty states and secondary labels, so the most widely felt), `--color-success` `#0B8D59 → #0A7F50` (3.94 → 4.70), and `--color-error` `#D14343 → #CE3737` (4.26 → 4.63). Every text/background pair in both themes now clears AA; dark theme was already passing and is untouched
- ER diagram table boxes had all of their body padding at the bottom. The height was computed as `headerHeight + rows + padding` while the first row was drawn at exactly `headerHeight`, so the top row sat flush against the header divider and the full 12px collected under the last row. The padding is now split across both ends, leaving the box height unchanged
- The version dropdown no longer looks lighter than the buttons beside it. Its trigger used `--control-bg`, the surface reserved for input fields, even though the trigger is a `<button>` in a toolbar row of `.btn-ghost` buttons and the only `<select>` in that group (`.version-select-native`) is invisible. It now uses the same `--control-bg-quiet` as its neighbours
- Card status borders (added / removed / modified) were hardcoded to colors outside the palette — a green, red and amber that were near, but not equal to, `--color-success` / `--color-error` / `--color-warning`, and that stayed fixed when the theme changed. They now derive from the real tokens and follow light theme properly

### Changed

- The app-shell markup moved out of Kotlin into `web/index.html`. `VisualizerPanel.buildFullHtml()` held the entire HTML document — every panel, toolbar, modal and empty state — as a 429-line raw string, which meant no HTML tooling and a recompile for any markup edit, even though the CSS and all eight scripts were already loaded from resources. `VisualizerPanel` drops from 671 lines to 270 and is now just the panel controller; the Kotlin side substitutes `{{placeholder}}` tokens in a single pass, so injected CSS/JS is never rescanned. Verified the generated document is byte-identical to the previous output apart from one inert trailing newline
- Every button in the web UI is now a member of the `.btn` family. The two bespoke button styles — `.inline-source-btn` (8 call sites) and `.search-action-btn` (3) — each re-implemented a full button from scratch, which the project's own UI rules forbid. They are replaced by two new reusable pieces, a `.btn-xs` size and a `.btn-accent` variant; `.search-action-btn` survives only as a modifier carrying its deliberate accent hover
- 44 raw `rgba()` literals are now `color-mix()` over the design tokens, per the documented tint convention. The remaining literals are drop shadows, inset highlights and fixed gradient stops, which aren't token tints
- Replaced the last hardcoded `font-size` / `font-weight` values on `.btn-sm` and `.risk-badge` with the matching scale tokens, and added the required `line-height: 1` to `.badge` and `.risk-badge`
- Buttons now have a design-system focus ring (`.btn:focus-visible` using `--control-focus-shadow`, the same token the inputs already use). Previously no `.btn` focus rule existed at all, so keyboard focus fell back to the browser default
- Removed dead styling for `.diff-selector select`. Every `<select>` in that container is `.version-select-native`, which is `opacity: 0` at 0×0 — the rules could never render
- Moved the remaining inline styles out of the JS templates into classes (`.empty-state-inline`, `.empty-state-title-success`, `.empty-state-action`); only the per-index `animation-delay` values stay inline, since they're computed

## [1.5.2] - 2026-08-01

### Fixed

- `ALTER TABLE` now resolves its target regardless of identifier case. Unquoted SQL identifiers are case-insensitive, but the parser kept its working schema in a case-sensitive map, so `ALTER TABLE Users …` against a table created as `users` silently did nothing — the statement was dropped and the column simply never appeared in the timeline, diff, or ER diagram. The table keeps whichever spelling it was first declared with
- Schema-qualified table names no longer produce a phantom validation error. `ALTER TABLE public.users` was matched with a pattern that stopped at the dot, so every such statement reported "references non-existent table 'public'". Both the `ALTER TABLE` and `DROP TABLE` checks now use the same qualified-identifier handling as the parser, and compare case-insensitively
- The validator no longer warns about the SQLite table rebuild this plugin generates itself — the `BEGIN`/`COMMIT` pair between `PRAGMA foreign_keys` guards is intentional, so creating a SQLite migration and then validating it no longer flags your own generated output

### Changed

- A migration wrapping its statements in `BEGIN` … `COMMIT` now reports a single transaction warning instead of one per transaction statement

## [1.5.1] - 2026-08-01

### Fixed

- File paths arriving from the web UI are now checked against the project root before any file operation — `openFile`, `saveMigration`, `createMigration`, and `deleteMigration` previously acted on whatever absolute path they were handed. The check canonicalises both paths, so `..` segments and sibling directories that merely share a name prefix (`/project-other` vs `/project`) are rejected; `renumberMigration`'s existing prefix-only check was replaced with the same helper. Export ("Save As") is deliberately exempt — that destination comes from the user's own file dialog
- `escapeJs()` now escapes HTML metacharacters in addition to quotes and backslashes. Its output is embedded in double-quoted `onclick` attributes, so a migration file path containing a double quote could close the attribute early and inject another one — table and column names were never affected, since the parser restricts identifiers to word characters
- `JcefBridge.dispose()` was leaking `renumberMigrationQuery` — 13 `JBCefJSQuery` objects were created but only 12 released, so every tool-window close leaked a query slot

### Changed

- `createMigration` builds the target filename once instead of twice — the second copy re-read the mutable settings state, so a filename-pattern change landing mid-call could return a path that didn't match the file actually written

## [1.5.0] - 2026-06-02

### Added

- Marketing site: "Download latest .zip" CTA in the install section that targets `releases/latest`, so visitors get a one-click path to the prebuilt plugin once a release is published — build-from-source is preserved behind an "Or build from source" disclosure
- Marketing site: `site.webmanifest` linked from the page for installable / PWA-style metadata
- Marketing site: expanded footer with Source · Report an issue · Changelog · License links and a "Built by Jakub Neděla" credit line
- `<link rel="canonical">` on the marketing site, paired with the existing `og:url`, so search engines and link unfurlers resolve the page to a single URL

### Changed

- Marketing site: mobile nav (≤640px) now keeps the section links visible via a horizontally scrollable strip with edge-fade mask, replacing the previous behavior that hid every link except the GitHub button — brand collapses to icon-only on phones to leave room
- Marketing site: inline `<code>` inside body prose (lede, FAQ answers, dialect notes) no longer renders as a chunky blue chip — it's now a soft monospace accent that flows with surrounding text; `<pre>`/`<code>` blocks keep their chip treatment
- Marketing site (`docs/`) is now properly responsive on mobile — fixed the nav cramping at narrow widths (brand text and "Live demo" link previously wrapped to two lines on a 375px viewport), tightened card and section paddings at ≤640px, and added a ≤420px breakpoint for compact phones
- Hero headline is now a single inline sentence — the gradient phrase "the way you think about it." continues from "See your database history" instead of being forced onto its own line by a hard `<br>`, so it reads as one statement and wraps naturally at every width
- Demo control chips (`.seg-chip`) on mobile now meet the 44px WCAG 2.5.5 touch-target recommendation — previously ~30px tall, which was uncomfortable to tap accurately on a phone
- Sticky-nav anchor offset is now derived from a `--nav-h` variable instead of a hardcoded `72px` `scroll-padding-top` — anchored sections (`#demo`, `#dialects`, `#faq`, `#install`) now land with a consistent 8px gap below the nav at every breakpoint, instead of an oversized gap on phones where the nav is shorter
- Lede copy no longer uses "visual" twice in one sentence — "turns it into a navigable timeline" replaces "turns it into a visual timeline"

### Fixed

- Marketing site: FAQ summary marker now hidden cross-browser — added a `summary::marker { content: "" }` rule alongside the existing `::-webkit-details-marker` reset so the native disclosure triangle no longer leaks through on Firefox

### Removed

- Marketing site: "Most loved" tag on the Risk Scoring feature card — was a social-proof claim without data to back it
- Placeholder "Inside the tool window" screenshots section (`#screenshots`) — was showing three generic SVG icons in fake IDE chrome instead of real product captures, which made the section look unfinished; we'll bring it back once there are actual screenshots to ship

## [1.4.0] - 2026-06-01

### Added

- SQLite as a first-class generator dialect (Settings → Tools → SQL Migration Visualizer → Preferred generator dialect). SQLite cannot `ALTER COLUMN` in place, so any column type / nullability / default change automatically falls back to the standard 12-step rebuild dance — `PRAGMA foreign_keys=OFF` + `BEGIN TRANSACTION` + new table + `INSERT … SELECT` + drop + rename + `COMMIT` + `PRAGMA foreign_keys=ON` — with comment guidance to recreate any indexes, triggers, or views that referenced the old table

## [1.3.1] - 2026-05-16

### Changed
- Pending Migration banner now uses the same success green as the validation panel — banner tint, badge, icon, and divider all aligned on `--color-success` instead of a teal that competed with it
- Review Draft button uses the standard ghost button style, matching Cancel Pending — removes the one-off blue-text treatment that made it look like a different control type
- Toned down the small primary button's drop shadow so it no longer overwhelms the ghost buttons next to it in tight banners
- Unified the corner radius of `.btn-sm` and `.risk-badge` so the buttons and the High/Medium/Low risk pill on the Pending Migration row look like the same family of controls
- Removed the redundant blue left border on info-severity validation cards (the severity badge already conveys the level)
- Modal dialogs now size to their content instead of always filling 80vh — short forms (e.g. Review Pending Migration with a small SQL snippet) no longer leave a large empty area below the content; long content still scrolls within the same max-height
- Fixed the SQL editor opening at an inflated height in the Create/Review Migration dialog — the autosize measurement ran while the modal was still hidden (zero width) and produced a hundreds-of-pixels-tall textarea; it now measures after the modal is visible
- The Pending Migration banner and the "Create Suggested Migration" header button now clear correctly after the suggested migration is created — the pending-suggestion state is re-evaluated as soon as the new migration file is written, instead of only on the next explicit Save action
- Timeline version dot no longer breaks the `…1234` truncation onto two lines for long versions — added `white-space: nowrap` and trimmed the template-literal whitespace that was letting the ellipsis wrap to its own line
- Search-result and validation `v<N>` chips now use inline-flex centering, so the version text sits properly in the middle of the pill instead of riding the baseline
- Table-card column rows now lay out on a single line — badges, type token, and Lineage/SQL buttons no longer wrap below the column name when the card is narrow; the column name truncates with an ellipsis if it's too long
- ER diagram no longer shows a horizontal scrollbar at moderate tool-window widths — the toolbar (version, zoom, fit, export, legend) now wraps to a second line when it would otherwise overflow, instead of only wrapping below the compact-width breakpoint
- Schema table cards now require ~480px of card width before they pack horizontally — the previous 260px minimum was forcing column names to truncate to a few characters (`ord…`, `pr…`) when 4 cards lined up on a wide tool window; the responsive grid now caps to 2–3 cards per row on typical widths so column names, FK target, type, and per-column action buttons all fit in one line
- Removed the Name field from the Edit Migration dialog — the filename of an existing migration can't be changed through this dialog, so the disabled input was just visual noise
- Removed the per-column "SQL" button from Timeline table cards — the same "Open SQL" affordance is still available on each table-card header, so the per-column button was redundant noise; column rows are now lighter and have more room for names and badges
- Table-history summary cards no longer cap the introduced/removed column chips at four — when a table is introduced with eight columns, all eight chips are shown instead of `+id +name +username +birthday` and silently dropping the rest
- Added-column chips (`+name`) are now tinted green and removed-column chips (`−birthday`) tinted red in the table history view, instead of both rendering as the same neutral gray pill
- Column lineage cards for introduced/removed columns no longer duplicate `type` and `NULL allowed` as both a bullet-joined summary line and a pair of chips below — the chips were a literal copy of the summary and added nothing
- `BASELINE` and `ADDED` status badges in table/column history no longer share the same green tint — baseline is now blue (informational, "this existed at the starting point") and added stays green (something genuinely new)
- Schema Diff summary card simplified — dropped the long instructional subtitle and the four bordered counter pills, replaced with a compact `1 table changed · +1 column · −1 column` line; zero counts are hidden, and the risk badge moved to the top-right corner. Copy Summary button removed (the same info is one click away in the migration draft).
- `CHANGED` / `ADDED` status pills in both the Schema Diff table headers (`.status-tag`) and the Timeline table cards (`.table-status-pill`) are now horizontally centered — they were `<span>`s with padding and `min-height` but no `display: inline-flex` / `justify-content: center`, so `letter-spacing: 0.5px` was pushing text off-center.
- Centered text horizontally inside every pill/chip/tag/badge class — `.migration-suggestion-badge`, `.empty-state-badge`, `.preview-table-tag`, `.table-history-focus-chip`, `.table-history-change-chip`, `.diff-mini-pill`, `.diff-change-chip`, and `.validation-pill` all now have `display: inline-flex; justify-content: center; line-height: 1` for consistent vertical+horizontal centering across the design system.
- Schema Diff summary no longer stacks per-risk-item "Column dropped" cards below the count line — the risk headline (e.g. `High-risk diff review recommended`) and the colored risk badge already signal the severity, and the per-table breakdown is right below in the diff body, so the list was duplicating information.
- Removed the "Changes in this version" section from the Timeline migration detail view — the timeline strip and the table cards already convey which tables changed, and the one-line `~ Table user modified (+birthday_test; −birthday)` summary was the third place the same information appeared. The associated JS, HTML, CSS, and collapsible-section bookkeeping were all stripped.
- Schema Diff summary card no longer renders the `<risk-level> diff review recommended` headline below the count line — the colored `High risk` / `Moderate risk` / `Low risk` badge in the top-right corner already signals severity, so the sentence was duplicating what the badge says.
- Schema Diff summary card removed entirely — the title (`Version A → Version B`), the count line, and the risk badge were all duplicating information the per-table breakdown below already shows. The `#diff-summary:empty` rule keeps the container fully collapsed when no card is rendered, and the dead `renderSummary` JS function plus its CSS rules were stripped.
- Validation summary card is now suppressed entirely when there are no issues — the `Validated N migration(s). All checks passed ✓` line plus three `0` pills was redundant with the existing "All checks passed" empty state below; the empty state now also surfaces the migration count
- When issues exist, the validation summary only shows non-zero pills (e.g. just `1 error` instead of `1 error · 0 warnings · 0 info`)
- Removed the thin grey horizontal divider running underneath the Timeline / Schema Diff / ER Diagram / Validation tab bar — the active-tab blue underline is already enough visual separation
- ER diagram: the canvas now sizes from its own laid-out CSS box (with the ER panel clipped to `overflow: hidden`), so the chicken-and-egg between canvas width and the panel's scrollbar no longer produces a stray horizontal scroll
- ER diagram: the viewport now always fits to the table layout on render — previously, when a project had stored table positions from earlier sessions, `fitToView()` was skipped and the saved layout rendered with the initial pan of (0, 0), leaving content stuck in the top-left corner

### Added
- ER diagram: click-drag the canvas to pan around the diagram (zoom remains button-only; table dragging stays disabled, so the layout is stable)
- ER diagram PNG export now strips any hover or focus highlights so the image is clean, and stamps a subtle white "SQL Migration Visualizer" watermark with the plugin logo in the bottom-right corner
- ER diagram zoom is now button-only (+, -, fit) — removed wheel zoom, canvas pan, and table-drag gestures for a more predictable view, especially on trackpads and touch surfaces

## [1.3.0] - 2026-05-16

### Added
- Confirmation dialog when closing the Create Migration dialog with unsaved SQL content — prevents accidentally discarding in-progress migrations
- Escape key now closes the Create Migration dialog (routed through the same unsaved-content confirmation) and dismisses the confirmation dialog itself
- One-click "Renumber to v&lt;N&gt;" quick-fix on duplicate-version validation issues — resolves the common feature-branch conflict where two branches landed migrations with the same version, and the button shows the exact target version so you know what to expect before confirming

### Changed
- Buttons now have a visible disabled state, and the Renumber quick-fix button disables itself while a rename is in flight to prevent accidental double-fires

### Fixed
- Prevented OOM crash when validating projects that mix sequential and Flyway-style timestamp versions — large version gaps are now summarised instead of enumerated
- Text caret now reliably reappears in inputs and the SQL editor when the JCEF browser regains focus or after intermittent focus desyncs
- Timeline version dots stay a consistent 38px circle for all version lengths — long versions are truncated to the last digits inside the dot (with the full version available on hover), and the migration filename label has more room to display in full

## [1.2.7] - 2026-05-06

### Changed
- Removed the redundant context card from the Create Migration dialog
- Create Migration dialog scrollbar now follows the SQL editor caret as the editor grows
- Aligned main plugin chrome, search/stat rows, tabs, and panel content to shared horizontal padding
- Unified plugin control styling across buttons, dropdowns, search fields, steppers, and status pills

### Fixed
- Made editable input caret/cursor styling explicit to avoid intermittent missing carets

## [1.2.6] - 2026-05-06

### Changed
- Added field-level required validation for SQL Statements in the Create Migration dialog
- Version input in the Create Migration dialog now falls back to 0 instead of staying empty
- Improved search field icon spacing

### Fixed
- Reduced Create Migration SQL editor scroll lag by avoiding syntax-highlight rerenders during scroll

## [1.2.5] - 2026-05-05

### Changed
- Removed the Unreleased changelog section and version comparison links

## [1.2.4] - 2026-05-05

### Changed
- Track shared Claude project guidance and ignore configuration

## [1.2.3] - 2026-05-05

### Changed
- Updated the Suggested Migrations icon in the README feature board to a lightbulb/check mark

## [1.2.2] - 2026-05-05

### Changed
- Simplified the Suggested Migrations icon in the README feature board

## [1.2.1] - 2026-05-05

### Changed
- Refined README feature board icons for clearer migration-related feature representation

## [1.2.0] - 2026-05-05

### Added
- Cmd+Enter (Ctrl+Enter on Windows/Linux) keyboard shortcut to submit the Create Migration form from the SQL editor

### Changed
- Version input auto-sizes based on digit count (44–92 px range) with pointer cursor; enforces digits-only and caps at 9 digits (up to 999 999 999)
- Version stepper (+/−) buttons now have equal padding and gap on both sides
- SQL editor layout: textarea is now in normal flow (drives container height); the syntax-highlight `<pre>` is positioned absolutely behind it — fixes clicking any row to place the cursor there
- SQL editor auto-grows with content using a persistent mirror div for accurate, equal padding on all sides; no max-height cap — the dialog scrollbar handles long content
- SQL editor internal resize handle removed; resize is no longer possible (no longer needed)
- Autocomplete suggestion dropdown positions itself near the caret — above when near the bottom edge, below otherwise
- Caret color in the SQL editor now matches the rest of the app (white)

### Fixed
- Version number displayed in scientific notation (e.g. `1.3e+40`) for very large inputs — now capped at 9 digits with digit-only enforcement
- `submitLabel` option was injected into `innerHTML` unescaped — now passed through `escapeHtml`
- `project.baseDir` deprecated API replaced with `LocalFileSystem.findFileByPath`

### Performance
- Caret mirror div for suggestion positioning is created once and reused across keystrokes instead of created/destroyed each time

## [1.1.0] - 2026-04-21

### Added
- Expanded test coverage for `MigrationValidator`, `SchemaChangeRiskAnalyzer`, and `SqlParser`

## [1.0.1] - 2026-04-21

### Added
- Risk analysis surfaced in schema change detection and pending migration prompts
- CHANGELOG and `bump-version.sh` script
- GPL-3.0 license file

### Changed
- README refreshed with branded feature board SVG and improved layout

## [1.0.0] - 2026-04-21

### Added
- Timeline view — browse every schema version with change summaries and source file actions
- Schema diff — compare two versions side by side (added, removed, modified tables and columns)
- ER diagram — interactive entity-relationship canvas with zoom and draggable tables
- Migration validation — detect version gaps, duplicates, invalid ALTER targets, and FK inconsistencies
- Pending migration suggestions — detect saved baseline schema changes and prompt to review a draft migration
- Risk analysis — score migrations LOW/MEDIUM/HIGH based on drops, required columns without defaults, and type narrowing
- Migration generator — produce draft SQL from schema differences across PostgreSQL, MySQL, and generic dialects
- Create, edit, and delete migration files without leaving the IDE
- Auto-detection of common migration directory layouts (SQLDelight, Flyway, generic)
- Project-level settings for directories, SQL dialect, and default tab
