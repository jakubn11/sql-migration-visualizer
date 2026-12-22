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

    // Relationship lines run GUTTER away from the tables, half the space between two of them,
    // and never closer than CLEARANCE to one they pass.
    const GUTTER = 20;
    const CLEARANCE = 8;
    const LANES = 5;
    const BEND_COST = 40;

    function distance(a, b) {
        return Math.abs(a.x - b.x) + Math.abs(a.y - b.y);
    }

    // The middle of each side of a table, and the point in the gutter a line leaves it through.
    function portsOf(table, lane) {
        const cx = table.x + table.width / 2;
        const cy = table.y + table.height / 2;
        const right = table.x + table.width;
        const bottom = table.y + table.height;
        return [
            { at: { x: right, y: cy }, gutter: { x: right + GUTTER + lane, y: cy }, horizontal: true },
            { at: { x: table.x, y: cy }, gutter: { x: table.x - GUTTER + lane, y: cy }, horizontal: true },
            { at: { x: cx, y: table.y }, gutter: { x: cx, y: table.y - GUTTER + lane }, horizontal: false },
            { at: { x: cx, y: bottom }, gutter: { x: cx, y: bottom + GUTTER + lane }, horizontal: false }
        ];
    }

    function straightPath(from, to) {
        let best = null;
        portsOf(from, 0).forEach(function(a) {
            portsOf(to, 0).forEach(function(b) {
                if (!best || distance(a.at, b.at) < distance(best[0], best[1])) best = [a.at, b.at];
            });
        });
        return best;
    }

    // The shortest path with the fewest bends from one table to another through the gutters:
    // Dijkstra over the points where gutter lines cross. Null when the tables leave no way through.
    function findPath(from, to, tables, columns, rows, lane) {
        const starts = portsOf(from, lane);
        // A table that references itself loops from its right side to its top.
        const ends = from === to ? [starts[2]] : portsOf(to, lane);
        const exits = from === to ? [starts[0]] : starts;
        const ports = exits.concat(ends);
        const sorted = function(values) { return Array.from(new Set(values)).sort(function(a, b) { return a - b; }); };
        const xs = sorted(columns.map(function(x) { return x - GUTTER + lane; }).concat(ports.map(function(p) { return p.gutter.x; })));
        const ys = sorted(rows.map(function(y) { return y - GUTTER + lane; }).concat(ports.map(function(p) { return p.gutter.y; })));
        const width = xs.length;

        // Which steps between neighbouring points a table blocks.
        const blockedRight = new Uint8Array(width * ys.length);
        const blockedDown = new Uint8Array(width * ys.length);
        tables.forEach(function(t) {
            const left = t.x - CLEARANCE, right = t.x + t.width + CLEARANCE;
            const top = t.y - CLEARANCE, bottom = t.y + t.height + CLEARANCE;
            for (let row = 0; row < ys.length; row++) {
                for (let col = 0; col < width; col++) {
                    const x = xs[col], y = ys[row];
                    if (y > top && y < bottom && x < right && xs[col + 1] > left) blockedRight[row * width + col] = 1;
                    if (x > left && x < right && y < bottom && ys[row + 1] > top) blockedDown[row * width + col] = 1;
                }
            }
        });

        // A state is a point and whether the line reached it horizontally (0) or vertically (1).
        const stateAt = function(port) {
            return (ys.indexOf(port.gutter.y) * width + xs.indexOf(port.gutter.x)) * 2 + (port.horizontal ? 0 : 1);
        };
        const costs = new Float64Array(width * ys.length * 2).fill(Infinity);
        const previous = new Int32Array(costs.length).fill(-1);
        const queue = [];
        const push = function(state, cost, cameFrom) {
            if (cost >= costs[state]) return;
            costs[state] = cost;
            previous[state] = cameFrom;
            let i = queue.length;
            queue.push([cost, state]);
            while (i > 0 && queue[(i - 1) >> 1][0] > cost) {
                const parent = (i - 1) >> 1;
                const swap = queue[i]; queue[i] = queue[parent]; queue[parent] = swap;
                i = parent;
            }
        };
        const pop = function() {
            const top = queue[0];
            const last = queue.pop();
            if (queue.length > 0) {
                queue[0] = last;
                for (let i = 0; ;) {
                    let least = i;
                    [2 * i + 1, 2 * i + 2].forEach(function(child) {
                        if (child < queue.length && queue[child][0] < queue[least][0]) least = child;
                    });
                    if (least === i) break;
                    const swap = queue[i]; queue[i] = queue[least]; queue[least] = swap;
                    i = least;
                }
            }
            return top;
        };

        exits.forEach(function(port) { push(stateAt(port), 0, -1); });
        let best = null;
        while (queue.length > 0) {
            const item = pop();
            const cost = item[0], state = item[1];
            if (cost > costs[state]) continue;
            if (best && cost >= best.cost) break;
            const point = state >> 1, axis = state & 1;
            const col = point % width, row = (point - col) / width;
            ends.forEach(function(port) {
                if (xs[col] !== port.gutter.x || ys[row] !== port.gutter.y) return;
                const total = cost + (axis === (port.horizontal ? 0 : 1) ? 0 : BEND_COST);
                if (!best || total < best.cost) best = { cost: total, state: state, port: port };
            });
            const step = function(next, nextAxis, length) {
                push(next * 2 + nextAxis, cost + length + (nextAxis === axis ? 0 : BEND_COST), state);
            };
            if (col + 1 < width && !blockedRight[point]) step(point + 1, 0, xs[col + 1] - xs[col]);
            if (col > 0 && !blockedRight[point - 1]) step(point - 1, 0, xs[col] - xs[col - 1]);
            if (row + 1 < ys.length && !blockedDown[point]) step(point + width, 1, ys[row + 1] - ys[row]);
            if (row > 0 && !blockedDown[point - width]) step(point - width, 1, ys[row] - ys[row - 1]);
        }
        if (!best) return null;

        const points = [best.port.at];
        let first = best.state;
        for (let state = best.state; state >= 0; state = previous[state]) {
            const point = state >> 1;
            points.unshift({ x: xs[point % width], y: ys[Math.floor(point / width)] });
            first = state;
        }
        points.unshift(exits.find(function(port) { return stateAt(port) === first; }).at);

        // Only the corners: a point between two others on one line adds nothing.
        return points.filter(function(p, i) {
            const a = points[i - 1], b = points[i + 1];
            return !a || !b || !((a.x === p.x && p.x === b.x) || (a.y === p.y && p.y === b.y));
        });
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

        // Draws [schema], one of state.schemaVersions.
        render: function(state, schema) {
            this.canvas = document.getElementById('er-canvas');
            this.ctx = this.canvas.getContext('2d');

            if (!schema) return;
            this.loadPersistedPositions(state);

            const versionNum = String(schema.version);
            this.currentVersion = versionNum;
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

            this.draw();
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
                canvas.style.cursor = 'grab';
            };

            canvas.onmouseup = function() {
                if (!self.panning) return;
                self.panning = false;
                canvas.style.cursor = 'grab';
            };

            canvas.onmouseleave = function() {
                self.panning = false;
                if (self.hoveredTable === null) return;
                self.hoveredTable = null;
                self.draw();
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
            this.routeRelationships();
        },

        // Gives every relationship a path of straight runs between the tables, so no line passes
        // behind a table it doesn't belong to. Paths move with the tables, not with pan or zoom.
        routeRelationships: function() {
            const byName = {};
            this.tables.forEach(function(table) { byName[table.name] = table; });
            this.relationships = this.relationships.filter(function(rel) { return byName[rel.from] && byName[rel.to]; });

            const unique = function(values) { return Array.from(new Set(values)).sort(function(a, b) { return a - b; }); };
            const columns = unique(this.tables.map(function(t) { return t.x; }));
            const rows = unique(this.tables.map(function(t) { return t.y; }));
            this.relationships.forEach((rel, index) => {
                // Neighbouring relationships run in lanes 4px apart instead of on top of each other.
                const lane = (index % LANES - Math.floor(LANES / 2)) * 4;
                rel.path = findPath(byName[rel.from], byName[rel.to], this.tables, columns, rows, lane)
                    || straightPath(byName[rel.from], byName[rel.to]);
            });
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
                pan: this.pan, zoom: this.zoom, hoveredTable: this.hoveredTable
            };
            Object.assign(this, {
                ctx: canvas.getContext('2d'), canvasWidth: bounds.width, canvasHeight: bounds.height,
                pan: { x: -bounds.x, y: -bounds.y }, zoom: 1, hoveredTable: null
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
            const activeTable = this.hoveredTable;
            const isHovered = this.hoveredTable === table.name;
            const isRelated = activeTable && this.relationships.some(
                r => (r.from === activeTable && r.to === table.name) ||
                     (r.to === activeTable && r.from === table.name)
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
            const activeTable = this.hoveredTable;
            const isActive = function(rel) { return activeTable !== null && (rel.from === activeTable || rel.to === activeTable); };
            const drawAll = (rels, highlighted) => rels.forEach(rel => this.drawRelationship(ctx, rel.path, highlighted));

            // The hovered table's own lines last, over the ones they cross.
            drawAll(this.relationships.filter(function(rel) { return !isActive(rel); }), false);
            drawAll(this.relationships.filter(isActive), true);
        },

        drawRelationship: function(ctx, path, highlighted) {
            const c = this.colors;
            const end = path[path.length - 1];
            const before = path[path.length - 2];
            ctx.strokeStyle = highlighted ? c.fkLineHover : c.fkLine;
            ctx.lineWidth = highlighted ? 2.5 : 1.5;

            ctx.beginPath();
            ctx.moveTo(path[0].x, path[0].y);
            for (let i = 1; i < path.length - 1; i++) {
                const run = Math.min(distance(path[i - 1], path[i]), distance(path[i], path[i + 1])) / 2;
                ctx.arcTo(path[i].x, path[i].y, path[i + 1].x, path[i + 1].y, Math.min(8, run));
            }
            ctx.lineTo(end.x, end.y);
            ctx.setLineDash(highlighted ? [] : [4, 4]);
            ctx.globalAlpha = highlighted ? 1 : 0.6;
            ctx.stroke();
            ctx.setLineDash([]);

            // Arrow at the referenced table
            const size = 6;
            const angle = Math.atan2(end.y - before.y, end.x - before.x);
            ctx.beginPath();
            [-1, 1].forEach(function(side) {
                ctx.moveTo(end.x, end.y);
                ctx.lineTo(end.x - size * Math.cos(angle + side * Math.PI / 6), end.y - size * Math.sin(angle + side * Math.PI / 6));
            });
            ctx.stroke();
            ctx.globalAlpha = 1;
        }
    };

    window.ERDiagramModule = ERDiagramModule;
})();
