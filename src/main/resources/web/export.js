/**
 * SQL Migration Visualizer — Export Module
 *
 * Provides export functionality for ER diagrams (PNG) and schema data (SQL/JSON).
 */
(function() {
    'use strict';

    function drawWatermark(ctx, canvasWidth, canvasHeight) {
        // The export canvas is in device pixels (it was copied from the
        // DPR-scaled ER canvas), so scale visual sizes by DPR to keep the
        // watermark looking right on hi-DPI screens.
        var dpr = window.devicePixelRatio || 1;
        var logoImg = document.querySelector('.logo-icon-image');
        var brand = 'SQL Migration Visualizer';

        var padding = 16 * dpr;
        var logoSize = 22 * dpr;
        var spacing = 8 * dpr;
        var fontSize = 12 * dpr;

        var fontFamily = getComputedStyle(document.documentElement)
            .getPropertyValue('--font-sans')
            .trim() || 'system-ui, -apple-system, sans-serif';

        ctx.save();
        ctx.font = '600 ' + fontSize + 'px ' + fontFamily;
        ctx.textBaseline = 'middle';
        var textWidth = ctx.measureText(brand).width;

        var totalWidth = logoSize + spacing + textWidth;
        var centerY = canvasHeight - padding - logoSize / 2;
        var startX = canvasWidth - padding - totalWidth;

        ctx.globalAlpha = 0.18;

        if (logoImg && logoImg.complete && logoImg.naturalWidth > 0) {
            try {
                // Recolor the logo to white while preserving its transparency.
                ctx.filter = 'brightness(0) invert(1)';
                ctx.drawImage(logoImg, startX, centerY - logoSize / 2, logoSize, logoSize);
                ctx.filter = 'none';
            } catch (e) { /* drawing the logo is best-effort */ }
        }

        ctx.fillStyle = '#FFFFFF';
        ctx.fillText(brand, startX + logoSize + spacing, centerY);
        ctx.restore();
    }

    // A key is the table's primaryKey list when it has one; older payloads only flag columns.
    function primaryKeyColumns(table) {
        if (table.primaryKey && table.primaryKey.length > 0) return table.primaryKey.slice();
        return table.columns.filter(function(col) { return col.isPrimaryKey; }).map(function(col) { return col.name; });
    }

    // Referenced tables come before the tables that point at them; ties stay alphabetical.
    // A key that closes a cycle is marked deferred (table + '\0' + index) and added afterwards.
    function orderTablesByForeignKeys(tables) {
        var names = Object.keys(tables).sort();
        var lookup = {};
        names.forEach(function(name) { lookup[name.toLowerCase()] = name; });
        var state = {};
        var ordered = [];
        var deferred = {};

        function visit(name) {
            state[name] = 'visiting';
            var fks = tables[name].foreignKeys || [];
            for (var k = 0; k < fks.length; k++) {
                var target = lookup[String(fks[k].referencedTable || '').toLowerCase()];
                if (!target || target === name) continue;
                if (state[target] === 'visiting') {
                    deferred[name + '\u0000' + k] = true;
                } else if (!state[target]) {
                    visit(target);
                }
            }
            state[name] = 'done';
            ordered.push(name);
        }

        names.forEach(function(name) { if (!state[name]) visit(name); });
        return { names: ordered, deferred: deferred };
    }

    window.ExportModule = {

        /**
         * Export the ER diagram canvas as PNG via save dialog.
         */
        exportErAsPng: function() {
            var canvas = document.getElementById('er-canvas');
            if (!canvas || !window.__bridge) return;

            var er = window.ERDiagramModule;
            var savedHovered = er ? er.hoveredTable : null;
            var savedFocused = er ? er.focusedTable : null;
            if (er) {
                // Re-render without hover or focus highlights so the export is clean.
                er.hoveredTable = null;
                er.focusedTable = null;
                er.draw();
            }

            try {
                var exportCanvas = document.createElement('canvas');
                exportCanvas.width = canvas.width;
                exportCanvas.height = canvas.height;
                var ctx = exportCanvas.getContext('2d');

                var isDark = document.documentElement.getAttribute('data-theme') !== 'light';
                var panelBackground = getComputedStyle(document.documentElement).getPropertyValue('--bg-primary').trim();
                ctx.fillStyle = panelBackground || (isDark ? '#131821' : '#F5F7FB');
                ctx.fillRect(0, 0, exportCanvas.width, exportCanvas.height);
                ctx.drawImage(canvas, 0, 0);

                drawWatermark(ctx, exportCanvas.width, exportCanvas.height);

                var dataUrl = exportCanvas.toDataURL('image/png');
                var base64 = dataUrl.replace('data:image/png;base64,', '');
                window.__bridge.saveFile(JSON.stringify({
                    fileName: 'er-diagram.png',
                    content: base64,
                    encoding: 'base64'
                }));
            } finally {
                if (er) {
                    er.hoveredTable = savedHovered;
                    er.focusedTable = savedFocused;
                    er.draw();
                }
            }
        },

        /**
         * Export schema at a given version as JSON.
         */
        exportSchemaAsJson: function() {
            var state = window.AppHelpers ? window.AppHelpers.getState() : null;
            if (!state || !state.schemaVersions || !window.__bridge) return;

            var jsonStr = JSON.stringify(state.schemaVersions, null, 2);
            window.__bridge.saveFile(JSON.stringify({
                fileName: 'schema-versions.json',
                content: jsonStr,
                encoding: 'utf8'
            }));
        },

        /**
         * Export the current schema version as CREATE TABLE SQL statements.
         */
        exportSchemaAsSql: function(versionNum) {
            var state = window.AppHelpers ? window.AppHelpers.getState() : null;
            if (!state || !state.schemaVersions || !window.__bridge) return;

            var version;
            if (versionNum !== undefined) {
                version = state.schemaVersions.find(function(v) { return window.MigrationVersions.equals(v.version, versionNum); });
            } else {
                version = state.schemaVersions[state.schemaVersions.length - 1];
            }

            if (!version) return;

            var sql = '-- Schema at version ' + version.version + '\n\n';
            var order = orderTablesByForeignKeys(version.tables);
            var deferred = [];

            for (var i = 0; i < order.names.length; i++) {
                var name = order.names[i];
                var table = version.tables[name];
                var pk = primaryKeyColumns(table);
                var inlinePk = pk.length === 1;

                sql += 'CREATE TABLE ' + name + ' (\n';
                var lines = [];

                for (var j = 0; j < table.columns.length; j++) {
                    var col = table.columns[j];
                    var isPk = pk.indexOf(col.name) !== -1;
                    var parts = '    ' + col.name + ' ' + col.type;
                    if (isPk && inlinePk) parts += ' PRIMARY KEY';
                    if (!col.nullable && !(isPk && inlinePk)) parts += ' NOT NULL';
                    if (col.defaultValue) parts += ' DEFAULT ' + col.defaultValue;
                    lines.push(parts);
                }

                if (pk.length > 1) {
                    lines.push('    PRIMARY KEY (' + pk.join(', ') + ')');
                }

                for (var k = 0; k < table.foreignKeys.length; k++) {
                    var fk = table.foreignKeys[k];
                    var fkSql = 'FOREIGN KEY (' + fk.columns.join(', ') + ') REFERENCES ' + fk.referencedTable + '(' + fk.referencedColumns.join(', ') + ')';
                    if (order.deferred[name + '\u0000' + k]) {
                        deferred.push('ALTER TABLE ' + name + ' ADD ' + fkSql + ';\n');
                    } else {
                        lines.push('    ' + fkSql);
                    }
                }

                sql += lines.join(',\n');
                sql += '\n);\n\n';
            }

            if (deferred.length > 0) {
                sql += '-- Foreign keys between tables that reference each other\n' + deferred.join('') + '\n';
            }

            window.__bridge.saveFile(JSON.stringify({
                fileName: 'schema-v' + version.version + '.sql',
                content: sql,
                encoding: 'utf8'
            }));
        }
    };
})();
