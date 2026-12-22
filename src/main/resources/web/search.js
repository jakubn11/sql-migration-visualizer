/**
 * SQL Migration Visualizer — Search Module
 *
 * Provides search across all tables and columns in all schema versions.
 * Each table and column is listed once and opens in Timeline, by click or keyboard.
 */
(function() {
    'use strict';

    var debounceTimer = null;
    var input = document.getElementById('search-input');
    var resultsEl = document.getElementById('search-results');
    var renderedResults = [];
    var selectedIndex = -1;

    if (!input || !resultsEl) return;

    input.addEventListener('input', function() {
        clearTimeout(debounceTimer);
        debounceTimer = setTimeout(function() {
            performSearch(input.value.trim());
        }, 180);
    });

    input.addEventListener('keydown', function(e) {
        if (e.key === 'Escape') {
            clearSearch();
            input.blur();
            return;
        }

        if (e.key === 'ArrowDown') {
            e.preventDefault();
            moveSelection(1);
            return;
        }

        if (e.key === 'ArrowUp') {
            e.preventDefault();
            moveSelection(-1);
            return;
        }

        if (e.key === 'Enter' && renderedResults.length > 0) {
            e.preventDefault();
            var target = renderedResults[Math.max(0, selectedIndex)];
            openResult(target);
        }
    });

    document.addEventListener('click', function(e) {
        if (!e.target.closest('.search-container')) {
            resultsEl.style.display = 'none';
        }
    });

    document.addEventListener('keydown', function(e) {
        if ((e.ctrlKey || e.metaKey) && e.key === 'f') {
            if (window.AppUi && window.AppUi.isDialogOpen()) return;
            e.preventDefault();
            input.focus();
            input.select();
        }
    });

    function performSearch(query) {
        if (!query) {
            resultsEl.style.display = 'none';
            renderedResults = [];
            selectedIndex = -1;
            return;
        }

        var state = window.AppHelpers ? window.AppHelpers.getState() : null;
        if (!state || !state.schemaVersions || state.schemaVersions.length === 0) {
            resultsEl.style.display = 'none';
            return;
        }

        // One result per table and per column, opening the first migration that has it.
        var lowerQuery = query.toLowerCase();
        var matches = [];
        var seen = new Set();
        window.AppHelpers.displayedVersions().forEach(function(schema) {
            Object.keys(schema.tables).forEach(function(tableName) {
                addMatch('table', tableName, '', tableName, schema);
                schema.tables[tableName].columns.forEach(function(column) {
                    addMatch('column', tableName, column.name, column.name, schema);
                });
            });
        });

        matches.sort(function(a, b) {
            if (a.kind !== b.kind) return a.kind === 'table' ? -1 : 1;
            if (a.rank !== b.rank) return a.rank - b.rank;
            if (a.tableName !== b.tableName) return a.tableName.localeCompare(b.tableName);
            return a.columnName.localeCompare(b.columnName);
        });

        var maxResults = (state.settings && state.settings.searchResultLimit) ? state.settings.searchResultLimit : 20;
        renderedResults = matches.slice(0, maxResults);
        selectedIndex = renderedResults.length > 0 ? 0 : -1;

        if (renderedResults.length === 0) {
            resultsEl.innerHTML = '<div class="search-no-results">No matches found</div>';
            resultsEl.style.display = 'block';
            return;
        }

        renderResults(lowerQuery, matches.length);
        resultsEl.style.display = 'block';

        function addMatch(kind, tableName, columnName, text, schema) {
            var rank = rankMatch(text, lowerQuery);
            var key = kind + '\u0000' + tableName + '\u0000' + columnName;
            if (rank < 0 || seen.has(key)) return;
            seen.add(key);
            matches.push({ kind: kind, tableName: tableName, columnName: columnName, schema: schema, rank: rank });
        }
    }

    function renderResults(lowerQuery, totalCount) {
        var html = renderedResults.map(function(result, index) {
            var title = result.kind === 'table'
                ? highlightMatch(result.tableName, lowerQuery)
                : highlightMatch(result.tableName, lowerQuery) + '<span class="search-result-separator">.</span>' + highlightMatch(result.columnName, lowerQuery);

            return '<div class="search-result-item' + (index === selectedIndex ? ' is-selected' : '') + '" ' +
                'data-index="' + index + '" title="' + (result.kind === 'table' ? 'Table' : 'Column') + ', first in V' + escapeHtml(String(result.schema.version)) + '">' +
                '<span class="search-result-label">' + title + '</span>' +
                '<span class="search-result-version">V' + escapeHtml(String(result.schema.version)) + '</span>' +
            '</div>';
        }).join('');

        if (totalCount > renderedResults.length) {
            html += '<div class="search-no-results">Showing ' + renderedResults.length + ' of ' + totalCount + ' matches</div>';
        }

        resultsEl.innerHTML = html;

        resultsEl.querySelectorAll('.search-result-item').forEach(function(item) {
            item.addEventListener('mouseenter', function() {
                selectedIndex = parseInt(item.dataset.index, 10);
                syncSelection();
            });
            item.addEventListener('click', function() {
                var result = renderedResults[parseInt(item.dataset.index, 10)];
                openResult(result);
            });
        });
    }

    function moveSelection(direction) {
        if (renderedResults.length === 0) return;
        selectedIndex = selectedIndex < 0
            ? 0
            : Math.max(0, Math.min(renderedResults.length - 1, selectedIndex + direction));
        syncSelection();
        var selected = resultsEl.querySelector('.search-result-item.is-selected');
        if (selected) selected.scrollIntoView({ block: 'nearest' });
    }

    function syncSelection() {
        resultsEl.querySelectorAll('.search-result-item').forEach(function(item, index) {
            item.classList.toggle('is-selected', index === selectedIndex);
        });
    }

    function openResult(result) {
        if (!result || !window.AppActions || !window.AppActions.openSearchResult) return;
        window.AppActions.openSearchResult({
            tableName: result.tableName,
            columnName: result.columnName,
            schema: result.schema
        });
        clearSearch();
    }

    function clearSearch() {
        input.value = '';
        resultsEl.style.display = 'none';
        renderedResults = [];
        selectedIndex = -1;
    }

    function rankMatch(text, query) {
        var lower = text.toLowerCase();
        if (lower === query) return 0;
        if (lower.indexOf(query) === 0) return 1;
        if (lower.indexOf(query) !== -1) return 2;
        return -1;
    }

    function highlightMatch(text, query) {
        var idx = text.toLowerCase().indexOf(query);
        if (idx === -1) return escapeHtml(text);
        return escapeHtml(text.substring(0, idx))
            + '<strong>' + escapeHtml(text.substring(idx, idx + query.length)) + '</strong>'
            + escapeHtml(text.substring(idx + query.length));
    }

    window.SearchModule = {
        clearSearch: clearSearch
    };
})();
