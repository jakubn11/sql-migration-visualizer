# SQL Migration Visualizer

<p align="center">
  <img src="src/main/resources/icons/panelIcon.png" alt="SQL Migration Visualizer" width="260">
</p>

<p align="center">
  <strong>See your database history inside IntelliJ IDEA.</strong>
</p>

<p align="center">
  Explore schema evolution, compare versions, validate migrations, and draft the next SQL migration without bouncing between folders and files.
</p>

<p align="center">
  <a href="https://jakubn11.github.io/sql-migration-visualizer/"><strong>🌐 Website &amp; live demo</strong></a>
</p>

<p align="center">
  <img alt="License" src="https://img.shields.io/badge/license-GPLv3-58D1C9?style=flat-square">
  <img alt="Platform" src="https://img.shields.io/badge/intellij-2024.1%2B-6AA6FF?style=flat-square">
  <img alt="Java" src="https://img.shields.io/badge/java-17-6AA6FF?style=flat-square">
  <img alt="Kotlin" src="https://img.shields.io/badge/kotlin-2.1.21-8ABBFF?style=flat-square">
</p>

## What You Get

<p align="center">
  <img src="docs/readme-features.svg" alt="Feature board for SQL Migration Visualizer showing Timeline View, Schema Diff, ER Diagram, Validation, Suggested Migrations, Risk Scoring, Search, Dialect Support, and Create Migration." width="100%">
</p>

## Ideal For

- SQLDelight-based projects
- teams using versioned `.sql` or `.sqm` migrations
- projects with baseline schema files that drift over time
- developers who want migration history to be reviewable instead of tribal knowledge

## Generator Dialects

| Dialect | Notes |
|---------|-------|
| Generic SQL | Lowest-common-denominator output; falls back to table rebuilds for any column modification |
| PostgreSQL | Emits `ALTER COLUMN ... TYPE / SET NOT NULL / SET DEFAULT` for in-place changes |
| MySQL / MariaDB | Emits `MODIFY COLUMN` / `CHANGE COLUMN` for in-place changes and renames |
| SQLite | Wraps complex column changes in the standard 12-step rebuild with `PRAGMA foreign_keys` guards |

A generated migration is a draft to review, not a finished script. The plugin reads a column's name, type, nullability, default, and primary and foreign keys; it does not write back `UNIQUE`, `CHECK`, `COLLATE`, `AUTOINCREMENT` / `AUTO_INCREMENT`, `ON DELETE` / `ON UPDATE` actions or index lines. Wherever the draft defines a table or a column anew (`CREATE TABLE`, a table rebuild, `ADD COLUMN`, MySQL's `MODIFY` / `CHANGE COLUMN`), a `-- WARNING:` comment above the statement lists what the original definition had that the statement leaves out, so it can be added back by hand. A table rebuild also warns that the table's indexes and triggers are dropped with it. When other tables point at the rebuilt one, a PostgreSQL draft drops their foreign keys first and adds them back afterwards, a MySQL draft pauses foreign key checks around the drop, and a generic draft warns about it. Table and column names that are reserved words (`order`, `group`, `user`) are quoted for the chosen dialect.

## Installation

See [INSTALL.md](INSTALL.md) for full instructions.

Download the ZIP from the [latest release](https://github.com/jakubn11/sql-migration-visualizer/releases/latest), or build it from source:
```bash
./gradlew buildPlugin
```
Then install the ZIP via **Settings → Plugins → ⚙ → Install Plugin from Disk**.

## Supported Layouts

The plugin auto-detects common migration and schema locations:

| Directory |
|-----------|
| `src/main/sqldelight` |
| `src/commonMain/sqldelight` |
| `src/androidMain/sqldelight` |
| `src/jvmMain/sqldelight` |
| `src/iosMain/sqldelight` |
| `db/migrations` · `database/migrations` · `migrations` |
| `src/main/resources/db/migration` · `src/main/resources/db/migrations` |
| `src/main/resources/migrations` · `src/main/resources/sql` |
| `src/main/resources/schema` |

Recognised file naming patterns:

| Pattern | Example |
|---------|---------|
| Plain version | `1.sql`, `2.sqm` |
| Version + name | `12_add_users.sql`, `20240115103045_create_users.sql` |
| Flyway | `V3__create_orders.sql` |
| Flyway, dotted version | `V1.1__add_index.sql`, `V1_1__add_index.sql` |
| Flyway, timestamp version | `V202401151030__create_users.sql` |
| golang-migrate | `000002_add_email.up.sql` (the `.down.sql` beside it is skipped) |
| goose | `20240115103045_create_users.sql` with `-- +goose Up` / `-- +goose Down` |
| dbmate | `20240115103045_create_users.sql` with `-- migrate:up` / `-- migrate:down` |

**New Migration** names files with the pattern under **Settings → Tools → SQL Migration Visualizer → Migration file naming pattern**. Left at its default, it follows your latest migration, so a Flyway project gets `V8__add_orders.sql`.

Versions compare part by part, as in Flyway (`1.2` < `1.10` < `2`), and `1.0` is the same version as `1`; migrations sharing a version are ordered by file name. Flyway's repeatable (`R__`), undo (`U1__`) and baseline (`B1__`) scripts and golang-migrate's `.down.sql` scripts are skipped, since they aren't steps of the timeline. In a goose or dbmate file only the up section is applied: everything after the up marker (if any) and before the down marker. Renumbering a golang-migrate `.up.sql` renames its `.down.sql` too, and deleting it from the panel deletes the `.down.sql` with it.

## Usage

Open the **SQL Migrations** panel at the bottom of the IDE. The schema diagram fills the panel and shows the selected migration: tables it added are outlined green, tables it changed amber. **History** floats on the left, newest first. Click a migration to select it, use ↑/↓, or filter to **Risky** or **Issues**. Shift-click a second one (or press Shift+↑/↓) to compare the range in **Diff**. The dock at the bottom opens **Timeline** (on the right, the risk, the tables the selected migration changed with the rest folded below, and its SQL; hover a table or column for its history), **Diff** and **Problems** over the diagram, and holds **Export** and **+** for a new migration. Close a panel with its ×, Esc, or its dock button again: the diagram is left on its own, with zoom in the dock (just above it in a narrow window). It works at any tool window size, down to about 300×220. Docked at the side, the panel shows one view at a time: a bar at the top names the selected migration, its ↑/↓ step through History, and clicking it opens History over the view. The plugin scans your project on open and after every file save. Migrations in a folder the scan skips (under `build/`, a dot-folder, or outside the project) can be added under **Settings → Tools → SQL Migration Visualizer → Additional migration directories**. Their migrations open from the panel like any other; one outside the project is read-only there, so it has no Edit, Delete or Renumber. A folder outside the project is watched like the project itself, so a `git pull` there updates the timeline, and **Refresh** (in the tool window's title bar) reads it from disk. Deleting, renumbering, editing or creating a migration from the panel can be undone with **Edit → Undo** (⌘Z).

**Risk:** every version is scored by the risk analyser. A red or amber dot in History flags a high- or moderate-risk migration, and the selected version's detail opens with the reasons, such as a dropped column or a required column added without a default.

**What the timeline models:** tables, their columns (name, type, nullability, default) and primary and foreign keys. Other schema statements, such as `CREATE INDEX`, `CREATE VIEW`, `CREATE TYPE` and triggers, are listed above a version's tables as not modelled, and stay in its SQL, shown under the tables.

**Theme:** the panel follows the IDE. In a light or dark editor colour scheme it turns light or dark, and with the New UI's Dark or Light theme it also takes the IDE's own panel background, borders, UI font and editor font, so it reads as part of the IDE. A theme whose panel colour would leave the panel's text under WCAG AA contrast (Darcula, classic IntelliJ Light, some custom themes) keeps the plugin's own surfaces; the fonts still follow the IDE.

**Export:** **Export** in the dock offers **Schema as SQL** (the shown version's `CREATE TABLE` statements, as `schema-v<version>.sql`), **Schema as JSON** (every parsed version, as `schema-versions.json`) and **Diagram as image** (every table, as `er-diagram.png`). **Export Schema** in the tool window's title bar offers the first two for the latest version. All of them prompt with a native **Save As** dialog.

**Create Migration dialog:**

| Key | Action |
|-----|--------|
| Cmd+Enter / Ctrl+Enter | Submit the migration (create or save) |
| Tab | Accept the selected SQL autocomplete suggestion |
| ↑ / ↓ | Navigate autocomplete suggestions |
| Esc | Close autocomplete, or close the dialog (with a confirmation if there are unsaved SQL statements) |

## Troubleshooting

| Symptom | Fix |
|---------|-----|
| No migrations appear | Check that your migration directory matches one of the supported layouts, or set it manually in **Settings → Tools → SQL Migration Visualizer**. |
| Problems warns about a missing version | Whole-number versions are expected to be contiguous (timestamp and dotted versions may skip numbers). It is only a warning: open **Problems** to see which numbers are missing. |
| Two migrations have the same version | Open **Validate**, find the **Duplicate migration version** issue, and click **Renumber … to v&lt;N&gt;** on the file that should be bumped (typically the one from your feature branch). |
| ER diagram is empty | Requires at least one parsed schema version with valid `CREATE TABLE` statements. |
| Plugin panel is missing | Open **View → Tool Windows → SQL Migrations** or reopen the project. |
| Panel shows a message about JCEF instead of the timeline | The IDE is running on a Java runtime without JCEF, the embedded browser the panel is drawn with. Run **Help → Find Action → Choose Boot Java Runtime for the IDE**, pick a JetBrains Runtime **with JCEF**, and restart. |
| Every migration's change appears twice (e.g. a column added twice) | The timeline starts from your schema files, but they already include the migrations (as SQLDelight `.sq` files do). Open **Settings → Tools → SQL Migration Visualizer**, click **Reset Cached Baseline**, and answer **From an empty database** when asked where the migration history starts. |
| Changes not reflected | Click **Refresh** in the tool window's title bar or re-save a migration file. |

## Local Development

Requirements: JDK 17 · IntelliJ Platform `2024.1`

```bash
./gradlew test          # run unit tests
./gradlew runIde        # launch sandbox IDE with plugin loaded
./gradlew buildPlugin   # produce distributable ZIP
./gradlew verifyPlugin  # binary compatibility check against every released IDE from build 241 on
```

## License

Licensed under the GNU General Public License v3.0.
See [LICENSE](LICENSE).
