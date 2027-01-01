// Purpose: invariant — 행은 그 어디에서 끌어도 움직인다: 행 안의 링크에서 시작한 끌기도 행을 끌고, 입력·스위치·button 에서 시작한 끌기만 거절한다.
// Rule: LF-C3
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 폴더는 REST 대신 호스트의 ReadResources(area dbSources, view folders)로 읽는다.
// 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { domUtils } from './query-guard-tools.mjs';
import { db, host } from './db-sources-page.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.CSS = { escape: s => String(s) };
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
globalThis.DOMUtils = domUtils();
globalThis.localStorage = { getItem: () => null, setItem() {} };
globalThis.requestAnimationFrame = () => 0;
db.folders = [{ id: 'team', name: 'Team', itemIds: [] }];
await host.connect();

const { listFolders } = await import('../admin/operations/list-folders.js');
const { createApi } = await import('../admin/core/list-folders-api.js');
const folders = listFolders({ api: createApi('/api/list-folders/db-source'), collapseKey: 'k', colspan: 3, rowSelector: 'tr[data-id]',
    rowId: tr => tr.dataset.id, nameOf: id => id, onChange() {} });
await folders.load();

const idOf = x => x.id;
const rowsHtml = rows => rows.map(r => `<tr data-id="${r.id}"><td><a href="/x" class="link">${r.id}</a>`
    + `<button type="button" class="plain">b</button><input type="checkbox" class="check"></td></tr>`).join('');
doc.body.innerHTML = '<table><tbody id="rows"></tbody></table>';
const tbody = doc.getElementById('rows');
tbody.innerHTML = folders.html([{ id: 'a' }], { idOf, filtered: false, rowsHtml });
folders.wire(tbody);

function startDrag(selector) {
    const calls = { cleared: 0, data: {} };
    const dataTransfer = { clearData: () => { calls.cleared++; }, setData: (type, value) => { calls.data[type] = value; }, setDragImage() {} };
    const target = doc.querySelector(selector);
    let prevented = false;
    return doc.dispatch('dragstart', target, { dataTransfer, preventDefault() { prevented = true; } }).then(() => ({ ...calls, prevented }));
}

test('행 안의 링크에서 시작한 끌기는 거절되지 않고, 브라우저가 실은 링크 주소를 비우고 행을 싣는다', async () => {
    const r = await startDrag('tr[data-id="a"] a.link');
    assert.equal(r.prevented, false);
    assert.equal(r.cleared, 1);
    assert.equal(r.data['text/plain'], 'a');
});

test('입력·스위치·다른 button 에서 시작한 끌기는 거절한다', async () => {
    for (const sel of ['tr[data-id="a"] input.check', 'tr[data-id="a"] button.plain']) {
        const r = await startDrag(sel);
        assert.equal(r.prevented, true, sel);
        assert.equal(r.data['text/plain'], undefined, sel);
    }
});
