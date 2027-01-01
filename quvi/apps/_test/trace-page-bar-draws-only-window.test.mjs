// Purpose: property — web_quvi TracePageBarDrawsOnlyWindowTest, moved with the screen: Trace's page bar draws number links only
// for the current page and two on each side, five at most. However many pages there are, it draws no more than five number
// links, and near the first and last pages the window folds into the range.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { pageBar } from '../admin/trace/trace-cells.js';

globalThis.DOMUtils = { escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;') };

function numbers(totalPages, current) {
    return [...pageBar({ number: current, totalPages }, '/admin/trace').matchAll(/>(\d+)<\/a>/g)].map(m => Number(m[1]));
}

test('쪽이 수만이어도 숫자 링크는 지금 쪽 앞뒤 둘씩이다', () => {
    assert.deepEqual(numbers(25000, 12000), [11999, 12000, 12001, 12002, 12003]);
});

test('처음 쪽 가까이에서는 창이 0 에서 접힌다', () => {
    assert.deepEqual(numbers(50, 0), [1, 2, 3]);
    assert.deepEqual(numbers(50, 1), [1, 2, 3, 4]);
});

test('끝 쪽 가까이에서는 창이 마지막 쪽에서 접힌다', () => {
    assert.deepEqual(numbers(50, 49), [48, 49, 50]);
    assert.deepEqual(numbers(50, 48), [47, 48, 49, 50]);
});

test('쪽이 하나면 쪽 줄이 없다', () => {
    assert.equal(pageBar({ number: 0, totalPages: 1 }, '/admin/trace').trim(), '');
});

test('쪽 링크는 쪽을 뺀 지금 주소에 쪽 하나를 덧붙인다 — 처음·앞·뒤·끝은 그 쪽으로', () => {
    const hrefs = [...pageBar({ number: 3, totalPages: 10 }, '/admin/trace?view=session&days=7').matchAll(/href="([^"]+)"/g)]
        .map(m => m[1].replace(/&amp;/g, '&'));
    assert.equal(hrefs[0], '/admin/trace?view=session&days=7&page=0');
    assert.equal(hrefs[1], '/admin/trace?view=session&days=7&page=2');
    assert.equal(hrefs.at(-2), '/admin/trace?view=session&days=7&page=4');
    assert.equal(hrefs.at(-1), '/admin/trace?view=session&days=7&page=9');
});
