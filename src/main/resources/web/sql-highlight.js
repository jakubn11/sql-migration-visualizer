/**
 * SQL Migration Visualizer — SQL Syntax Highlighter
 *
 * Lightweight single-pass SQL tokenizer that returns HTML with
 * <span class="sql-*"> wrappers for syntax highlighting.
 */
(function() {
    'use strict';

    var CODE_TOKENS = /(?<![.\w])(\d+\.?\d*)\b|\b(INTEGER|TEXT|REAL|BLOB|NUMERIC|BOOLEAN|VARCHAR|BIGINT|SMALLINT|FLOAT|DOUBLE|DATE|TIMESTAMP|DATETIME|CHAR|DECIMAL|CLOB|NVARCHAR|NCHAR|INT)\b|\b(CREATE|TABLE|ALTER|ADD|COLUMN|DROP|IF|NOT|EXISTS|NULL|DEFAULT|PRIMARY|KEY|FOREIGN|REFERENCES|RENAME|TO|UNIQUE|CHECK|CONSTRAINT|INSERT|UPDATE|DELETE|SELECT|FROM|WHERE|AND|OR|INDEX|ON|BEGIN|COMMIT|ROLLBACK|SET|VALUES|INTO|CASCADE|RESTRICT|NO|ACTION|AUTOINCREMENT|REPLACE|ABORT|FAIL|IGNORE|ASC|DESC|ORDER|BY|GROUP|HAVING|LIMIT|OFFSET|UNION|ALL|DISTINCT|AS|JOIN|LEFT|RIGHT|INNER|OUTER|CROSS|NATURAL|USING|IN|BETWEEN|LIKE|GLOB|IS|CASE|WHEN|THEN|ELSE|END|CAST|WITH|RECURSIVE|VACUUM|REINDEX|ANALYZE|EXPLAIN|PRAGMA|ATTACH|DETACH)\b/gi;

    function escapeHtml(text) {
        return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    }

    function span(kind, text) {
        return '<span class="sql-' + kind + '">' + escapeHtml(text) + '</span>';
    }

    function highlightCode(text) {
        return escapeHtml(text).replace(CODE_TOKENS, function(m, number, type) {
            return '<span class="sql-' + (number ? 'number' : type ? 'type' : 'keyword') + '">' + m + '</span>';
        });
    }

    window.SqlHighlighter = {
        // One pass over the text: a comment ends at its own terminator and a string at its
        // closing quote, so an apostrophe in a comment or `--` in a string stays what it is.
        highlight: function(sql) {
            if (!sql) return '';
            var out = '';
            var codeStart = 0;
            var i = 0;
            var n = sql.length;
            while (i < n) {
                var ch = sql.charAt(i);
                var next = sql.charAt(i + 1);
                var end = -1;
                var kind = null;
                if (ch === '-' && next === '-') {
                    end = sql.indexOf('\n', i);
                    if (end === -1) end = n;
                    kind = 'comment';
                } else if (ch === '/' && next === '*') {
                    end = sql.indexOf('*/', i + 2);
                    end = end === -1 ? n : end + 2;
                    kind = 'comment';
                } else if (ch === "'") {
                    end = i + 1;
                    while (end < n) {
                        if (sql.charAt(end) === "'") {
                            if (sql.charAt(end + 1) === "'") { end += 2; continue; }
                            end += 1;
                            break;
                        }
                        end += 1;
                    }
                    if (end > n) end = n;
                    kind = 'string';
                }
                if (kind) {
                    out += highlightCode(sql.slice(codeStart, i)) + span(kind, sql.slice(i, end));
                    i = end;
                    codeStart = end;
                } else {
                    i += 1;
                }
            }
            return out + highlightCode(sql.slice(codeStart));
        }
    };
})();
