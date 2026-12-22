/**
 * SQL Migration Visualizer — Timeline Module
 *
 * Renders the History list (newest first, risk and problems marked, keyboard
 * and range selection) and the selected migration's detail.
 */
(function() {
    'use strict';

    const MAX_RISK_ITEMS = 3;

    // A version's own risk; the baseline and old payloads have none and read as LOW.
    function riskLevelOf(version) {
        const level = version && version.risk && version.risk.level ? String(version.risk.level).toUpperCase() : 'LOW';
        return level === 'HIGH' || level === 'MEDIUM' ? level : 'LOW';
    }

    function riskTitle(risk) {
        const level = risk && risk.level ? String(risk.level).toUpperCase() : 'LOW';
        const label = level === 'HIGH' ? 'High risk' : 'Moderate risk';
        return risk && risk.headline ? label + ': ' + risk.headline : label;
    }

    // A composite key lives only in table.primaryKey; its columns don't carry isPrimaryKey.
    function isPrimaryKeyColumn(table, col) {
        if (col.isPrimaryKey) return true;
        return !!(table && table.primaryKey && table.primaryKey.indexOf(col.name) !== -1);
    }

    function getDisplayVersions(state) {
        const versions = state.schemaVersions || [];
        const showBaseline = !state.settings || state.settings.showBaselineInTimeline !== false;
        return showBaseline ? versions : versions.filter(function(v) { return v.migrationFile != null; });
    }

    // The migration's own name, without the version prefix and extension; the version is shown next to it.
    function displayName(version) {
        if (!version.migrationFile) return 'Baseline schema';
        const fileName = version.migrationFile.fileName || '';
        const baseName = fileName.replace(/\.[^.]+$/, '');
        const stripped = baseName.replace(/^(?:[A-Za-z]?\d+(?:[._]\d+)*__|[A-Za-z]?\d+(?:[._]\d+)*[_-])/, '');
        return stripped || baseName;
    }

    function versionLabel(version) {
        const versionStr = String(version.version);
        if (!version.migrationFile) return 'baseline';
        if (window.MigrationVersions && window.MigrationVersions.isTimestampLike(versionStr)) {
            return versionStr.slice(0, 4) + '-' + versionStr.slice(4, 6) + '-' + versionStr.slice(6, 8) + ' ' + versionStr.slice(8, 10) + ':' + versionStr.slice(10, 12);
        }
        return 'V' + versionStr;
    }

    function changeSummaryText(version) {
        const c = version.changesSummary;
        if (!c) return '';
        const plural = function(n, noun) { return n + ' ' + noun + (n === 1 ? '' : 's'); };
        const bits = [];
        if (c.tablesAdded && c.tablesAdded.length) bits.push('+' + plural(c.tablesAdded.length, 'table'));
        if (c.tablesRemoved && c.tablesRemoved.length) bits.push('\u2212' + plural(c.tablesRemoved.length, 'table'));
        let columnsAdded = 0;
        Object.keys(c.columnsAdded || {}).forEach(function(t) {
            if (!(c.tablesAdded || []).includes(t)) columnsAdded += c.columnsAdded[t].length;
        });
        let columnsRemoved = 0;
        Object.keys(c.columnsRemoved || {}).forEach(function(t) { columnsRemoved += c.columnsRemoved[t].length; });
        if (columnsAdded) bits.push('+' + plural(columnsAdded, 'col'));
        if (columnsRemoved) bits.push('\u2212' + plural(columnsRemoved, 'col'));
        if (bits.length === 0 && c.tablesModified && c.tablesModified.length) bits.push('~' + plural(c.tablesModified.length, 'table'));
        if (bits.length === 0 && c.unmodeledStatements && c.unmodeledStatements.length) bits.push(plural(c.unmodeledStatements.length, 'other statement'));
        return bits.join(' ');
    }

    function collectIssuesByVersion(validationResult) {
        const byVersion = {};
        const issues = validationResult && Array.isArray(validationResult.issues) ? validationResult.issues : [];
        issues.forEach(function(issue) {
            if (issue.version == null) return;
            const key = String(issue.version);
            const severity = String(issue.severity || '').toUpperCase() === 'ERROR' ? 'error' : 'warning';
            const entry = byVersion[key] || { severity: 'warning', count: 0, title: '' };
            entry.count += 1;
            if (severity === 'error') entry.severity = 'error';
            entry.title = entry.count === 1 ? (issue.message || 'Problem') : entry.count + ' problems';
            byVersion[key] = entry;
        });
        return byVersion;
    }

    function versionBefore(state, version) {
        const versions = state.schemaVersions || [];
        for (let i = 0; i < versions.length; i++) {
            if (window.MigrationVersions.equals(versions[i].version, version.version)) {
                return i > 0 ? versions[i - 1].version : versions[i].version;
            }
        }
        return version.version;
    }

    function currentDiffRange(state) {
        const fromSelect = document.getElementById('diff-from');
        const toSelect = document.getElementById('diff-to');
        if (!fromSelect || !toSelect || !fromSelect.value || !toSelect.value) return null;
        return { from: fromSelect.value, to: toSelect.value };
    }

    function isInRange(version, range) {
        const mv = window.MigrationVersions;
        let lo = range.from;
        let hi = range.to;
        if (mv.compare(lo, hi) > 0) { const t = lo; lo = hi; hi = t; }
        return mv.compare(version.version, lo) > 0 && mv.compare(version.version, hi) <= 0;
    }

    const TimelineModule = {
        displayName: displayName,
        versionLabel: versionLabel,

        render: function(state) {
            const versions = state.schemaVersions;
            const track = document.getElementById('timeline-track');
            const empty = document.getElementById('timeline-empty');
            const detail = document.getElementById('schema-detail');
            const appRoot = document.getElementById('app');
            const filterEmpty = document.getElementById('history-filter-empty');
            const migrationVersions = versions ? versions.filter(function(v) { return v.migrationFile != null; }) : [];
            const displayVersions = getDisplayVersions(state);

            this.hidePreview(document.getElementById('timeline-hover-preview'));

            if (!versions || versions.length === 0 || migrationVersions.length === 0 || displayVersions.length === 0) {
                appRoot.classList.add('is-empty');
                track.style.display = 'none';
                track.innerHTML = '';
                if (filterEmpty) filterEmpty.hidden = true;
                empty.style.display = 'flex';
                detail.style.display = 'none';
                return;
            }

            appRoot.classList.remove('is-empty');
            empty.style.display = 'none';
            track.style.display = 'flex';
            detail.style.display = 'flex';

            if (state.selectedVersion < 0 || state.selectedVersion >= displayVersions.length) {
                state.selectedVersion = displayVersions.length - 1;
            }

            const filter = state.ui && state.ui.historyFilter ? state.ui.historyFilter : 'all';
            const issuesByVersion = collectIssuesByVersion(state.validationResult);
            const range = state.activeTab === 'diff' ? currentDiffRange(state) : null;
            const self = this;

            track.innerHTML = '';
            track.setAttribute('aria-multiselectable', range ? 'true' : 'false');
            let shown = 0;
            for (let index = displayVersions.length - 1; index >= 0; index--) {
                const version = displayVersions[index];
                const riskLevel = riskLevelOf(version);
                const issues = issuesByVersion[String(version.version)] || null;
                if (filter === 'risky' && riskLevel === 'LOW') continue;
                if (filter === 'issues' && !issues) continue;
                shown += 1;

                const inRange = range ? isInRange(version, range) : false;
                const selected = range ? inRange : index === state.selectedVersion;
                const row = document.createElement('li');
                row.className = 'history-row risk-' + riskLevel.toLowerCase() +
                    (selected ? ' selected' : '') +
                    (index === state.selectedVersion ? ' current' : '');
                row.id = 'history-row-' + index;
                row.dataset.index = index;
                row.setAttribute('role', 'option');
                row.setAttribute('aria-selected', selected ? 'true' : 'false');

                const issueMark = issues
                    ? `<span class="history-issue history-issue-${issues.severity}" title="${escapeHtml(issues.title)}" aria-label="${escapeHtml(issues.title)}">${issues.severity === 'error' ? '\u2715' : '!'}</span>`
                    : '';
                row.title = (version.migrationFile ? version.migrationFile.fileName : 'Baseline') +
                    (riskLevel !== 'LOW' ? ' \u00b7 ' + riskTitle(version.risk) : '');
                row.innerHTML = `
                    <span class="history-dot" aria-hidden="true"></span>
                    <span class="history-copy">
                        <span class="history-name">${escapeHtml(displayName(version))}</span>
                        <span class="history-meta">${escapeHtml(versionLabel(version))}${changeSummaryText(version) ? ' \u00b7 ' + escapeHtml(changeSummaryText(version)) : ''}</span>
                    </span>
                    ${riskLevel !== 'LOW' ? `<span class="visually-hidden">${escapeHtml(riskTitle(version.risk))}</span>` : ''}
                    ${issueMark}
                `;
                row.addEventListener('click', function(event) {
                    self.select(state, index, event.shiftKey);
                });
                track.appendChild(row);
            }
            if (filterEmpty) filterEmpty.hidden = shown > 0;
            track.setAttribute('aria-activedescendant', 'history-row-' + state.selectedVersion);
            this.bindKeyboard(state);

            this.renderDetail(displayVersions[state.selectedVersion], state);

            const current = track.querySelector('.history-row.current');
            if (current && current.scrollIntoViewIfNeeded) {
                current.scrollIntoViewIfNeeded(false);
            } else if (current) {
                current.scrollIntoView({ block: 'nearest' });
            }
        },

        // A plain click picks one migration. In the diff view it also starts a range there;
        // Shift extends the range from that anchor, and from the timeline it opens the diff.
        select: function(state, index, extend) {
            const displayVersions = getDisplayVersions(state);
            if (index < 0 || index >= displayVersions.length) return;
            const ui = state.ui || (state.ui = {});
            ui.erFocusTable = null;
            ui.timelineFocus = null;
            if (extend) {
                const anchor = typeof ui.historyAnchor === 'number' ? ui.historyAnchor : state.selectedVersion;
                state.selectedVersion = index;
                const lo = Math.min(anchor, index);
                const hi = Math.max(anchor, index);
                if (window.AppActions && window.AppActions.showRange) {
                    window.AppActions.showRange(versionBefore(state, displayVersions[lo]), displayVersions[hi].version);
                }
                return;
            }
            ui.historyAnchor = index;
            state.selectedVersion = index;
            if (state.activeTab === 'diff' && window.AppActions && window.AppActions.showRange) {
                window.AppActions.showRange(versionBefore(state, displayVersions[index]), displayVersions[index].version);
                return;
            }
            if (window.AppActions && window.AppActions.selectionChanged) {
                window.AppActions.selectionChanged();
            } else {
                this.render(state);
            }
        },

        bindKeyboard: function(state) {
            const track = document.getElementById('timeline-track');
            if (!track || track.__keyboardBound) return;
            track.__keyboardBound = true;
            const self = this;
            track.addEventListener('keydown', function(event) {
                const rows = Array.prototype.slice.call(track.querySelectorAll('.history-row'));
                if (rows.length === 0) return;
                const currentRow = track.querySelector('.history-row.current') || rows[0];
                let position = rows.indexOf(currentRow);
                if (event.key === 'ArrowDown') position = Math.min(rows.length - 1, position + 1);
                else if (event.key === 'ArrowUp') position = Math.max(0, position - 1);
                else if (event.key === 'Home') position = 0;
                else if (event.key === 'End') position = rows.length - 1;
                else return;
                event.preventDefault();
                const liveState = window.AppHelpers ? window.AppHelpers.getState() : state;
                self.select(liveState, Number(rows[position].dataset.index), event.shiftKey);
                track.focus();
            });
        },

        renderRisk: function(version) {
            const container = document.getElementById('schema-detail-risk');
            if (!container) return;
            const level = riskLevelOf(version);
            if (level === 'LOW') {
                container.hidden = true;
                container.innerHTML = '';
                return;
            }
            const risk = version.risk;
            const items = Array.isArray(risk.items) ? risk.items : [];
            const shown = items.slice(0, MAX_RISK_ITEMS);
            const more = items.length - shown.length;
            container.className = 'version-risk version-risk-' + level.toLowerCase();
            container.innerHTML = `
                <span class="risk-badge risk-badge-${level.toLowerCase()}">${level === 'HIGH' ? 'High risk' : 'Moderate risk'}</span>
                <div class="version-risk-copy">
                    <strong class="version-risk-headline">${escapeHtml(risk.headline || '')}</strong>
                    ${shown.length > 0 ? `<ul class="version-risk-items">${shown.map(function(item) {
                        return '<li><span class="version-risk-item-title">' + escapeHtml(item.title) + '</span> ' + escapeHtml(item.detail) + '</li>';
                    }).join('')}${more > 0 ? '<li class="version-risk-more">and ' + more + ' more</li>' : ''}</ul>` : ''}
                </div>
            `;
            container.hidden = false;
        },

        hidePreview: function(previewEl) {
            if (!previewEl) return;
            previewEl.style.display = 'none';
            previewEl.innerHTML = '';
        },

        renderDetail: function(version, state) {
            if (!version) return;

            const title = document.getElementById('schema-detail-title');
            const subtitle = document.getElementById('schema-detail-subtitle');
            const body = document.getElementById('schema-tables-grid');
            const gotoBtn = document.getElementById('btn-goto-source');
            const deleteBtn = document.getElementById('btn-delete-migration');
            const historyPanel = document.getElementById('table-history-panel');
            const focus = state && state.ui ? state.ui.timelineFocus : null;
            const focusedTableName = focus && focus.tableName ? focus.tableName : null;
            const tableExistsAnywhere = focusedTableName
                ? this.tableExistsInAnyVersion(focusedTableName, state.schemaVersions)
                : false;
            let hasVisibleHistoryPanel = false;

            title.textContent = displayName(version);
            title.title = version.migrationFile ? version.migrationFile.fileName : '';
            this.renderRisk(version);

            // A migration from an Additional directory outside the project is shown and opened,
            // never written: Edit and Delete would only fail.
            if (version.migrationFile && version.migrationFile.editable !== false) {
                gotoBtn.style.display = 'inline-flex';
                gotoBtn.onclick = function() {
                    if (!window.AppActions || !window.AppActions.openMigrationComposer) return;
                    var filePath = version.migrationFile.filePath || '';
                    var fileName = version.migrationFile.fileName || '';
                    var directory = filePath.indexOf('/') >= 0 ? filePath.substring(0, filePath.lastIndexOf('/')) : '';
                    var baseName = fileName.replace(/\.[^.]+$/, '');
                    var derivedName = baseName.replace(/^(?:[Vv]\d+(?:[._]\d+)*__|[Vv]?\d+(?:__|[_-])?)/, '') || baseName;
                    window.AppActions.openMigrationComposer({
                        mode: 'edit',
                        filePath: filePath,
                        version: version.version,
                        directory: directory,
                        name: derivedName || 'migration',
                        extension: fileName.indexOf('.') >= 0 ? fileName.split('.').pop().toLowerCase() : 'sql',
                        sql: version.migrationFile.rawContent || '',
                        title: 'Edit Migration',
                        submitLabel: 'Save Changes'
                    });
                };
                deleteBtn.style.display = 'inline-flex';
                deleteBtn.onclick = function() {
                    if (!window.__bridge || !window.__bridge.deleteMigration) return;
                    if (window.AppHelpers && window.AppHelpers.getState().settings.confirmBeforeDeleteMigration === false) {
                        window.__bridge.deleteMigration(version.migrationFile.filePath);
                        return;
                    }
                    if (window.AppUi && window.AppUi.confirm) {
                        window.AppUi.confirm({
                            title: 'Delete Migration File?',
                            message: version.migrationFile.fileName + ' will be removed from the project.' +
                                (version.migrationFile.downTwinFileName ? ' Also deletes ' + version.migrationFile.downTwinFileName + '.' : '') +
                                ' Edit \u2192 Undo in the IDE brings it back.',
                            confirmLabel: 'Delete migration',
                            tone: 'danger',
                            onConfirm: function() {
                                window.__bridge.deleteMigration(version.migrationFile.filePath);
                            }
                        });
                        return;
                    }
                    window.__bridge.deleteMigration(version.migrationFile.filePath);
                };
            } else {
                gotoBtn.style.display = 'none';
                deleteBtn.style.display = 'none';
            }

            const tables = version.tables;
            const versionIndex = (state.schemaVersions || []).indexOf(version);
            const previousVersion = versionIndex > 0 ? state.schemaVersions[versionIndex - 1] : null;
            const allTableNames = Object.keys(tables).sort();
            const changes = version.changesSummary;
            const changedTableNames = new Set([
                ...(changes && changes.tablesAdded ? changes.tablesAdded : []),
                ...(changes && changes.tablesModified ? changes.tablesModified : []),
                ...(changes && changes.tablesRemoved ? changes.tablesRemoved : [])
            ]);
            let tableNames = allTableNames.slice().sort((a, b) => {
                const aChanged = changedTableNames.has(a) ? 0 : 1;
                const bChanged = changedTableNames.has(b) ? 0 : 1;
                if (aChanged !== bChanged) return aChanged - bChanged;
                return a.localeCompare(b);
            });

            if (focusedTableName) {
                tableNames = tableNames.filter(function(name) { return name === focusedTableName; });
            }
            // The tables this migration touched come first; the rest of the schema folds away under them.
            const foldUnchanged = !focusedTableName && changedTableNames.size > 0;

            if (subtitle) {
                const subtitleBits = [versionLabel(version)];
                if (changes && changes.totalStatements > 0) {
                    subtitleBits.push(changes.totalStatements + ' statement' + (changes.totalStatements !== 1 ? 's' : ''));
                }
                if (!version.migrationFile) {
                    subtitleBits.push('baseline snapshot');
                }
                subtitle.textContent = subtitleBits.join(' \u00b7 ');
            }

            const unmodeledPanel = document.getElementById('unmodeled-statements');
            const unmodeled = changes && changes.unmodeledStatements ? changes.unmodeledStatements : [];
            if (unmodeledPanel) {
                if (unmodeled.length > 0 && !focusedTableName) {
                    unmodeledPanel.hidden = false;
                    unmodeledPanel.innerHTML = `
                        <div class="unmodeled-statements-title">${unmodeled.length} statement${unmodeled.length !== 1 ? 's' : ''} not shown in the tables below</div>
                        <p class="unmodeled-statements-text">Indexes, views, types, triggers and similar objects aren't part of the table model. They are still in the migration SQL.</p>
                        <ul class="unmodeled-statements-list">
                            ${unmodeled.map(function(statement) { return '<li><code>' + escapeHtml(statement) + '</code></li>'; }).join('')}
                        </ul>
                    `;
                } else {
                    unmodeledPanel.hidden = true;
                    unmodeledPanel.innerHTML = '';
                }
            }

            if (historyPanel) {
                if (focusedTableName && !tableExistsAnywhere) {
                    historyPanel.style.display = 'none';
                    historyPanel.innerHTML = '';
                } else if (focusedTableName) {
                    const historyHtml = this.renderTableHistory(focusedTableName, version.version, focus && focus.columnName ? focus.columnName : null, state.schemaVersions);
                    hasVisibleHistoryPanel = !!historyHtml;
                    historyPanel.style.display = historyHtml ? 'block' : 'none';
                    historyPanel.innerHTML = historyHtml;
                } else {
                    historyPanel.style.display = 'none';
                    historyPanel.innerHTML = '';
                }
            }

            if (tableNames.length === 0) {
                if (focusedTableName && hasVisibleHistoryPanel) {
                    body.innerHTML = '';
                    return;
                }
                const emptyTitle = focusedTableName
                    ? 'Selected table is not in this version'
                    : (version.migrationFile ? 'No tables in this migration snapshot' : 'Baseline schema is empty');
                const emptyText = focusedTableName
                    ? 'Choose another version in the timeline to see when ' + escapeHtml(focusedTableName) + ' was added, changed, or removed.'
                    : (version.migrationFile
                        ? 'This version does not expose any tables yet. Add schema statements or open another version from the timeline above.'
                        : 'Start by creating your first schema or migration file, then come back here to inspect the structure.');
                const emptyAction = focusedTableName
                    ? '<div class="empty-state-action"><button type="button" class="btn btn-ghost btn-sm" onclick="window.AppActions && window.AppActions.clearTableHistory()">Clear Focus</button></div>'
                    : '';
                body.innerHTML = `
                    <div class="empty-state empty-state-compact">
                        <div class="empty-state-card">
                            <svg viewBox="0 0 64 64" width="56" height="56" class="empty-icon">
                                <rect x="13" y="12" width="38" height="40" rx="10" fill="none" stroke="currentColor" stroke-width="2" opacity="0.32"/>
                                <path d="M21 24h22M21 32h16M21 40h10" stroke="currentColor" stroke-width="2" opacity="0.32" stroke-linecap="round"/>
                            </svg>
                            <h3>${emptyTitle}</h3>
                            <p>${emptyText}</p>
                            ${emptyAction}
                        </div>
                    </div>
                `;
            } else {
                const renderCard = (name, i) => {
                    const table = tables[name];
                    let cardClass = 'table-card stagger-item';
                    let indicator = '';
                    let statusLabel = '';

                    if (changes) {
                        if (changes.tablesAdded.includes(name)) {
                            cardClass += ' added';
                            indicator = '<span class="change-indicator added"></span>';
                            statusLabel = '<span class="visually-hidden">Added</span>';
                        } else if (changes.tablesModified.includes(name)) {
                            cardClass += ' modified';
                            indicator = '<span class="change-indicator modified"></span>';
                            statusLabel = '<span class="visually-hidden">Modified</span>';
                        }
                    }

                    if (focusedTableName === name) {
                        cardClass += ' focused';
                    }

                    const activeColumnsHtml = table.columns.map(col => {
                        let colClass = 'column-row';
                        if (changes && changes.columnsAdded && changes.columnsAdded[name] && changes.columnsAdded[name].includes(col.name)) {
                            colClass += ' added-col';
                        }
                        if (focus && focus.columnName === col.name) {
                            colClass += ' focused';
                        }

                        const pkBadge = isPrimaryKeyColumn(table, col) ? '<span class="col-pk">PK</span>' : '';
                        const nullBadge = !col.nullable ? '<span class="col-nullable" title="NOT NULL">not null</span>' : '';

                        let fkBadge = '';
                        for (const fk of table.foreignKeys) {
                            if (fk.columns.includes(col.name)) {
                                fkBadge = `<span class="col-fk">FK→${escapeHtml(fk.referencedTable)}</span>`;
                                break;
                            }
                        }

                        return `
                            <div class="${colClass}" data-column-name="${escapeHtml(col.name)}">
                                <span class="col-name">${escapeHtml(col.name)}</span>
                                ${pkBadge}${fkBadge}${nullBadge}
                                <span class="col-type">${escapeHtml(col.type)}</span>
                                <button type="button" class="btn btn-accent btn-xs card-action" title="Focus column lineage" onclick="event.stopPropagation(); window.AppActions && window.AppActions.showTableHistory('${escapeJs(name)}', '${escapeJs(String(version.version))}', '${escapeJs(col.name)}')">Lineage</button>
                            </div>
                        `;
                    }).join('');

                    const removedColumns = changes && changes.removedColumnDefs && changes.removedColumnDefs[name]
                        ? changes.removedColumnDefs[name]
                        : [];
                    const previousTable = previousVersion && previousVersion.tables ? previousVersion.tables[name] : null;
                    const removedColumnsHtml = removedColumns.map(col => {
                        const pkBadge = isPrimaryKeyColumn(previousTable, col) ? '<span class="col-pk">PK</span>' : '';
                        const nullBadge = !col.nullable ? '<span class="col-nullable" title="NOT NULL">not null</span>' : '';
                        return `
                            <div class="column-row removed-col" data-column-name="${escapeHtml(col.name)}">
                                <span class="col-name">${escapeHtml(col.name)}</span>
                                ${pkBadge}${nullBadge}
                                <span class="col-type">${escapeHtml(col.type)}</span>
                                <button type="button" class="btn btn-accent btn-xs card-action" title="Focus column lineage" onclick="event.stopPropagation(); window.AppActions && window.AppActions.showTableHistory('${escapeJs(name)}', '${escapeJs(String(version.version))}', '${escapeJs(col.name)}')">Lineage</button>
                            </div>
                        `;
                    }).join('');
                    const columnsHtml = activeColumnsHtml + removedColumnsHtml;

                    return `
                        <div class="${cardClass}" data-table-name="${escapeHtml(name)}" style="animation-delay: ${i * 0.03}s">
                            <div class="table-card-header">
                                <span class="table-name" title="${escapeHtml(name)}">${indicator}<span class="table-name-text">${escapeHtml(name)}</span></span>
                                <div class="table-card-meta">
                                    ${statusLabel}
                                    <span class="table-col-count">${table.columns.length} col${table.columns.length !== 1 ? 's' : ''}</span>
                                    <span class="card-actions">
                                    <button type="button" class="btn btn-accent btn-xs card-action" title="Focus table history" onclick="event.stopPropagation(); window.AppActions && window.AppActions.showTableHistory('${escapeJs(name)}', '${escapeJs(String(version.version))}')">History</button>
                                    <button type="button" class="btn btn-accent btn-xs card-action" title="Open related schema file" onclick="event.stopPropagation(); window.__bridge && window.__bridge.openRelatedSchemaSource && window.__bridge.openRelatedSchemaSource(JSON.stringify({tableName:'${escapeJs(name)}'}))">Open SQL</button>
                                    </span>
                                </div>
                            </div>
                            <div class="table-card-body">
                                ${columnsHtml}
                            </div>
                        </div>
                    `;
                };
                if (foldUnchanged) {
                    const changedNames = tableNames.filter(function(name) { return changedTableNames.has(name); });
                    const otherNames = tableNames.filter(function(name) { return !changedTableNames.has(name); });
                    const wasOpen = !!(body.querySelector('.unchanged-tables') && body.querySelector('.unchanged-tables').open);
                    body.innerHTML = changedNames.map(renderCard).join('') + (otherNames.length > 0 ? `
                        <details class="unchanged-tables"${wasOpen ? ' open' : ''}>
                            <summary>${otherNames.length} unchanged table${otherNames.length !== 1 ? 's' : ''}</summary>
                            <div class="unchanged-tables-body">${otherNames.map(renderCard).join('')}</div>
                        </details>` : '');
                } else {
                    body.innerHTML = tableNames.map(renderCard).join('');
                }
            }

            var rawSqlContainer = document.getElementById('raw-sql-section');
            if (version.migrationFile && version.migrationFile.rawContent) {
                rawSqlContainer.style.display = 'block';
                var contentEl = document.getElementById('raw-sql-body');
                var highlighted = window.SqlHighlighter
                    ? window.SqlHighlighter.highlight(version.migrationFile.rawContent)
                    : escapeHtml(version.migrationFile.rawContent);
                contentEl.innerHTML = '<pre class="sql-block">' + highlighted + '</pre>';
                contentEl.classList.remove('expanded');
                var rawSqlToggle = rawSqlContainer.querySelector('.raw-sql-toggle');
                var rawSqlLabel = document.getElementById('raw-sql-label');
                if (rawSqlToggle) rawSqlToggle.setAttribute('aria-expanded', 'false');
                if (rawSqlLabel) rawSqlLabel.innerHTML = `${escapeHtml(version.migrationFile.fileName)}`;
            } else {
                rawSqlContainer.style.display = 'none';
            }

            if (focus && focus.tableName) {
                window.requestAnimationFrame(function() {
                    var tableSelector = '.table-card[data-table-name="' + escapeCss(focus.tableName) + '"]';
                    var card = document.querySelector(tableSelector);
                    if (!card) return;
                    card.classList.add('search-highlight');
                    window.setTimeout(function() {
                        card.classList.remove('search-highlight');
                    }, 1800);
                    if (!focus.columnName) return;
                    var columnSelector = '.column-row[data-column-name="' + escapeCss(focus.columnName) + '"]';
                    var column = card.querySelector(columnSelector);
                    if (column) {
                        column.classList.add('search-highlight');
                        window.setTimeout(function() {
                            column.classList.remove('search-highlight');
                        }, 1800);
                    }
                });
            }
        },

        renderTableHistory: function(tableName, currentVersionNumber, columnName, versions) {
            const history = this.buildTableHistory(tableName, versions || []);
            if (history.length === 0) {
                return '';
            }
            const columnHistory = columnName ? this.buildColumnHistory(tableName, columnName, versions || []) : [];
            const currentVersion = (versions || []).find(function(version) { return window.MigrationVersions.equals(version.version, currentVersionNumber); }) || null;
            const currentTable = currentVersion && currentVersion.tables ? currentVersion.tables[tableName] : null;
            const currentSummary = currentTable
                ? currentTable.columns.length + ' column' + (currentTable.columns.length !== 1 ? 's' : '') + ' in the selected version'
                : 'This table is not present in the selected version';
            const focusMeta = columnName ? `<span class="table-history-focus-chip">Column: ${escapeHtml(columnName)}</span>` : '';

            const itemsHtml = history.length > 0
                ? history.map(function(item) {
                    const diffButton = item.fromVersion != null
                        ? `<button type="button" class="btn btn-ghost btn-sm" onclick="window.AppActions && window.AppActions.compareVersions('${escapeJs(String(item.fromVersion))}', '${escapeJs(String(item.version))}')">Compare</button>`
                        : '';
                    return `
                        <div class="table-history-item ${item.status}">
                            <div class="table-history-item-header">
                                <div>
                                    <div class="table-history-item-title">${escapeHtml(item.title)}</div>
                                    <div class="table-history-item-meta">Version ${escapeHtml(String(item.version))}${item.fileLabel ? ' • ' + escapeHtml(item.fileLabel) : ''}</div>
                                </div>
                                <span class="table-history-status ${item.status}">${escapeHtml(item.statusLabel)}</span>
                            </div>
                            <div class="table-history-item-summary">${escapeHtml(item.summary)}</div>
                            ${item.changeLines.length > 0 ? `<div class="table-history-changes">${item.changeLines.map(function(line) {
                                var first = (line || '').charAt(0);
                                var kindClass = first === '+' ? ' is-added' : (first === '−' || first === '-') ? ' is-removed' : '';
                                return '<span class="table-history-change-chip' + kindClass + '">' + escapeHtml(line) + '</span>';
                            }).join('')}</div>` : ''}
                            <div class="table-history-actions">
                                <button type="button" class="btn btn-ghost btn-sm" onclick="window.AppActions && window.AppActions.showTableHistory('${escapeJs(tableName)}', '${escapeJs(String(item.version))}')">View Version</button>
                                ${diffButton}
                            </div>
                        </div>
                    `;
                }).join('')
                : '<div class="table-history-empty">No history entries found for this table yet.</div>';

            const columnItemsHtml = columnHistory.length > 0
                ? columnHistory.map(function(item) {
                    return `
                        <div class="table-history-item ${item.status}">
                            <div class="table-history-item-header">
                                <div>
                                    <div class="table-history-item-title">${escapeHtml(item.title)}</div>
                                    <div class="table-history-item-meta">Version ${escapeHtml(String(item.version))}${item.fileLabel ? ' • ' + escapeHtml(item.fileLabel) : ''}</div>
                                </div>
                                <span class="table-history-status ${item.status}">${escapeHtml(item.statusLabel)}</span>
                            </div>
                            <div class="table-history-item-summary">${escapeHtml(item.summary)}</div>
                            ${item.changeLines.length > 0 ? `<div class="table-history-changes">${item.changeLines.map(function(line) {
                                var first = (line || '').charAt(0);
                                var kindClass = first === '+' ? ' is-added' : (first === '−' || first === '-') ? ' is-removed' : '';
                                return '<span class="table-history-change-chip' + kindClass + '">' + escapeHtml(line) + '</span>';
                            }).join('')}</div>` : ''}
                        </div>
                    `;
                }).join('')
                : '<div class="table-history-empty">No lineage entries found for this column yet.</div>';

            return `
                <section class="table-history-card">
                    <button type="button" class="icon-btn table-history-close" title="Close table history (Esc)" aria-label="Close table history" onclick="window.AppActions && window.AppActions.clearTableHistory()">
                        <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z" fill="currentColor"/></svg>
                    </button>
                    <div class="table-history-header">
                        <div>
                            <div class="table-history-eyebrow">Table History</div>
                            <h3>${escapeHtml(tableName)}</h3>
                            <p>${escapeHtml(currentSummary)}</p>
                        </div>
                        <div class="table-history-header-actions">
                            ${focusMeta}
                            <button type="button" class="btn btn-ghost btn-sm" onclick="window.__bridge && window.__bridge.openRelatedSchemaSource && window.__bridge.openRelatedSchemaSource(JSON.stringify({tableName:'${escapeJs(tableName)}'}))">Open SQL</button>
                        </div>
                    </div>
                    <div class="table-history-list">${itemsHtml}</div>
                    ${columnName ? `
                        <div class="table-history-column-section">
                            <div class="table-history-column-heading">Column Lineage</div>
                            <div class="table-history-list">${columnItemsHtml}</div>
                        </div>
                    ` : ''}
                </section>
            `;
        },

        buildTableHistory: function(tableName, versions) {
            const items = [];

            for (let index = 0; index < versions.length; index++) {
                const version = versions[index];
                const previous = index > 0 ? versions[index - 1] : null;
                const previousTable = previous && previous.tables ? previous.tables[tableName] : null;
                const currentTable = version.tables ? version.tables[tableName] : null;

                if (!previousTable && !currentTable) {
                    continue;
                }

                if (!previousTable && currentTable) {
                    items.push({
                        status: version.migrationFile ? 'added' : 'baseline',
                        statusLabel: version.migrationFile ? 'Added' : 'Baseline',
                        title: version.migrationFile ? 'Table introduced' : 'Present in baseline schema',
                        summary: currentTable.columns.length + ' column' + (currentTable.columns.length !== 1 ? 's' : '') + ' available from this point.',
                        changeLines: currentTable.columns.map(function(column) { return '+' + column.name; }),
                        version: version.version,
                        fromVersion: previous ? previous.version : null,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                    continue;
                }

                if (previousTable && !currentTable) {
                    items.push({
                        status: 'removed',
                        statusLabel: 'Removed',
                        title: 'Table removed',
                        summary: 'This table disappears from the schema at this version.',
                        changeLines: previousTable.columns.map(function(column) { return '−' + column.name; }),
                        version: version.version,
                        fromVersion: previous ? previous.version : null,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                    continue;
                }

                const diff = this.describeTableDelta(previousTable, currentTable);
                if (diff.length > 0) {
                    items.push({
                        status: 'modified',
                        statusLabel: 'Updated',
                        title: 'Table changed',
                        summary: diff[0],
                        changeLines: diff.slice(1),
                        version: version.version,
                        fromVersion: previous ? previous.version : null,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                }
            }

            return items.reverse();
        },

        buildColumnHistory: function(tableName, columnName, versions) {
            const items = [];

            for (let index = 0; index < versions.length; index++) {
                const version = versions[index];
                const previous = index > 0 ? versions[index - 1] : null;
                const previousColumn = previous && previous.tables && previous.tables[tableName]
                    ? previous.tables[tableName].columns.find(function(column) { return column.name === columnName; }) || null
                    : null;
                const currentColumn = version && version.tables && version.tables[tableName]
                    ? version.tables[tableName].columns.find(function(column) { return column.name === columnName; }) || null
                    : null;

                if (!previousColumn && !currentColumn) {
                    continue;
                }

                if (!previousColumn && currentColumn) {
                    items.push({
                        status: version.migrationFile ? 'added' : 'baseline',
                        statusLabel: version.migrationFile ? 'Added' : 'Baseline',
                        title: 'Column introduced',
                        summary: this.renderColumnSummary(currentColumn),
                        changeLines: [],
                        version: version.version,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                    continue;
                }

                if (previousColumn && !currentColumn) {
                    items.push({
                        status: 'removed',
                        statusLabel: 'Removed',
                        title: 'Column removed',
                        summary: 'Was ' + this.renderColumnSummary(previousColumn) + '.',
                        changeLines: [],
                        version: version.version,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                    continue;
                }

                const delta = this.describeColumnDelta(previousColumn, currentColumn);
                if (delta.length > 0) {
                    items.push({
                        status: 'modified',
                        statusLabel: 'Updated',
                        title: 'Column changed',
                        summary: delta[0],
                        changeLines: delta.slice(1),
                        version: version.version,
                        fileLabel: version.migrationFile ? version.migrationFile.fileName : 'Baseline'
                    });
                }
            }

            return items.reverse();
        },

        tableExistsInAnyVersion: function(tableName, versions) {
            return (versions || []).some(function(version) {
                return !!(version && version.tables && version.tables[tableName]);
            });
        },

        describeTableDelta: function(previousTable, currentTable) {
            const lines = [];
            const previousColumns = {};
            const currentColumns = {};
            previousTable.columns.forEach(function(column) { previousColumns[column.name] = column; });
            currentTable.columns.forEach(function(column) { currentColumns[column.name] = column; });

            const added = currentTable.columns
                .filter(function(column) { return !previousColumns[column.name]; })
                .map(function(column) { return '+' + column.name; });
            const removed = previousTable.columns
                .filter(function(column) { return !currentColumns[column.name]; })
                .map(function(column) { return '−' + column.name; });
            const modified = currentTable.columns.reduce(function(acc, column) {
                const previousColumn = previousColumns[column.name];
                if (!previousColumn) return acc;

                const bits = [];
                if (previousColumn.type !== column.type) bits.push('type');
                if (!!previousColumn.nullable !== !!column.nullable) bits.push('nullability');
                if ((previousColumn.defaultValue || null) !== (column.defaultValue || null)) bits.push('default');
                if (!!previousColumn.isPrimaryKey !== !!column.isPrimaryKey) bits.push('primary key');
                if (bits.length > 0) {
                    acc.push('~' + column.name + ' (' + bits.join(', ') + ')');
                }
                return acc;
            }, []);

            if (added.length > 0) {
                lines.push('Added ' + added.length + ' column' + (added.length !== 1 ? 's' : ''));
            }
            if (removed.length > 0) {
                lines.push('Removed ' + removed.length + ' column' + (removed.length !== 1 ? 's' : ''));
            }
            if (modified.length > 0) {
                lines.push('Updated ' + modified.length + ' column' + (modified.length !== 1 ? 's' : ''));
            }

            const previousPk = JSON.stringify((previousTable.primaryKey || []).slice().sort());
            const currentPk = JSON.stringify((currentTable.primaryKey || []).slice().sort());
            if (previousPk !== currentPk) {
                lines.push('Primary key changed');
            }

            const fkSignature = function(table) {
                return JSON.stringify((table.foreignKeys || []).map(function(fk) {
                    return {
                        columns: (fk.columns || []).slice().sort(),
                        referencedTable: fk.referencedTable,
                        referencedColumns: (fk.referencedColumns || []).slice().sort()
                    };
                }).sort(function(a, b) {
                    return JSON.stringify(a).localeCompare(JSON.stringify(b));
                }));
            };

            if (fkSignature(previousTable) !== fkSignature(currentTable)) {
                lines.push('Foreign keys changed');
            }

            return lines.concat(added, removed, modified).slice(0, 8);
        },

        describeColumnDelta: function(previousColumn, currentColumn) {
            const lines = [];
            if (previousColumn.type !== currentColumn.type) {
                lines.push('Type changed');
                lines.push(previousColumn.type + ' -> ' + currentColumn.type);
            }
            if (!!previousColumn.nullable !== !!currentColumn.nullable) {
                lines.push('Nullability changed');
                lines.push((previousColumn.nullable ? 'NULL' : 'NOT NULL') + ' -> ' + (currentColumn.nullable ? 'NULL' : 'NOT NULL'));
            }
            if ((previousColumn.defaultValue || null) !== (currentColumn.defaultValue || null)) {
                lines.push('Default value changed');
                lines.push((previousColumn.defaultValue || 'none') + ' -> ' + (currentColumn.defaultValue || 'none'));
            }
            if (!!previousColumn.isPrimaryKey !== !!currentColumn.isPrimaryKey) {
                lines.push('Primary key membership changed');
                lines.push((previousColumn.isPrimaryKey ? 'part of PK' : 'not in PK') + ' -> ' + (currentColumn.isPrimaryKey ? 'part of PK' : 'not in PK'));
            }
            return lines.slice(0, 6);
        },

        renderColumnSummary: function(column) {
            const bits = [column.type];
            bits.push(column.nullable ? 'NULL allowed' : 'NOT NULL');
            if (column.defaultValue) {
                bits.push('default ' + column.defaultValue);
            }
            if (column.isPrimaryKey) {
                bits.push('primary key');
            }
            return bits.join(' • ');
        }
    };

    window.TimelineModule = TimelineModule;
})();
