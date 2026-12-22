/**
 * SQL Migration Visualizer — Schema Diff Module
 *
 * Renders a side-by-side diff view comparing schema between any two versions.
 * Highlights added, removed, and modified tables and columns with change details.
 */
(function() {
    'use strict';

    const MAX_OTHER_STATEMENTS = 20;

    function plural(count, noun) {
        return count + ' ' + noun + (count === 1 ? '' : 's');
    }

    const SchemaDiffModule = {
        render: function(state) {
            const versions = state.schemaVersions;
            const content = document.getElementById('diff-content');
            const summary = document.getElementById('diff-summary');

            if (!versions || versions.length < 2) {
                if (summary) summary.innerHTML = '';
                content.innerHTML = `
                    <div class="empty-state empty-state-inline">
                        <h3>Need at least 2 versions</h3>
                        <p>Add migration files to compare schema versions.</p>
                    </div>
                `;
                return;
            }

            const fromVersion = document.getElementById('diff-from').value;
            const toVersion = document.getElementById('diff-to').value;

            const fromSchema = versions.find(v => window.MigrationVersions.equals(v.version, fromVersion));
            const toSchema = versions.find(v => window.MigrationVersions.equals(v.version, toVersion));

            if (!fromSchema || !toSchema) {
                if (summary) summary.innerHTML = '';
                content.innerHTML = '<div class="empty-state"><p>Select valid versions to compare.</p></div>';
                return;
            }

            const diff = this.computeDiff(fromSchema, toSchema);
            if (summary) {
                summary.innerHTML = '';
            }
            const others = this.otherStatements(versions, fromSchema, toSchema);
            content.innerHTML = this.renderDiff(diff, others.length) + this.renderOtherStatements(others);

            const genBtn = document.getElementById('btn-generate-migration');
            if (genBtn) {
                genBtn.style.display = diff.length > 0 ? 'inline-flex' : 'none';
                genBtn.onclick = function() {
                    SchemaDiffModule.requestGeneration(fromVersion, toVersion);
                };
            }
        },

        computeDiff: function(fromSchema, toSchema) {
            const fromTables = fromSchema.tables;
            const toTables = toSchema.tables;
            const allTableNames = new Set([].concat(Object.keys(fromTables), Object.keys(toTables)));
            const result = [];

            for (const name of Array.from(allTableNames).sort()) {
                const fromTable = fromTables[name];
                const toTable = toTables[name];

                if (!fromTable && toTable) {
                    result.push({
                        name: name,
                        status: 'new',
                        fromTable: null,
                        toTable: toTable,
                        columns: toTable.columns.map(col => ({
                            name: col.name,
                            status: 'added',
                            before: null,
                            after: col,
                            changeDetails: []
                        })),
                        notes: [],
                        counts: {
                            added: toTable.columns.length,
                            removed: 0,
                            modified: 0
                        }
                    });
                    continue;
                }

                if (fromTable && !toTable) {
                    result.push({
                        name: name,
                        status: 'dropped',
                        fromTable: fromTable,
                        toTable: null,
                        columns: fromTable.columns.map(col => ({
                            name: col.name,
                            status: 'removed',
                            before: col,
                            after: null,
                            changeDetails: []
                        })),
                        notes: [],
                        counts: {
                            added: 0,
                            removed: fromTable.columns.length,
                            modified: 0
                        }
                    });
                    continue;
                }

                if (!fromTable || !toTable) continue;

                const fromColumns = {};
                const toColumns = {};
                fromTable.columns.forEach(function(col) { fromColumns[col.name] = col; });
                toTable.columns.forEach(function(col) { toColumns[col.name] = col; });

                const allColumnNames = new Set([].concat(Object.keys(fromColumns), Object.keys(toColumns)));
                const columns = [];
                const counts = { added: 0, removed: 0, modified: 0 };

                for (const columnName of Array.from(allColumnNames).sort()) {
                    const before = fromColumns[columnName] || null;
                    const after = toColumns[columnName] || null;

                    if (!before && after) {
                        counts.added += 1;
                        columns.push({
                            name: columnName,
                            status: 'added',
                            before: null,
                            after: after,
                            changeDetails: []
                        });
                        continue;
                    }

                    if (before && !after) {
                        counts.removed += 1;
                        columns.push({
                            name: columnName,
                            status: 'removed',
                            before: before,
                            after: null,
                            changeDetails: []
                        });
                        continue;
                    }

                    const changeDetails = this.describeColumnChanges(before, after);
                    if (changeDetails.length > 0) {
                        counts.modified += 1;
                    }

                    columns.push({
                        name: columnName,
                        status: changeDetails.length > 0 ? 'modified' : 'unchanged',
                        before: before,
                        after: after,
                        changeDetails: changeDetails
                    });
                }

                const notes = this.describeTableChanges(fromTable, toTable);
                const hasChanges = counts.added > 0 || counts.removed > 0 || counts.modified > 0 || notes.length > 0;
                if (!hasChanges) {
                    continue;
                }

                result.push({
                    name: name,
                    status: 'changed',
                    fromTable: fromTable,
                    toTable: toTable,
                    columns: columns,
                    notes: notes,
                    counts: counts
                });
            }

            return result;
        },

        describeColumnChanges: function(before, after) {
            const changes = [];
            if (!before || !after) return changes;

            if (before.type !== after.type) {
                changes.push({
                    label: 'type',
                    from: before.type,
                    to: after.type
                });
            }

            if (!!before.nullable !== !!after.nullable) {
                changes.push({
                    label: 'nullability',
                    from: before.nullable ? 'NULL' : 'NOT NULL',
                    to: after.nullable ? 'NULL' : 'NOT NULL'
                });
            }

            if ((before.defaultValue || null) !== (after.defaultValue || null)) {
                changes.push({
                    label: 'default',
                    from: before.defaultValue || 'none',
                    to: after.defaultValue || 'none'
                });
            }

            if (!!before.isPrimaryKey !== !!after.isPrimaryKey) {
                changes.push({
                    label: 'primary key',
                    from: before.isPrimaryKey ? 'yes' : 'no',
                    to: after.isPrimaryKey ? 'yes' : 'no'
                });
            }

            return changes;
        },

        describeTableChanges: function(fromTable, toTable) {
            const notes = [];
            const fromPrimaryKey = JSON.stringify((fromTable.primaryKey || []).slice().sort());
            const toPrimaryKey = JSON.stringify((toTable.primaryKey || []).slice().sort());
            if (fromPrimaryKey !== toPrimaryKey) {
                notes.push('Primary key definition changed');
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

            if (fkSignature(fromTable) !== fkSignature(toTable)) {
                notes.push('Foreign key relationships changed');
            }

            return notes;
        },

        // Statements of the migrations between the two versions that no table, column or key shows:
        // views, indexes and the like, and changes to the data.
        otherStatements: function(versions, fromSchema, toSchema) {
            const from = versions.indexOf(fromSchema);
            const to = versions.indexOf(toSchema);
            return versions.slice(Math.min(from, to) + 1, Math.max(from, to) + 1).reduce(function(all, version) {
                const changes = version.changesSummary || {};
                return all.concat((changes.unmodeledStatements || []).concat(changes.dataStatements || []).map(function(sql) {
                    return { version: String(version.version), sql: sql };
                }));
            }, []);
        },

        renderOtherStatements: function(statements) {
            if (statements.length === 0) return '';
            const shown = statements.slice(0, MAX_OTHER_STATEMENTS);
            const hidden = statements.length - shown.length;
            const one = statements.length === 1;
            return `
                <section class="unmodeled-statements diff-other">
                    <div class="unmodeled-statements-title">${statements.length} statement${one ? '' : 's'} not compared</div>
                    <p class="unmodeled-statements-text">The diff covers tables, columns and keys. The migrations in this range also run ${one ? 'this' : 'these'}:</p>
                    <ul class="unmodeled-statements-list">
                        ${shown.map(function(statement) {
                            return '<li><code>V' + escapeHtml(statement.version) + ' \u00b7 ' + escapeHtml(statement.sql) + '</code></li>';
                        }).join('')}
                        ${hidden > 0 ? '<li>and ' + hidden + ' more</li>' : ''}
                    </ul>
                </section>
            `;
        },

        renderDiff: function(diff, otherCount) {
            if (diff.length === 0) {
                return `
                    <div class="empty-state empty-state-inline">
                        <h3>${otherCount > 0 ? 'No table changes' : 'No differences'}</h3>
                        <p>Tables, columns and keys are the same in both versions.</p>
                    </div>
                `;
            }

            const showUnchanged = !window.AppHelpers || !window.AppHelpers.getState().settings || window.AppHelpers.getState().settings.diffShowUnchangedColumns !== false;

            return diff.map(function(tableDiff, index) {
                const renderLine = function(column) { return SchemaDiffModule.renderColumnLine(column, tableDiff.name); };
                const isUnchanged = function(column) { return column.status === 'unchanged'; };
                const linesHtml = tableDiff.columns.filter(function(column) { return !isUnchanged(column); }).map(renderLine).join('');
                const unchanged = showUnchanged ? tableDiff.columns.filter(isUnchanged) : [];
                const unchangedHtml = unchanged.length === 0 ? '' : `
                    <details class="fold diff-unchanged">
                        <summary>${plural(unchanged.length, 'unchanged column')}</summary>
                        <div>${unchanged.map(renderLine).join('')}</div>
                    </details>`;

                const notesHtml = tableDiff.notes.map(function(note) {
                    return '<div class="diff-note">' + escapeHtml(note) + '</div>';
                }).join('');

                return `
                    <section class="diff-table-section stagger-item" data-table-name="${escapeHtml(tableDiff.name)}" style="animation-delay: ${index * 0.05}s">
                        <div class="diff-table-header">
                            <span class="diff-dot ${tableDiff.status}" aria-hidden="true"></span>
                            <span class="diff-table-name">${escapeHtml(tableDiff.name)}</span>
                            <span class="diff-table-summary">${SchemaDiffModule.describeTable(tableDiff)}</span>
                            <span class="diff-actions">
                            <button type="button" class="btn btn-accent btn-xs diff-source-btn" title="Focus table history" onclick="window.AppActions && window.AppActions.showTableHistory('${escapeJs(tableDiff.name)}', '${escapeJs(String(document.getElementById('diff-to').value))}')">History</button>
                            <button type="button" class="btn btn-accent btn-xs diff-source-btn" title="Open related schema file" onclick="window.__bridge && window.__bridge.openRelatedSchemaSource && window.__bridge.openRelatedSchemaSource(JSON.stringify({tableName:'${escapeJs(tableDiff.name)}'}))">Open SQL</button>
                            </span>
                        </div>
                        <div class="diff-table-body">
                            ${notesHtml}
                            ${linesHtml}
                            ${unchangedHtml}
                        </div>
                    </section>
                `;
            }).join('');
        },

        // What happened to the table, in words: the dot beside it carries the same as a colour.
        describeTable: function(tableDiff) {
            const counts = tableDiff.counts;
            if (tableDiff.status === 'new') return 'New table, ' + plural(counts.added, 'column');
            if (tableDiff.status === 'dropped') return 'Dropped table, ' + plural(counts.removed, 'column');
            const parts = [['added', counts.added], ['removed', counts.removed], ['changed', counts.modified]]
                .filter(function(part) { return part[1] > 0; });
            if (parts.length === 0) return 'Keys changed';
            return parts.map(function(part, index) {
                return (index === 0 ? plural(part[1], 'column') : part[1]) + ' ' + part[0];
            }).join(', ');
        },

        renderColumnLine: function(column, tableName) {
            const prefix = column.status === 'added'
                ? '+'
                : column.status === 'removed'
                    ? '−'
                    : column.status === 'modified'
                        ? '~'
                        : ' ';
            const lineClass = column.status;
            const columnDef = column.after || column.before;
            const main = this.renderColumnDefinition(columnDef);
            const changeMeta = column.changeDetails.map(function(change) {
                return '<span class="diff-change-chip">' +
                    escapeHtml(change.label) + ': ' +
                    escapeHtml(change.from) + ' \u2192 ' +
                    escapeHtml(change.to) +
                    '</span>';
            }).join('');

            return `
                <div class="diff-line ${lineClass}" data-column-name="${escapeHtml(column.name)}">
                    <span class="diff-prefix">${prefix}</span>
                    <div class="diff-line-content">
                        <div class="diff-line-main">${main}</div>
                        ${changeMeta ? `<div class="diff-line-meta">${changeMeta}</div>` : ''}
                        <span class="diff-actions"><button type="button" class="btn btn-accent btn-xs diff-source-btn" title="Focus column lineage" onclick="event.stopPropagation(); window.AppActions && window.AppActions.showTableHistory('${escapeJs(tableName)}', '${escapeJs(String(document.getElementById('diff-to').value))}', '${escapeJs(column.name)}')">Lineage</button><button type="button" class="btn btn-accent btn-xs diff-source-btn" title="Open related schema file" onclick="event.stopPropagation(); window.__bridge && window.__bridge.openRelatedSchemaSource && window.__bridge.openRelatedSchemaSource(JSON.stringify({tableName:'${escapeJs(tableName)}',columnName:'${escapeJs(column.name)}'}))">SQL</button></span>
                    </div>
                </div>
            `;
        },

        renderColumnDefinition: function(column) {
            if (!column) return '';

            const parts = [
                '<span class="diff-column-name">' + escapeHtml(column.name) + '</span>',
                '<span class="diff-column-type">' + escapeHtml(column.type) + '</span>'
            ];

            if (column.isPrimaryKey) {
                parts.push('<span class="diff-column-attr">PRIMARY KEY</span>');
            }
            if (!column.nullable) {
                parts.push('<span class="diff-column-attr">NOT NULL</span>');
            }
            if (column.defaultValue) {
                parts.push('<span class="diff-column-attr">DEFAULT ' + escapeHtml(column.defaultValue) + '</span>');
            }

            return parts.join('');
        },

        requestGeneration: function(fromVersion, toVersion) {
            if (!window.__bridge || !window.__bridge.generateMigration) return;
            window.__bridge.generateMigration(JSON.stringify({
                fromVersion: fromVersion,
                toVersion: toVersion
            }));
            this._pendingFrom = fromVersion;
            this._pendingTo = toVersion;
        },

        computeRisk: function(diff) {
            const items = [];

            diff.forEach(function(tableDiff) {
                if (tableDiff.status === 'dropped') {
                    items.push({
                        title: 'Table dropped',
                        detail: tableDiff.name + ' is removed entirely from the target schema.'
                    });
                }

                tableDiff.columns.forEach(function(column) {
                    if (column.status === 'removed') {
                        items.push({
                            title: 'Column dropped',
                            detail: tableDiff.name + '.' + column.name + ' is removed from the target schema.'
                        });
                        return;
                    }
                    if (column.status === 'added' && column.after && !column.after.nullable && !column.after.isPrimaryKey && !column.after.defaultValue) {
                        items.push({
                            title: 'Required column added without default',
                            detail: tableDiff.name + '.' + column.name + ' will need a backfill plan for existing rows.'
                        });
                        return;
                    }
                    if (column.status === 'modified') {
                        const detailLabels = (column.changeDetails || []).map(function(item) { return item.label; });
                        if (detailLabels.indexOf('primary key') >= 0 || detailLabels.indexOf('type') >= 0) {
                            items.push({
                                title: 'High-impact column change',
                                detail: tableDiff.name + '.' + column.name + ' changes ' + detailLabels.join(', ') + '.'
                            });
                        } else if (detailLabels.indexOf('nullability') >= 0) {
                            items.push({
                                title: 'Column contract changed',
                                detail: tableDiff.name + '.' + column.name + ' tightens nullability or defaults.'
                            });
                        }
                    }
                });

                (tableDiff.notes || []).forEach(function(note) {
                    if (/primary key/i.test(note) || /foreign key/i.test(note)) {
                        items.push({
                            title: note,
                            detail: tableDiff.name + ' changes a key relationship that may require extra review.'
                        });
                    }
                });
            });

            const headline = items.length === 0
                ? 'Low-risk additive diff'
                : (items.length >= 3 ? 'High-risk diff review recommended' : 'Moderate diff review recommended');

            return {
                level: items.length >= 3 ? 'HIGH' : (items.length > 0 ? 'MEDIUM' : 'LOW'),
                score: items.length,
                headline: headline,
                items: items.slice(0, 6)
            };
        }
    };

    window.__onMigrationGenerated = function(sql) {
        var modal = document.getElementById('migration-modal');
        var codeEl = document.getElementById('migration-code');
        var highlighted = window.SqlHighlighter ? window.SqlHighlighter.highlight(sql) : escapeHtml(sql);
        codeEl.innerHTML = highlighted;
        modal._rawSql = sql;
        window.AppUi.openDialog('migration-modal', { focus: modal.querySelector('.modal-actions .btn-primary') });
    };

    window.SchemaDiffModule = SchemaDiffModule;
})();
