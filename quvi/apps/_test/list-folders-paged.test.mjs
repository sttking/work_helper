// Purpose: invariant — 쪽으로 나뉜 목록에서 목록 전체에 걸쳐 빈 폴더는 첫 쪽에 머리와 놓을 자리를 세운다(어느 쪽에도 행이 없어 그대로
// 두면 처음 넣을 자리가 없다). 다른 쪽에는 그 쪽에 행이 있는 폴더만 서고, 건수는 쪽 밖까지 센다. 필터를 걸면 빈 폴더는 어디에도 서지 않는다.
// Rule: LF-C3
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 폴더는 REST 대신 호스트의 ReadResources(area dbSources, view folders)로 읽는다.
// 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { domUtils } from './query-guard-tools.mjs';
import { db, host } from './db-sources-page.mjs';

globalThis.document = new MiniDocument();
globalThis.window = globalThis;
globalThis.CSS = { escape: s => String(s) };
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
globalThis.DOMUtils = domUtils();
globalThis.localStorage = { getItem: () => null, setItem() {} };
db.folders = [{ id: 'empty', name: 'Empty', itemIds: [] }, { id: 'team', name: 'Team', itemIds: ['c'] }];
await host.connect();

const { listFolders } = await import('../admin/operations/list-folders.js');
const { createApi } = await import('../admin/core/list-folders-api.js');
const folders = listFolders({ api: createApi('/api/list-folders/db-source'), collapseKey: 'k', colspan: 3, rowSelector: 'tr[data-id]',
    rowId: tr => tr.dataset.id, nameOf: id => id, onChange() {} });
await folders.load();

const idOf = x => x.id;
const all = folders.arrange(['a', 'b', 'c'].map(id => ({ id })), idOf);
const rowsHtml = rows => rows.map(r => `<tr data-id="${r.id}"></tr>`).join('');
const heads = html => [...html.matchAll(/data-folder-head="([^"]*)"/g)].map(m => m[1]);

test('빈 폴더는 첫 쪽에 머리와 놓을 자리가 선다', () => {
    const html = folders.html(all.slice(0, 2), { idOf, filtered: false, rowsHtml, all, first: true });
    assert.deepEqual(heads(html), ['empty', 'team', '']);
    assert.match(html, /list-folder__placeholder" data-folder-group="empty"/);
});

test('다른 쪽에는 그 쪽에 행이 있는 폴더만 서고 건수는 쪽 밖까지 센다', () => {
    const html = folders.html(all.slice(2), { idOf, filtered: false, rowsHtml, all, first: false });
    assert.deepEqual(heads(html), ['']);
    assert.match(html, /list-folder__count">2</);
});

test('필터를 걸면 빈 폴더는 첫 쪽에도 서지 않는다', () => {
    const html = folders.html(all.slice(0, 2), { idOf, filtered: true, rowsHtml, all, first: true });
    assert.deepEqual(heads(html), ['team', '']);
});
