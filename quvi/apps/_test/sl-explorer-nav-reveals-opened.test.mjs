// Purpose: incident — 2026-11 설명 속 인용이나 '참조하는 곳' 으로 Expression 을 열면 왼쪽 목록이 맨 위 Semantic Table 들에
// 머물러, 지금 연 항목이 목록 어디인지 보이지 않았다(#8149). 연 것이 바뀌면 목록 판이 그 항목을 보이는 자리로 데려오고,
// 같은 것을 연 채 다시 그릴 때는 사람이 옮겨 둔 자리를 지킨다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);

// 배치 없는 DOM 에 목록 한 줄 = 30px, 판 높이 300px 인 배치를 씌운다 — 줄의 자리는 목록 안 순서와 판의 scrollTop 으로 정해진다.
const ROW = 30, VIEW = 300;
const list = doc.getElementById('slNavList');
list.scrollTop = 0;
list.getBoundingClientRect = () => ({ top: 0, bottom: VIEW, left: 0, right: 0, width: 0, height: VIEW });
const rows = () => list.querySelectorAll('.explorer__top, .explorer__group, .explorer__item');
Object.getPrototypeOf(list).getBoundingClientRect = function () {
    const at = rows().indexOf(this);
    if (at < 0) return { top: 0, bottom: 0, left: 0, right: 0, width: 0, height: 0 };
    const top = at * ROW - list.scrollTop;
    return { top, bottom: top + ROW, left: 0, right: 0, width: 0, height: ROW };
};

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({
    tables: Array.from({ length: 20 }, (_, i) => ({ tableId: i + 1, name: 'table_' + String(i).padStart(2, '0'), visibility: 'INCLUDED' }))
});
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({
    expressions: Array.from({ length: 5 }, (_, i) => ({ id: i + 1, name: 'expr_' + i, expr: 'SUM(a)' }))
});
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);

function activeRect() {
    const item = list.querySelector('.explorer__item--active');
    assert.ok(item, '연 항목이 목록에 강조되어 있다');
    return item.getBoundingClientRect();
}

test('목록 판 밖에 있는 항목을 열면 판이 그 항목을 보이는 자리로 데려온다', () => {
    list.scrollTop = 0;
    go('?expression=expr_3', true);
    const r = activeRect();
    assert.ok(list.scrollTop > 0, '판이 내려갔다');
    assert.ok(r.top >= 0 && r.bottom <= VIEW, '연 항목이 판 안에 있다: ' + r.top);
});

test('같은 것을 연 채 다시 그리면 사람이 옮겨 둔 판의 자리를 지킨다', () => {
    go('?expression=expr_4', true);
    list.scrollTop = 0;
    // 같은 주소로 다시 그린다 — 연 것은 그대로다.
    go('?expression=expr_4', true);
    assert.equal(list.scrollTop, 0);
});

test('이미 보이는 항목을 열면 판을 옮기지 않는다', () => {
    list.scrollTop = 0;
    go('?table=table_02', true);
    assert.equal(list.scrollTop, 0);
});
