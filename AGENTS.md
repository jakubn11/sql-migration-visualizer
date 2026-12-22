# SQL Migration Visualizer — Agent Context

IntelliJ IDEA plugin (Kotlin 2.1.21, Java 17) that visualizes SQL migration history as an interactive timeline. Uses JCEF for a vanilla-JS web UI embedded in the IDE.

## Build & Test

```bash
./gradlew test          # run all unit tests
./gradlew runIde        # launch IDE sandbox with plugin
./gradlew buildPlugin   # produce distributable ZIP
./gradlew verifyPlugin  # binary compatibility check against every released IDE from build 241 on
```

There is no CI — don't add GitHub workflows. Run `test`, `buildPlugin` and `verifyPlugin` locally before a release — they are the gate.

Tests use Kotlin Test (JUnit Platform). They are pure unit tests — no IDE runtime needed — except `MigrationFileActionsTest`, a `BasePlatformTestCase` (JUnit 3, run by the vintage engine), since renaming, deleting and undoing need the IDE's file system and undo manager. Write new tests as plain unit tests unless they need the same.

Typical test shape — no base class, inline factory helpers, backtick names:

```kotlin
class FooTest {
    private val subject = FooClass()

    @Test
    fun `descriptive name in backticks`() {
        val result = subject.method(input)
        assertEquals(expected, result)
    }
}
```

Assertions: `assertEquals`, `assertTrue`, `assertNotNull`, `assertContains` from `kotlin.test`.

## Manual Testing

Run `./gradlew test` first, then `./gradlew runIde`. The full steps are in [docs/manual-testing.md](docs/manual-testing.md):

- **1–5** panel and History: version detail, edit and delete, hiding History and window sizes, search
- **6–9** Diff (History ranges), generated migrations, ER diagram zoom and pan, exports
- **10–13** Create Migration dialog and SQL editor, editing, pending migrations
- **14–15** validation issues and renumbering duplicates
- **16–19** settings, light and dark theme, JCEF disposal and fallback, responsive breakpoints

## Package Map

The package-by-package map — in [docs/implementation-notes.md](docs/implementation-notes.md) (*Package Map*).

## Web Frontend

`src/main/resources/web/` — vanilla JS, no framework:

| File | Purpose |
|------|---------|
| `index.html` | App shell markup — panels, toolbars, modals. `{{placeholder}}` tokens are substituted by `VisualizerPanel.buildFullHtml()` |
| `app.js` | Main controller, tab routing, validation display |
| `timeline.js` | Interactive version timeline |
| `schema-diff.js` | Side-by-side version comparison |
| `er-diagram.js` | ER diagram — click-drag to pan, zoom via +/-/fit buttons |
| `create-migration.js` | Create/edit migration modal |
| `search.js` | Full-text search across schema |
| `sql-highlight.js` | Syntax highlighting |
| `export.js` | Export functionality |
| `styles.css` | All styling |

## Key Data Flow

1. `MigrationScanner` finds `.sql`/`.sqm` files matching versioned patterns
2. `SqlParser` applies DDL statements sequentially → `List<SchemaVersion>`. An `ALTER TABLE` is first cut into its comma-separated actions (quote- and bracket-aware) and each is applied as `ALTER TABLE <table> <action>`, which is also what removes Postgres' `IF EXISTS` from the table position — so every ALTER pattern only ever sees one action
3. Each `SchemaVersion` holds `Map<String, TableSchema>` + `ChangesSummary` + `MigrationRisk`
4. `JcefBridge` serializes to JSON and passes to JS frontend via JCEF
5. JS renders timeline/diff/ER views; user actions call back into Kotlin via `JcefBridge`

## Migration File Patterns Recognised

The migration file patterns each tool's parser recognises — in [docs/implementation-notes.md](docs/implementation-notes.md) (*Migration File Patterns Recognised*).

- Versions are `MigrationVersion`, never `Int`, and serialise as a JSON **string** (a 14-digit timestamp would round in JavaScript). The web UI compares them with `window.MigrationVersions` (top of `app.js`), which mirrors the Kotlin rules — change both together.

## Model Highlights

The model classes and their fields — in [docs/implementation-notes.md](docs/implementation-notes.md) (*Model Highlights*).

## Risk Analyser Rules

HIGH: table drop, column drop, required column added without default, type narrowing
MEDIUM: NULL tightening, type change (non-narrowing), PK/FK changes, table or column rename

A rename is only a rename when `SchemaRenames` says so — `SqlParser` records it from the migration's own `RENAME` / `CHANGE` statements, `MigrationGenerator.detectRenames` from the renames its draft performs. Without it the old name reads as dropped (HIGH). The data survives a rename; what breaks is whatever still uses the old name.

## Validator Issue Codes

Every validator issue code and what triggers it — in [docs/implementation-notes.md](docs/implementation-notes.md) (*Validator Issue Codes*).

## Plugin Entry Points (`plugin.xml`)

- Tool window: "SQL Migrations" (bottom panel)
- Post-startup activity: schema change detection
- Settings: project-level under Tools > SQL Migration Visualizer
- Notification group: "SQL Migration Visualizer"
- Plugin logo: `META-INF/pluginIcon.svg`, 40×40, the brand logo embedded as a 160px PNG data URI (there is no vector source). The IDE's Plugins list and JetBrains Marketplace read only `pluginIcon.svg` / `pluginIcon_dark.svg`; a `pluginIcon.png` is ignored, which is why 1.5.0–1.5.5 showed the default icon

## VisualizerSettings Fields

Every settings field, its type and default — in [docs/implementation-notes.md](docs/implementation-notes.md) (*VisualizerSettings Fields*).

## JcefBridge Communication

**Kotlin → JS** (push methods):
- `pushSchemaData(versions)` → `window.__onSchemaData`
- `pushValidationData(result)` → `window.__onValidationData`
- `pushSettings(state)` → `window.__onSettingsChanged`
- `pushPendingMigrationSuggestion(suggestion)` → `window.__onPendingMigrationData`
- `pushTheme(appearance)` — `data-theme` plus the IDE's panel colours and fonts as CSS custom properties on `<html>` (`IdeAppearance.cssVariables()`; the surfaces are adopted only when every brand text colour keeps 4.5:1 on them), `pushMigrationDirectory()`

**JS → Kotlin** (query handlers, all registered as `window.__bridge.*`):
`openFile`, `requestRefresh`, `generateMigration`, `saveMigration`, `saveFile`, `createMigration`, `browseDirectory`, `deleteMigration`, `renumberMigration`, `saveErLayout`, `dismissPendingMigration`, `openRelatedSchemaSource`, `saveDiffSelection`

**Adding a new JS → Kotlin call** requires changes in three places:

1. Declare a `JBCefJSQuery` field at the top of `JcefBridge`:
   ```kotlin
   private val myActionQuery = JBCefJSQuery.create(browser)
   ```
2. Register its handler in `setupQueryHandlers()`:
   ```kotlin
   myActionQuery.addHandler { payload ->
       JBCefJSQuery.Response("ok")
   }
   ```
3. Expose it to JS in `buildBridgeFunctions()`:
   ```kotlin
   val myActionJs = myActionQuery.inject("json")
   // inside the return """ ... """ block:
   // myAction: function(json) { $myActionJs },
   ```

## Threading Rules

- **File writes** must run inside `invokeLater { WriteCommandAction.runWriteCommandAction(project) { … } }` — never call VirtualFile write methods directly from JCEF callbacks. The panel's actions on project files (create, save, delete, renumber) go through `JcefBridge.undoableCommand`, a named command with global undo, and write content through the document (`writeUtf8FileUndoably`), so ⌘Z takes them back. A plain `WriteAction` records nothing to undo. They run through `JcefBridge.runFileAction`, which calls the page's success or failure callback once the write has ended; the query's own response only means it was queued.
- **File reads** use `ReadAction.nonBlocking { … }.finishOnUiThread(ModalityState.any()).expireWith(this)` — `ModalityState.defaultModalityState()` deadlocks when a dialog is open.
- **`getSnapshotUnderReadAction()`** must be called from within `ApplicationManager.getApplication().runReadAction(ThrowableComputable { … })` or a `ReadAction.nonBlocking` block — not from the EDT directly. Don't use `ReadAction.compute` or Kotlin's `runReadAction`: both are deprecated on 263, and `computeBlocking`, their replacement, doesn't exist on 241.
- **Opening files** uses `OpenFileDescriptor(project, file).navigate(true)`. Every non-suspend `FileEditorManager.openFile` is deprecated on 263, and the suspend replacement doesn't exist on 241.
- **Async services** (`SchemaChangePromptService`, `VisualizerPanel` alarm) run on `POOLED_THREAD`; always guard callbacks with `if (project.isDisposed) return`.
- **Do not nest** `WriteCommandAction` inside another write action.

## Security

### Rules — always follow these

- **Never inject unescaped user or plugin-supplied strings into `innerHTML`** — always pass through `escapeHtml()` first. Use `textContent` for plain text.
- **Never use `eval`, `new Function(string)`, or `setTimeout(string)`.** All JS is static and bundled; no dynamic execution.
- **Never trust JS → Kotlin payloads without parsing.** All `window.__bridge.*` handlers receive raw strings; parse as JSON and validate fields before use.
- **Never write sensitive project data outside the project VFS.** The bridge only passes schema structure and file paths — nothing user-credential-related.
- **Validate all file paths received from JS** — check the path is within the project before any file operation. The one exception is `openFile`, which only reads: it also takes a file inside a configured *Additional migration directory* (`MigrationScanner.isOpenable`, canonicalised). Writes stay inside the project.

### Checks — run mentally before every commit

The pre-commit security checks (each restates a rule above) — in [docs/implementation-notes.md](docs/implementation-notes.md) (*Checks — run mentally before every commit*).

### Existing security measures (do not remove or weaken)

- `escapeHtml()` in `create-migration.js` — used on all user-supplied strings before `innerHTML` assignment
- All JS→Kotlin payloads parsed as JSON in `JcefBridge` handlers before field access
- File write operations wrapped in `WriteCommandAction.runWriteCommandAction` — prevents concurrent write corruption
- `if (project.isDisposed) return` guards on all async callbacks — prevents use-after-free on project close

## UI Design System

All web UI lives in `src/main/resources/web/styles.css`. Follow the existing design language when adding new components.

### CSS Variables (key tokens)

The key CSS tokens and their values — in [docs/implementation-notes.md](docs/implementation-notes.md) (*CSS Variables (key tokens)*).

### Rules

- **No inline styles on new components** — use CSS classes and variables only.
- **No JS framework** — all UI is vanilla JS with DOM manipulation.
- **Pills / chips / tags / badges** (status pills, version chips, change chips, risk badges, etc.) must use `display: inline-flex; align-items: center; justify-content: center; line-height: 1`. Plain `<span>` with `padding` + `min-height` leaves text baseline-aligned and looks off-center, especially when `letter-spacing` or `text-transform: uppercase` is in play. Always centered on both axes.
- **Use status colors consistently**: `--color-success` for added/created, `--color-error` for removed/dropped, `--color-warning` for modified/at-risk, `--accent-primary` for informational/baseline. Don't introduce new green/red/yellow tokens — extend the existing ones via `color-mix(in srgb, … X%, transparent)` for tints.
- **Never put `color: white` on a `--color-*` status background.** In dark theme those tokens are light pastels meant for *foreground* use, so white on them lands around 1.6–2.0:1. Use `var(--text-inverse)` — it flips to near-black in dark theme and white in light theme, keeping both above the WCAG AA 4.5:1 floor. Text on `--accent-primary` or `--accent-gradient` fills (`.btn-primary`, the selected timeline dot) uses `var(--on-accent)`: the dark theme's accent is light (white on it is about 2:1). Literal white is only correct on genuinely dark fills like the `.btn-danger` gradient.
- **Canvas (ER diagram) draw order**: stroke a shape's border *last*. A canvas stroke straddles its path, so any fill painted afterwards (e.g. the table header) covers the inner half and the border silently renders at half width there.
- **Hide zero-count summary chips** instead of showing `0 errors · 0 warnings · 0 info` rows — render only non-zero pills. If everything's zero, skip the summary container entirely.
- **Status badges**: `.added` (green) and `.baseline` (blue) are semantically distinct — don't reuse `--color-success` for both.
- **Modal sizing**: `.modal-body` is `flex: 0 1 auto` so dialogs shrink to content; the body can scroll when it would exceed the modal's `max-height: 80vh`. Don't restore `flex: 1` — short dialogs (e.g. Review Pending Migration with a short snippet) will end up with a tall empty area below the content.
- **SQL editor**: textarea is in normal flow (drives height); syntax-highlight `<pre>` is `position: absolute; inset: 0` behind it. Mirror divs (`_heightMirror`, `_caretMirror`) are persistent, created once on first use. The autosize routine must run *after* `display: flex` is applied to the modal — measuring while the textarea is hidden produces `offsetWidth = 0` and an inflated height.
- **Modal forms**: use `form-group` / `form-label` / `form-input` classes. Version inputs use `version-input-group` + `version-stepper` layout. The Name field is hidden in edit mode (the filename can't be changed there).
- **Dialogs open and close through `AppUi.openDialog(id, { focus, onEscape })` / `AppUi.closeDialog(id)`**, never by setting `display`. They keep Tab inside the topmost dialog, send it Escape and hand focus back on close; the `.modal-content` needs `role`, `aria-modal`, `aria-labelledby` and `tabindex="-1"`. A destructive confirmation focuses Cancel.
- **Modal close paths** route through `requestClose()` (Create Migration) for dirty-state confirmation; only the success callbacks (`__onMigrationCreated`, `__onMigrationSaved`) call `closeModal()` directly. The autocomplete's `Escape` and `Tab` handler `preventDefault`s, and the dialog handler skips if `event.defaultPrevented`, so closing autocomplete doesn't also close the dialog.
- **Controls are IDE-sized**: `--control-height` 28px, `--control-height-sm` 24px, `--control-radius` 6px, like IntelliJ's New UI. No hover lift (`translateY`) on buttons; hover changes background and border only.
- **Layout is floating panels over the diagram.** `#panel-er-diagram` (`.stage`) is the ER canvas under everything and always shows the selected version (`renderStage()` in `app.js`); `#history` (left), the active `.panel` (`.inspector` on the right for Timeline and Problems, `.diff-sheet` for Diff) and `#dock` (panel buttons, zoom, Export, New) are `.float-panel` cards on top. `updateStageInsets()` tells `ERDiagramModule.setInsets` what the panels cover so Fit centres tables in the open space; call it after changing a panel's size. There is no Diagram tab: the dock's buttons are toggles (`aria-pressed`) that open their panel, and ×, Esc or the open panel's button again close it (`closePanel()`), leaving mode `er-diagram` (`NO_PANEL`), where zoom shows in the dock (just above it at `compact-width`). The stage and the exports work from the schema object (`stageSchema()`), never its version alone: two files can share a version. Every panel's header ends in a `[data-close-panel]` ×. `TimelineModule.render` draws History in every view; History's Shift-click range drives Diff through `AppActions.showRange`. Sizes are the `--history-width`, `--inspector-width`, `--dock-height` and `--panel-gap` tokens, which the responsive classes override. The panel's own actions (New Migration, Refresh, Export Schema, Settings) are also the tool window's title actions (`MigrationVisualizerToolWindowFactory`, ids in `plugin.xml`); the ones that run JS go through `JcefBridge.runPanelAction` → `AppActions.runHostAction`, which only runs names listed in `HOST_ACTIONS`. Don't add a header row back to `index.html`; new view-level actions go in the dock or the panel they belong to.
- **Secondary actions stay quiet.** Per-row buttons (a table card's **History** / **Open SQL**, a column's **Lineage**, the diff's `.diff-source-btn`) carry `.card-action` or `.diff-source-btn` and show only on `:hover` / `:focus-within`; the inspector's Edit and Delete are icon buttons beside the title. The Timeline inspector lists the changed tables and folds the rest under a `.fold`, as Diff does with unchanged columns and Problems with an issue's guidance; the pending card is one row (summary, **Review**, ×). Don't bring back always-visible per-row buttons, status pills that repeat a colour mark, or a second filter for the same list.
- **One type and shape scale.** Panel and dialog titles are 14px/600 `--text-primary`; labels (`.form-label`, `.issue-guidance-label`) are 11px/600 sentence case; readable text is never under 11px. Notice cards (Problems summary, `.version-risk`, pending card) use `--radius-lg`; menu items `--radius-md`; fields (`.form-input`, stepper, Diff pickers) look like `.search-input`: flat `--bg-secondary`, `--control-radius`, no shadow. Every close × is an `.icon-btn`. Per-row actions overlay the row's end (`.card-actions`, `.diff-actions`) instead of reserving width.
- **Buttons** must use the `.btn` base class plus a variant (`.btn-primary` for the single primary action per surface, `.btn-ghost` for secondary actions, `.btn-danger` for destructive). Don't add one-off button styles like `#some-id { color: var(--accent-primary) }` — every button on a row should look like a member of the same family.
- **Toasts** (`AppUi.showToast`) sit above the dock on a solid background. Success and info leave by themselves; an error stays until closed, so use it only for something that failed.
- **Disabled buttons** rely on the global `.btn:disabled` / `.btn[disabled]` rule (opacity 0.55 + saturation drop + `pointer-events: none`). Use this for in-flight async actions; the existing renderer typically replaces the button anyway, so don't manually re-enable.
- **ER diagram**: zoom is button-only (`+`, `−`, Fit). Click-drag the canvas to pan. Table dragging and wheel zoom are intentionally disabled. Relationship lines are routed once per render through the gaps between tables (`findPath`), so none passes behind a table it doesn't belong to. The `#panel-er-diagram` panel has `overflow: hidden` so the canvas (sized from its own `getBoundingClientRect`) can't trigger panel scrollbars.
- **Surfaces come from the IDE when they can.** `--bg-*`, `--border-*`, `--text-muted`, `--accent-primary(-hover)` and the fonts (`--ide-font-sans`, `--ide-font-mono`) may be overridden inline on `<html>` by `pushTheme`. Never paint a surface with a literal colour — derive it from those tokens — or it ignores both the light theme and the IDE's colours. A canvas reads them with `getComputedStyle`.
- **Responsive breakpoints** are handled via `#app.compact-width` (≤860px), `#app.very-compact` (≤620px), `#app.short-height` (≤780px), `#app.ultra-compact` (≤460px), `#app.very-short` (≤620px height) and `#app.ultra-short` (≤340px height). All are class toggles set by `updateResponsiveLayout()` in `app.js`. At `single-pane` (≤620px wide, a side-docked tool window) only one panel shows at a time: `#version-bar` names the selected migration and steps through History (`stepVersion`), History opens over the view as a drawer (`#app.history-open`, `setHistoryDrawerOpen`) and closes when a migration is picked, and the view takes the rest. `inspector-fill` (`updateInspectorFill()`) widens the inspector over the diagram when the gap beside it would be under 320px. `ultra-short` turns the pending card into one line and fits History's head into two rows.

## Platform Target

`platformType = IC` (IntelliJ IDEA Community), `platformVersion = 2024.1`. Avoid IntelliJ APIs added after 2024.1 — check compatibility before using newer platform classes.

The plugin ZIP ships no Kotlin stdlib: the Gradle plugin leaves out what the platform bundles, so on 2024.1 the code runs on that IDE's Kotlin 1.9.22 stdlib even though it compiles with 2.1.21. Avoid stdlib APIs added after 1.9.

Builds with Gradle 9.9.3 and IntelliJ Platform Gradle Plugin 2.20.1. Gradle prints two deprecation warnings that aren't this repo's: `Configuration.setVisible` (removed in Gradle 11) from the Kotlin Gradle plugin 2.1.21, and `Task.getAnt()` (removed in Gradle 10) from the IntelliJ Platform Gradle Plugin's `instrumentCode` task. Both clear when those plugins move off the APIs.

## Code Style

- Use kotlinx-serialization for all models.
- No comments unless the why is non-obvious.
- Prefer editing existing files over creating new ones.

## Do Not

- Add a JS framework to the web frontend — stay vanilla JS.
- Edit `build/*/plugin.xml` — it is generated; the source is `src/main/resources/META-INF/plugin.xml`.
- Put app-shell markup back into `VisualizerPanel.kt` — it lives in `web/index.html`. The Kotlin side only substitutes `{{placeholder}}` tokens (one per inlined resource) in a single pass, so injected CSS/JS is never rescanned for placeholders.
- Call IntelliJ file/VFS APIs from a background thread without a `ReadAction` or `WriteAction` wrapper.
- Escape JS string literals with JSON encoding — manually escape `\`, `'`, `\n`, `\r` before injecting into single-quoted JS strings (see `JcefBridge`).
- Use `project.baseDir` (deprecated) — use `project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it) }`.

## Documentation

- Update `CHANGELOG.md` for every commit — add an entry under `## [Unreleased]`.
- Update `README.md` when a change is user-facing: new features, changed behaviour, new keyboard shortcuts, new supported file patterns.
- Update `INSTALL.md` when installation steps, requirements, or supported IntelliJ versions change.
- Internal refactors and non-visible bug fixes do not require README or INSTALL updates.

Do not add `Co-Authored-By:` trailers to git commits.

## Before Every Commit

1. **Update `CHANGELOG.md`** — add an entry under `## [Unreleased]` with a short summary of what changed.
2. **Leave `pluginVersion` alone.** It changes only in the `Release x.y.z` commit, which bumps it in `gradle.properties` and turns `[Unreleased]` into `## [x.y.z] - <date>`, leaving an empty `[Unreleased]` above it. `./bump-version.sh x.y.z` makes that commit: it refuses on a dirty tree or an empty `[Unreleased]`, runs `test`, `buildPlugin` and `verifyPlugin`, commits, creates the annotated tag `vx.y.z`, and stops — it prints the push and `gh release create` commands and runs neither. Pick the number by what has landed since the last release:

   | Change | Bump | Example |
   |--------|------|---------|
   | New user-facing feature | **minor** `x.+1.0` | `1.1.x → 1.2.0` |
   | Bug fix, style tweak, refactor | **patch** `x.x.+1` | `1.1.x → 1.1.x+1` |
   | Breaking change or major rewrite | **major** `+1.0.0` | `1.x.x → 2.0.0` |

3. **Update `README.md`** if the change is user-facing.

4. **Suggest a GitHub Release** after every commit if any of the following apply — say "this looks like a good point to publish a GitHub Release":
   - A security fix was made
   - A user-facing feature was added
   - A bug affecting core functionality was fixed (timeline not loading, migrations not creating, validation not running)

   Do NOT suggest a release for: docs-only changes, internal refactors, style tweaks the user won't notice.

**Commit when a task is finished** and the checks above pass — one commit per finished task, in this repo's commit-message style. **Push only when the user asks.**
