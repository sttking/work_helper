// Purpose: invariant — 좁은 화면에서 탐색기는 목록 → 상세 두 걸음이다: 무엇을 열었으면 상세, 아무것도 안 열었으면 목록,
// 그리고 같은 "아무것도 안 연 주소" 인 Semantic Table Map 은 주소가 아니라 history.state 로 상세 걸음이 된다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 앱에서 주소와 state 는 브라우저가 아니라 frame-history 에 산다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

console.warn = () => {};
const doc = await explorerPage('<div id="sl-content"><div id="slTabs"></div><div class="explorer explorer--steps" id="slExplorer">'
    + '<a class="explorer__back" id="slBack" href="?" data-sl-back></a><input id="slNavSearch"><div id="slNavKind"></div>'
    + '<div id="slNavList"></div><div id="slDetail"><div id="slDetailInner"></div></div></div></div>');
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);

const explorer = () => doc.getElementById('slExplorer');
const inDetail = () => explorer().classList.contains('explorer--detail');

test('아무것도 안 열었으면 목록 걸음이다', () => {
    go('?', true);
    assert.equal(inDetail(), false);
    assert.equal(doc.getElementById('sl-content').classList.contains('sl-page--detail'), false);
});

test('Semantic Table 을 열면 상세 걸음이고 돌아가기는 목록 주소로 간다', () => {
    go('?table=orders');
    assert.equal(inDetail(), true);
    assert.equal(doc.getElementById('sl-content').classList.contains('sl-page--detail'), true);
    assert.equal(doc.getElementById('slBack').getAttribute('href'), '?');
    assert.equal(doc.getElementById('slBack').textContent, 'semantic_layer.explorer.tab.semantic');
});

test('돌아가기는 검색어와 거르기를 들고 목록으로 간다', () => {
    go('?table=orders&q=ord&kind=table');
    assert.equal(doc.getElementById('slBack').getAttribute('href'), '?kind=table&q=ord');
});

test('Semantic Table Map 은 주소가 목록과 같아 history.state 로만 상세 걸음이 된다', () => {
    go('?', false, true);
    assert.equal(inDetail(), true);
    go('?', false, false);
    assert.equal(inDetail(), false);
});
