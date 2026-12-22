/**
 * SQL Migration Visualizer — ER Diagram Module
 *
 * Canvas-based entity-relationship diagram showing tables as cards
 * with columns, and foreign key relationships as connecting lines.
 * Zoom is button-only (no wheel/drag gestures); hover highlights related tables.
 */
(function() {
    'use strict';

    // Text cut with an ellipsis to fit maxWidth in the context's current font.
    function fitText(ctx, text, maxWidth) {
        const value = String(text == null ? '' : text);
        if (ctx.measureText(value).width <= maxWidth) return value;
        let low = 0;
        let high = value.length;
        while (low < high) {
            const mid = Math.ceil((low + high) / 2);
            if (ctx.measureText(value.slice(0, mid) + '\u2026').width <= maxWidth) low = mid; else high = mid - 1;
        }
        return low > 0 ? value.slice(0, low) + '\u2026' : '\u2026';
    }

    const ERDiagramModule = {
        MIN_ZOOM: 0.3,
        MAX_ZOOM: 3,
        ZOOM_STEP: 1.2,
        FIT_MARGIN: 40,
        MAX_EXPORT_SIDE: 16000,
        MAX_EXPORT_PIXELS: 32000000,

        // State
        canvas: null,
        ctx: null,
        tables: [],
        relationships: [],
        pan: { x: 0, y: 0 },
        zoom: 1,
        viewTouched: false,
        panning: false,
        panStart: { x: 0, y: 0 },
        hoveredTable: null,
        focusedTable: null,
        animFrame: null,
        tablePositionsByVersion: {},
        currentVersion: null,
        resizeHandler: null,
        // The part of the canvas the floating panels cover; Fit and focus centre on the rest.
        insets: { left: 0, right: 0, top: 0, bottom: 0 },
        // Tables the shown version added or changed, outlined in the diagram.
        changeMarks: {},

        // Design tokens (read dynamically from CSS)
        colors: {},

        getThemeColors: function() {
            var s = getComputedStyle(document.documentElement);
            var g = function(v) { return s.getPropertyValue(v).trim(); };
            return {
                bg: g('--bg-primary') || '#1E1F22',
                cardBg: g('--bg-secondary') || '#2B2D30',
                cardBorder: g('--border-default') || '#393B40',
                cardBorderHover: g('--accent-primary') || '#4D78CC',
                cardHeader: g('--bg-tertiary') || '#313335',
                text: g('--text-primary') || '#BCBEC4',
                textSecondary: g('--text-secondary') || '#8C8E94',
                textMuted: g('--text-muted') || '#6F737A',
                accent: g('--accent-primary') || '#4D78CC',
                type: g('--sql-type') || '#4EC9B0',
                pk: g('--color-warning') || '#E8A838',
                fk: g('--accent-secondary') || '#6C5CE7',
                fkLine: g('--accent-secondary') || '#6C5CE7',
                added: g('--color-success') || '#5FB865',
                modified: g('--color-warning') || '#E8A838',
                fkLineHover: document.documentElement.getAttribute('data-theme') === 'light'
                    ? '#7C3AED' : '#C4B5FD',
                shadow: 'rgba(0,0,0,0.3)',
                gridDot: document.documentElement.getAttribute('data-theme') === 'light'
                    ? 'rgba(124,58,237,0.04)' : 'rgba(167,139,250,0.04)'
            };
        },

        render: function(state) {
            const versions = state.schemaVersions;
            this.canvas = document.getElementById('er-canvas');
            this.ctx = this.canvas.getContext('2d');

            if (!versions || versions.length === 0) return;
            this.loadPersistedPositions(state);

            const selectedVersion = document.getElementById('er-version').value;
            const schema = versions.find(v => window.MigrationVersions.equals(v.version, selectedVersion));
            if (!schema) return;
            const versionNum = String(schema.version);
            this.currentVersion = versionNum;
            this.focusedTable = state.ui && state.ui.erFocusTable ? state.ui.erFocusTable : null;
            this.changeMarks = {};
            const changes = schema.changesSummary;
            if (changes && schema.migrationFile) {
                (changes.tablesModified || []).forEach(name => { this.changeMarks[name] = 'modified'; });
                (changes.tablesAdded || []).forEach(name => { this.changeMarks[name] = 'added'; });
            }

            // Setup canvas
            this.colors = this.getThemeColors();
            this.resizeCanvas();
            this.setupEvents();

            // Layout tables
            this.layoutTables(schema, versionNum);

            // Find relationships
            this.findRelationships(schema);

            // Draw
            if (this.focusedTable) {
                this.focusTable(this.focusedTable);
            } else {
                this.draw();
            }
        },

        // Re-read the theme's colours and repaint, for a theme switch in the IDE.
        applyTheme: function() {
            this.colors = this.getThemeColors();
            if (this.ctx && this.tables.length > 0) this.draw();
        },

        resizeCanvas: function() {
            // Read the canvas's own CSS-laid-out size, not the parent's bounding
            // rect. The parent rect can include scrollbar space and stale
            // dimensions during layout transitions, both of which produce a
            // drawing buffer wider than the visible area and a horizontal
            // scrollbar. Letting CSS (`width: 100%; flex: 1`) drive display
            // size and only matching the drawing buffer to it avoids the cycle.
            const rect = this.canvas.getBoundingClientRect();
            const dpr = window.devicePixelRatio || 1;
            const cssWidth = Math.max(1, Math.round(rect.width));
            const cssHeight = Math.max(1, Math.round(rect.height));

            this.ctx.setTransform(1, 0, 0, 1, 0, 0);
            this.canvas.width = cssWidth * dpr;
            this.canvas.height = cssHeight * dpr;
            this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

            this.canvasWidth = cssWidth;
            this.canvasHeight = cssHeight;
        },

        setInsets: function(insets) {
            const next = {
                left: Math.max(0, Math.round(insets.left || 0)),
                right: Math.max(0, Math.round(insets.right || 0)),
                top: Math.max(0, Math.round(insets.top || 0)),
                bottom: Math.max(0, Math.round(insets.bottom || 0))
            };
            const changed = ['left', 'right', 'top', 'bottom'].some(k => next[k] !== this.insets[k]);
            this.insets = next;
            if (changed && this.ctx && this.tables.length > 0) {
                this.resizeCanvas();
                if (this.viewTouched) this.draw(); else this.fitToView();
            }
        },

        // The open part of the stage, in canvas pixels. Panels that would leave it too
        // small to show anything are ignored.
        viewport: function() {
            let left = this.insets.left;
            let right = this.insets.right;
            if (this.canvasWidth - left - right < 240) { left = 0; right = 0; }
            let top = this.insets.top;
            let bottom = this.insets.bottom;
            if (this.canvasHeight - top - bottom < 160) { top = 0; bottom = 0; }
            return { x: left, y: top, width: this.canvasWidth - left - right, height: this.canvasHeight - top - bottom };
        },

        clampZoom: function(zoom) {
            // A schema too large to fit at MIN_ZOOM can be zoomed out as far as Fit needs.
            return Math.max(Math.min(this.MIN_ZOOM, this.fitZoom()), Math.min(this.MAX_ZOOM, zoom));
        },

        // The tables' bounding box with FIT_MARGIN around it, in diagram units.
        contentBounds: function() {
            const m = this.FIT_MARGIN;
            const minX = Math.min(...this.tables.map(t => t.x)) - m;
            const minY = Math.min(...this.tables.map(t => t.y)) - m;
            return {
                x: minX,
                y: minY,
                width: Math.max(...this.tables.map(t => t.x + t.width)) + m - minX,
                height: Math.max(...this.tables.map(t => t.y + t.height)) + m - minY
            };
        },

        fitZoom: function() {
            if (this.tables.length === 0) return 1;
            const bounds = this.contentBounds();
            const view = this.viewport();
            return Math.min(view.width / bounds.width, view.height / bounds.height, 1.2);
        },

        updateZoomDisplay: function() {
            const zoomLabel = document.getElementById('er-zoom-level');
            if (zoomLabel) {
                zoomLabel.textContent = Math.round(this.zoom * 100) + '%';
            }
        },

        zoomToPoint: function(targetZoom, anchorX, anchorY) {
            const clampedZoom = this.clampZoom(targetZoom);
            if (clampedZoom === this.zoom) {
                this.updateZoomDisplay();
                return;
            }

            this.viewTouched = true;
            this.pan.x = anchorX - (anchorX - this.pan.x) * (clampedZoom / this.zoom);
            this.pan.y = anchorY - (anchorY - this.pan.y) * (clampedZoom / this.zoom);
            this.zoom = clampedZoom;

            this.updateZoomDisplay();
            this.draw();
        },

        zoomBy: function(factor, anchorX, anchorY) {
            const centerX = anchorX != null ? anchorX : this.canvasWidth / 2;
            const centerY = anchorY != null ? anchorY : this.canvasHeight / 2;
            this.zoomToPoint(this.zoom * factor, centerX, centerY);
        },

        setupEvents: function() {
            const canvas = this.canvas;
            const self = this;

            // Pan via click-drag is allowed (the user can move around the
            // diagram); table dragging and wheel zoom remain disabled — zoom
            // stays button-only for predictability on trackpads.
            canvas.onwheel = null;

            canvas.onmousedown = function(e) {
                if (e.button !== 0) return;
                self.panning = true;
                self.panStart = { x: e.clientX - self.pan.x, y: e.clientY - self.pan.y };
                canvas.style.cursor = 'grabbing';
            };

            canvas.onmousemove = function(e) {
                if (self.panning) {
                    self.viewTouched = true;
                    self.pan.x = e.clientX - self.panStart.x;
                    self.pan.y = e.clientY - self.panStart.y;
                    self.draw();
                    return;
                }
                const pointer = self.getWorldPoint(e.offsetX, e.offsetY);
                const hoveredTable = self.findTableAt(pointer.x, pointer.y);
                const hovered = hoveredTable ? hoveredTable.name : null;
                if (hovered !== self.hoveredTable) {
                    self.hoveredTable = hovered;
                    self.draw();
                }
                canvas.style.cursor = hovered ? 'pointer' : 'grab';
            };

            canvas.onmouseup = function() {
                if (!self.panning) return;
                self.panning = false;
                canvas.style.cursor = self.hoveredTable ? 'pointer' : 'grab';
            };

            canvas.onmouseleave = function() {
                self.panning = false;
                self.hoveredTable = null;
            };

            const zoomInButton = document.getElementById('btn-er-zoom-in');
            const zoomOutButton = document.getElementById('btn-er-zoom-out');
            if (zoomInButton) {
                zoomInButton.onclick = function() {
                    self.zoomBy(self.ZOOM_STEP);
                };
            }
            if (zoomOutButton) {
                zoomOutButton.onclick = function() {
                    self.zoomBy(1 / self.ZOOM_STEP);
                };
            }

            // Fit to view button
            document.getElementById('btn-er-reset').onclick = function() {
                self.viewTouched = false;
                self.fitToView();
            };

            // Handle resize
            if (self.resizeHandler) {
                window.removeEventListener('resize', self.resizeHandler);
            }
            self.resizeHandler = function() {
                self.resizeCanvas();
                if (self.viewTouched) self.draw(); else self.fitToView();
            };
            window.addEventListener('resize', self.resizeHandler);
        },

        layoutTables: function(schema, versionNum) {
            const tableNames = Object.keys(schema.tables).sort();
            this.tables = [];
            const versionKey = String(versionNum);
            const storedPositions = this.tablePositionsByVersion[versionKey] || {};

            // Card dimensions
            const cardWidth = 200;
            const headerHeight = 28;
            const rowHeight = 20;
            const padding = 12;
            const gap = 40;
            const minRowHeight = 180;

            // Grid layout (use setting if provided, otherwise auto)
            var settingsState = window.AppHelpers ? window.AppHelpers.getState().settings : null;
            var configuredCols = settingsState ? settingsState.erLayoutColumns : 0;
            const cols = configuredCols > 0 ? configuredCols : Math.max(1, Math.ceil(Math.sqrt(tableNames.length)));
            const startX = 40;
            const startY = 40;

            // Each row starts below the tallest card of the row above. A fixed row pitch
            // let any table taller than the pitch (10+ columns) run into the next row.
            const bodyPaddingY = padding / 2;
            const heights = tableNames.map(name =>
                headerHeight + bodyPaddingY + schema.tables[name].columns.length * rowHeight + bodyPaddingY
            );
            const rowTops = [];
            let nextRowTop = startY;
            for (let rowStart = 0; rowStart < tableNames.length; rowStart += cols) {
                rowTops.push(nextRowTop);
                const rowHeights = heights.slice(rowStart, rowStart + cols);
                nextRowTop += Math.max(minRowHeight, ...rowHeights) + gap;
            }

            tableNames.forEach((name, index) => {
                const table = schema.tables[name];
                const col = index % cols;
                const row = Math.floor(index / cols);
                const height = heights[index];

                const defaultX = startX + col * (cardWidth + gap);
                const defaultY = rowTops[row];
                const saved = storedPositions[name];
                const x = saved ? saved.x : defaultX;
                const y = saved ? saved.y : defaultY;

                this.tables.push({
                    name: name,
                    columns: table.columns,
                    primaryKey: table.primaryKey,
                    foreignKeys: table.foreignKeys,
                    x: x,
                    y: y,
                    width: cardWidth,
                    height: height,
                    headerHeight: headerHeight,
                    rowHeight: rowHeight,
                    bodyPaddingY: bodyPaddingY
                });
            });

            // Centre the tables until the user pans or zooms; after that a refresh or
            // another migration keeps their view, and Fit hands it back.
            if (!this.viewTouched) this.fitToView();
        },

        findRelationships: function(schema) {
            this.relationships = [];

            for (const tableName of Object.keys(schema.tables)) {
                const table = schema.tables[tableName];
                for (const fk of table.foreignKeys) {
                    this.relationships.push({
                        from: tableName,
                        fromColumns: fk.columns,
                        to: fk.referencedTable,
                        toColumns: fk.referencedColumns
                    });
                }
            }
        },

        fitToView: function() {
            if (this.tables.length === 0) return;

            const bounds = this.contentBounds();
            const view = this.viewport();
            this.zoom = this.fitZoom();
            this.pan.x = view.x + (view.width - bounds.width * this.zoom) / 2 - bounds.x * this.zoom;
            this.pan.y = view.y + (view.height - bounds.height * this.zoom) / 2 - bounds.y * this.zoom;

            this.updateZoomDisplay();
            this.draw();
        },

        focusTable: function(tableName) {
            const target = this.tables.find(t => t.name === tableName);
            if (!target) {
                this.draw();
                return;
            }

            const view = this.viewport();
            this.zoom = this.clampZoom(Math.max(this.zoom, 1));
            this.pan.x = view.x + view.width / 2 - (target.x + target.width / 2) * this.zoom;
            this.pan.y = view.y + view.height / 2 - (target.y + target.height / 2) * this.zoom;
            this.updateZoomDisplay();
            this.draw();
        },

        getWorldPoint: function(offsetX, offsetY) {
            return {
                x: (offsetX - this.pan.x) / this.zoom,
                y: (offsetY - this.pan.y) / this.zoom
            };
        },

        findTableAt: function(worldX, worldY) {
            for (let i = this.tables.length - 1; i >= 0; i--) {
                const table = this.tables[i];
                if (worldX >= table.x && worldX <= table.x + table.width &&
                    worldY >= table.y && worldY <= table.y + table.height) {
                    return table;
                }
            }
            return null;
        },

        loadPersistedPositions: function(state) {
            var settings = state && state.settings ? state.settings : null;
            var persisted = settings && settings.erTablePositions ? settings.erTablePositions : {};
            if (!persisted) return;

            for (const versionKey of Object.keys(persisted)) {
                if (!this.tablePositionsByVersion[versionKey]) {
                    this.tablePositionsByVersion[versionKey] = persisted[versionKey];
                }
            }
        },

        draw: function() {
            const ctx = this.ctx;
            const c = this.colors;

            // Clear
            ctx.clearRect(0, 0, this.canvasWidth, this.canvasHeight);
            ctx.fillStyle = c.bg;
            ctx.fillRect(0, 0, this.canvasWidth, this.canvasHeight);

            // Draw grid dots (if enabled in settings)
            var settings = window.AppHelpers ? window.AppHelpers.getState().settings : null;
            if (!settings || settings.erShowGrid !== false) {
                this.drawGrid(ctx);
            }

            ctx.save();
            ctx.translate(this.pan.x, this.pan.y);
            ctx.scale(this.zoom, this.zoom);

            // Draw relationships (lines behind)
            this.drawRelationships(ctx);

            // Draw table cards
            for (const table of this.tables) {
                this.drawTable(ctx, table);
            }

            ctx.restore();
        },

        /**
         * The whole diagram on a canvas of its own, whatever part of it is on screen: every table
         * at [scale] pixels per unit, less when that would make an image too large to encode.
         */
        renderToCanvas: function(scale) {
            if (this.tables.length === 0) return null;
            const bounds = this.contentBounds();
            const fitted = Math.min(
                scale,
                this.MAX_EXPORT_SIDE / Math.max(bounds.width, bounds.height),
                Math.sqrt(this.MAX_EXPORT_PIXELS / (bounds.width * bounds.height))
            );
            const canvas = document.createElement('canvas');
            canvas.width = Math.round(bounds.width * fitted);
            canvas.height = Math.round(bounds.height * fitted);

            const onScreen = {
                ctx: this.ctx, canvasWidth: this.canvasWidth, canvasHeight: this.canvasHeight,
                pan: this.pan, zoom: this.zoom, hoveredTable: this.hoveredTable, focusedTable: this.focusedTable
            };
            Object.assign(this, {
                ctx: canvas.getContext('2d'), canvasWidth: bounds.width, canvasHeight: bounds.height,
                pan: { x: -bounds.x, y: -bounds.y }, zoom: 1, hoveredTable: null, focusedTable: null
            });
            try {
                this.ctx.scale(fitted, fitted);
                this.draw();
            } finally {
                Object.assign(this, onScreen);
            }
            return { canvas: canvas, scale: fitted };
        },

        drawGrid: function(ctx) {
            let gridSize = 20 * this.zoom;
            // Zoomed far out, thousands of dots would merge into a haze.
            while (gridSize < 6) gridSize *= 2;
            const offsetX = this.pan.x % gridSize;
            const offsetY = this.pan.y % gridSize;

            ctx.fillStyle = this.colors.gridDot;
            for (let x = offsetX; x < this.canvasWidth; x += gridSize) {
                for (let y = offsetY; y < this.canvasHeight; y += gridSize) {
                    ctx.beginPath();
                    ctx.arc(x, y, 0.8, 0, Math.PI * 2);
                    ctx.fill();
                }
            }
        },

        drawTable: function(ctx, table) {
            const c = this.colors;
            const activeTable = this.hoveredTable || this.focusedTable;
            const isFocused = this.focusedTable === table.name;
            const isHovered = this.hoveredTable === table.name || isFocused;
            const isRelated = activeTable && this.relationships.some(
                r => (r.from === activeTable && r.to === table.name) ||
                     (r.to === activeTable && r.from === table.name) ||
                     r.from === table.name || r.to === table.name
            );

            const x = table.x;
            const y = table.y;
            const w = table.width;
            const h = table.height;
            const r = 10;

            // Shadow
            if (isHovered) {
                ctx.shadowColor = 'rgba(77, 120, 204, 0.4)';
                ctx.shadowBlur = 16;
                ctx.shadowOffsetY = 4;
            } else {
                ctx.shadowColor = c.shadow;
                ctx.shadowBlur = 8;
                ctx.shadowOffsetY = 2;
            }

            // Card background
            ctx.beginPath();
            ctx.moveTo(x + r, y);
            ctx.lineTo(x + w - r, y);
            ctx.arcTo(x + w, y, x + w, y + r, r);
            ctx.lineTo(x + w, y + h - r);
            ctx.arcTo(x + w, y + h, x + w - r, y + h, r);
            ctx.lineTo(x + r, y + h);
            ctx.arcTo(x, y + h, x, y + h - r, r);
            ctx.lineTo(x, y + r);
            ctx.arcTo(x, y, x + r, y, r);
            ctx.closePath();

            ctx.fillStyle = c.cardBg;
            ctx.fill();
            ctx.shadowColor = 'transparent';

            // Header
            ctx.save();
            ctx.beginPath();
            ctx.moveTo(x + r, y);
            ctx.lineTo(x + w - r, y);
            ctx.arcTo(x + w, y, x + w, y + r, r);
            ctx.lineTo(x + w, y + table.headerHeight);
            ctx.lineTo(x, y + table.headerHeight);
            ctx.lineTo(x, y + r);
            ctx.arcTo(x, y, x + r, y, r);
            ctx.closePath();
            ctx.fillStyle = c.cardHeader;
            ctx.fill();
            ctx.restore();

            // Header divider
            ctx.beginPath();
            ctx.moveTo(x, y + table.headerHeight);
            ctx.lineTo(x + w, y + table.headerHeight);
            ctx.strokeStyle = c.cardBorder;
            ctx.lineWidth = 1;
            ctx.stroke();

            // Border — stroked last so the header fill can't paint over its inner
            // half. A canvas stroke straddles the path, so filling the header
            // afterwards clipped the hover border to 1px around the title while the
            // rest of the card kept the full 2px.
            ctx.beginPath();
            ctx.moveTo(x + r, y);
            ctx.lineTo(x + w - r, y);
            ctx.arcTo(x + w, y, x + w, y + r, r);
            ctx.lineTo(x + w, y + h - r);
            ctx.arcTo(x + w, y + h, x + w - r, y + h, r);
            ctx.lineTo(x + r, y + h);
            ctx.arcTo(x, y + h, x, y + h - r, r);
            ctx.lineTo(x, y + r);
            ctx.arcTo(x, y, x + r, y, r);
            ctx.closePath();
            const mark = this.changeMarks[table.name];
            const markColor = mark === 'added' ? c.added : mark === 'modified' ? c.modified : null;
            ctx.strokeStyle = isHovered ? c.cardBorderHover
                : (isRelated && activeTable ? c.fkLineHover : (markColor || c.cardBorder));
            ctx.lineWidth = isHovered || markColor ? 2 : 1;
            ctx.stroke();

            let tagWidth = 0;
            if (markColor) {
                const tag = mark === 'added' ? 'new' : 'changed';
                ctx.font = '600 10px Inter, sans-serif';
                ctx.fillStyle = markColor;
                ctx.textAlign = 'right';
                ctx.textBaseline = 'middle';
                ctx.fillText(tag, x + w - 10, y + table.headerHeight / 2);
                tagWidth = ctx.measureText(tag).width + 8;
                ctx.textAlign = 'left';
            }

            // Table name
            ctx.font = 'bold 12px Inter, sans-serif';
            ctx.fillStyle = isHovered ? c.accent : c.text;
            ctx.textBaseline = 'middle';
            ctx.fillText(fitText(ctx, table.name, w - 20 - tagWidth), x + 10, y + table.headerHeight / 2);

            // Columns
            for (let i = 0; i < table.columns.length; i++) {
                const col = table.columns[i];
                const cy = y + table.headerHeight + table.bodyPaddingY + i * table.rowHeight + table.rowHeight / 2;

                // When a row is too long, the type keeps at least 45% of it and the name and its badges the rest.
                var isPk = col.isPrimaryKey || (table.primaryKey && table.primaryKey.includes(col.name));
                const isFk = table.foreignKeys.some(fk => fk.columns.includes(col.name));
                const inner = w - 20;
                ctx.font = 'bold 8px Inter, sans-serif';
                const badgesWidth = (isPk ? ctx.measureText('PK').width + 6 : 0) + (isFk ? ctx.measureText('FK').width + 6 : 0);
                ctx.font = '11px "JetBrains Mono", monospace';
                const nameFullWidth = ctx.measureText(col.name).width;
                const typeText = fitText(ctx, col.type, Math.max(inner * 0.45, inner - nameFullWidth - badgesWidth - 16));
                const typeWidth = ctx.measureText(typeText).width;
                const nameText = fitText(ctx, col.name, Math.max(24, inner - typeWidth - badgesWidth - 16));

                // Column name
                ctx.fillStyle = c.text;
                ctx.textAlign = 'left';
                ctx.fillText(nameText, x + 10, cy);

                // Measure column name width for badge positioning
                var colNameWidth = ctx.measureText(nameText).width;
                var badgeX = x + 10 + colNameWidth + 8;

                // PK indicator
                if (isPk) {
                    ctx.font = 'bold 8px Inter, sans-serif';
                    ctx.fillStyle = c.pk;
                    ctx.textAlign = 'left';
                    ctx.fillText('PK', badgeX, cy);
                    badgeX += ctx.measureText('PK').width + 6;
                }

                // FK indicator
                if (isFk) {
                    ctx.font = 'bold 8px Inter, sans-serif';
                    ctx.fillStyle = c.fk;
                    ctx.textAlign = 'left';
                    ctx.fillText('FK', badgeX, cy);
                }

                // Column type (right-aligned)
                ctx.font = '11px "JetBrains Mono", monospace';
                ctx.fillStyle = c.type;
                ctx.textAlign = 'right';
                ctx.fillText(typeText, x + w - 10, cy);

                ctx.textAlign = 'left';
            }
        },

        drawRelationships: function(ctx) {
            const c = this.colors;
            const activeTable = this.hoveredTable || this.focusedTable;

            for (const rel of this.relationships) {
                const fromTable = this.tables.find(t => t.name === rel.from);
                const toTable = this.tables.find(t => t.name === rel.to);
                if (!fromTable || !toTable) continue;

                const isHighlighted = activeTable === rel.from || activeTable === rel.to;

                // Calculate connection points
                const fromCenterX = fromTable.x + fromTable.width / 2;
                const fromCenterY = fromTable.y + fromTable.height / 2;
                const toCenterX = toTable.x + toTable.width / 2;
                const toCenterY = toTable.y + toTable.height / 2;

                // Determine exit/entry sides
                let fromX, fromY, toX, toY;

                if (Math.abs(fromCenterX - toCenterX) > Math.abs(fromCenterY - toCenterY)) {
                    // Horizontal connection
                    if (fromCenterX < toCenterX) {
                        fromX = fromTable.x + fromTable.width;
                        toX = toTable.x;
                    } else {
                        fromX = fromTable.x;
                        toX = toTable.x + toTable.width;
                    }
                    fromY = fromCenterY;
                    toY = toCenterY;
                } else {
                    // Vertical connection
                    if (fromCenterY < toCenterY) {
                        fromY = fromTable.y + fromTable.height;
                        toY = toTable.y;
                    } else {
                        fromY = fromTable.y;
                        toY = toTable.y + toTable.height;
                    }
                    fromX = fromCenterX;
                    toX = toCenterX;
                }

                // Draw curved line
                ctx.beginPath();
                ctx.moveTo(fromX, fromY);

                const midX = (fromX + toX) / 2;
                const midY = (fromY + toY) / 2;

                if (Math.abs(fromX - toX) > Math.abs(fromY - toY)) {
                    ctx.bezierCurveTo(midX, fromY, midX, toY, toX, toY);
                } else {
                    ctx.bezierCurveTo(fromX, midY, toX, midY, toX, toY);
                }

                ctx.strokeStyle = isHighlighted ? c.fkLineHover : c.fkLine;
                ctx.lineWidth = isHighlighted ? 2.5 : 1.5;
                ctx.setLineDash(isHighlighted ? [] : [4, 4]);
                ctx.globalAlpha = isHighlighted ? 1 : 0.5;
                ctx.stroke();
                ctx.setLineDash([]);
                ctx.globalAlpha = 1;

                // Arrow at destination
                const arrowSize = 6;
                const angle = Math.atan2(toY - midY, toX - midX);
                ctx.beginPath();
                ctx.moveTo(toX, toY);
                ctx.lineTo(
                    toX - arrowSize * Math.cos(angle - Math.PI / 6),
                    toY - arrowSize * Math.sin(angle - Math.PI / 6)
                );
                ctx.moveTo(toX, toY);
                ctx.lineTo(
                    toX - arrowSize * Math.cos(angle + Math.PI / 6),
                    toY - arrowSize * Math.sin(angle + Math.PI / 6)
                );
                ctx.strokeStyle = isHighlighted ? c.fkLineHover : c.fkLine;
                ctx.lineWidth = isHighlighted ? 2.5 : 1.5;
                ctx.globalAlpha = isHighlighted ? 1 : 0.6;
                ctx.stroke();
                ctx.globalAlpha = 1;
            }
        }
    };

    window.ERDiagramModule = ERDiagramModule;
})();
