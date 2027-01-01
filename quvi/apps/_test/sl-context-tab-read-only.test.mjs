// Purpose: invariant — the app's Semantic Context tab is web_quvi's tab as drawn on a version nobody may write: its list and
// item pages show every item, its status and what it cites, and draw no write handle (no add, turn on/off, edit, delete or
// "make Expression") — the app has no write path behind them.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage();
// 본문 속 [[인용]] 을 칩으로 바꾸는 걸음만 쓰는 것 — mini-dom 에는 TreeWalker 가 없다(web_quvi 의 Semantic Context 테스트와 같다).
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const skill = { id: 9, kind: 'SKILL', title: 'revenue rule', when: 'asked about revenue', active: true, body: 'use [[paid]]',
    nodes: ['SQL_AGENT'], citedBy: [],
    citations: [{ name: 'paid', status: 'LIVE', targetKind: 'EXPRESSION' }, { name: 'gone', status: 'MISSING' }] };
const memory = { id: 4, kind: 'MEMORY', title: 'house style', active: false, body: 'text', nodes: ['SQL_AGENT'], citations: [] };

host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 5, name: 'paid', expr: 'orders.status = 1' }] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [skill, memory], applicability: { slot: true, skillLinked: true } });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);

const WRITE_HANDLES = '[data-act="sc-add"], [data-act="sc-toggle"], [data-act="sc-edit"], [data-act="sc-delete"], [data-act="sc-make-expr"]';
const detail = () => doc.querySelector('#slDetailInner');
const nav = () => doc.querySelector('#slNavList');

test('the list names both kinds\' items and the broken citation, with no write handle', async () => {
    go('?tab=context', true);
    await host.settle();
    assert.match(nav().innerHTML, /revenue rule/);
    assert.match(nav().innerHTML, /house style/);
    const struck = detail().querySelectorAll('.cite--struck').map(c => c.textContent);
    assert.deepEqual(struck, ['gone']);
    assert.equal(nav().querySelectorAll(WRITE_HANDLES).length, 0);
    assert.equal(detail().querySelectorAll(WRITE_HANDLES).length, 0);
});

test('an item page shows what it cites, the missing one as missing, with no write handle', async () => {
    go('?tab=context&item=revenue+rule', true);
    await host.settle();
    assert.match(detail().querySelector('.sl-page-head__title').textContent, /revenue rule/);
    assert.equal(detail().querySelector('.sl-page-head__actions'), null);
    const cites = detail().querySelectorAll('.sl-refs__item');
    assert.deepEqual(cites.map(li => (li.querySelector('a') || li.querySelector('span:not(.sl-kind)')).textContent), ['paid', 'gone']);
    assert.equal(cites[0].querySelector('a').getAttribute('href'), '?expression=paid');
    assert.match(cites[1].innerHTML, /ctx\.cite\.missingShort/);
    assert.equal(detail().querySelectorAll(WRITE_HANDLES).length, 0);
});
