// Purpose: invariant — the notice under the chart kit's table counts the rows the table drew, not the rows it received, and stands
// there whenever the result has more rows than those. The copy the server puts in the HTML download draws the same table.
//
// Rule: CR-I31
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const KITS = ['../_kit/report-kit.js', '../../quvi-data/src/main/resources/report-html/report-kit.js'];

const rows = (count) => Array.from({ length: count }, (_, i) => ({ branch: 'b' + i, amt: i }));

for (const file of KITS) {
    const window = {};
    new Function('window', 'document', fs.readFileSync(new URL(file, import.meta.url), 'utf8'))(window, {});

    function drawn(opts) {
        const html = window.quvi.chart.table({ innerHTML: '' }, opts).innerHTML;
        const notice = html.match(/data-qv="notice"[^>]*>([^<]*)</);
        return [html.match(/<tr>/g).length - 1, notice && notice[1]];
    }

    test('a cut result is said to show the rows drawn, of all it has: ' + file, () => {
        const cut = { rows: rows(1000), rowCount: 5000, truncated: true };
        assert.deepEqual(drawn({ rows: cut }), [10, 'Showing the first 10 of 5,000 rows']);
        assert.deepEqual(drawn({ rows: cut, top: 1000 }), [1000, 'Showing the first 1,000 of 5,000 rows']);
    });

    test('a cut result whose total is unknown never gives the rows received as the total: ' + file, () => {
        assert.deepEqual(drawn({ rows: rows(1000), truncated: true }), [10, 'Showing the first 10 rows']);
    });

    test('a whole result longer than the table says so, and one that fits says nothing: ' + file, () => {
        assert.deepEqual(drawn({ rows: rows(12) }), [10, 'Showing the first 10 of 12 rows']);
        assert.deepEqual(drawn({ rows: rows(12), top: 5 }), [5, 'Showing the first 5 of 12 rows']);
        assert.deepEqual(drawn({ rows: rows(10) }), [10, null]);
    });
}
