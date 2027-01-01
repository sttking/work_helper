// Purpose: incident — 2026-12-14 (#10367) Semantic Context 에서 저장하거나 [켜기] 를 누르면 다시 읽는 2초 남짓 본문이 통째로 비어
// 방금 한 일이 사라진 것처럼 보였다. 저장 뒤에는 본문이 「없다」 가 아니라 읽는 중을 말하고, 켜기·끄기는 지난 상세를 지우지 않는다.
// web_quvi src/test/js/sl-context-save-reading-wait.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call 로.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, (key, ...args) => [key, ...args].join(' '));
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const old = { id: 1, kind: 'MEMORY', title: 'old', body: 'text', active: false, citations: [], nodes: ['SQL_AGENT'] };
const made = { id: 2, kind: 'MEMORY', title: 'made', body: 'new text', active: false, citations: [], nodes: ['SQL_AGENT'] };
let items = [old];
let gate = null;
host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = async () => { if (gate) await gate.promise; return { items: items.map(c => ({ ...c })) }; };
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.tools.ListContexts = () => ({ success: true, data: { body: { fields: [{ name: 'nodes', values: ['SQL_AGENT'] }] } } });
host.tools.AddContext = () => { items = [old, made]; return { success: true, data: { message: 'added', name: 'made' } }; };
host.tools.EditContext = () => { items = [{ ...old, active: true }]; return { success: true, data: { message: 'applied' } }; };

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const detail = () => doc.querySelector('#slDetailInner').innerHTML;
function hold() {
    let release;
    gate = { promise: new Promise(r => { release = r; }) };
    return () => { gate = null; release(); };
}

test('새 항목을 저장하고 읽어 오는 동안 본문은 없다고 말하지 않고 읽는 중을 말하다가, 읽으면 새 항목을 세운다', async () => {
    items = [old];
    go('?tab=context', true);
    await host.settle();
    doc.querySelector('#slNavList [data-act="sc-add"]').click();
    await host.settle();
    doc.querySelector('#scTitle').value = 'made';
    const release = hold();
    doc.querySelector('#slDetailInner [data-act="sc-save"]').click();
    for (let i = 0; i < 20 && !host.calls.some(c => c.name === 'AddContext'); i++) await new Promise(r => setTimeout(r, 0));
    for (let i = 0; i < 10; i++) await new Promise(r => setTimeout(r, 0));
    assert.match(detail(), /common\.loading/);
    assert.doesNotMatch(detail(), /notFound/);
    release();
    await host.settle();
    assert.match(detail(), /new text/);
});

test('켜기를 눌러 다시 읽는 동안 지난 상세를 지우지 않는다', async () => {
    items = [old];
    go('?tab=context&item=old', true);
    await host.settle();
    const release = hold();
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    for (let i = 0; i < 10; i++) await new Promise(r => setTimeout(r, 0));
    assert.match(detail(), /<h2 class="sl-page-head__title">old<\/h2>/);
    assert.doesNotMatch(detail(), /common\.loading/);
    release();
    await host.settle();
    assert.match(detail(), /ctx\.turnOff/);
});
