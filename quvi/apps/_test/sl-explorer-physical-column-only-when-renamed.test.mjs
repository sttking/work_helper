// Purpose: refactor-safety — Semantic Table 화면의 Semantic Column 표는 Physical Column 을 따로 열로 세우지 않고,
// 이름을 덮어쓴 Semantic Column 에만 이름 아래에 단다(agent 가 읽는 Semantic Layer 의 alias 와 같은 규칙).
// 라벨도 이름과 같으면 되풀이하지 않는다. 설명 줄은 남은 열 폭 전체를 쓴다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [
    { columnId: 31, tableId: 3, name: 'order_id', column: 'order_id', label: 'order_id', type: 'NUMBER', visibility: 'INCLUDED', description: '주문 번호' },
    { columnId: 32, tableId: 3, name: 'amount', column: 'ORD_AMT', label: '주문 금액', type: 'NUMBER', visibility: 'INCLUDED', description: '주문 금액' },
    { columnId: 33, tableId: 3, column: 'region', type: 'VARCHAR', visibility: 'INCLUDED' }
] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);
go('?table=orders', true);
await host.settle();

const html = doc.querySelector('#slDetailInner').innerHTML;
const groupOf = name => html.split('<tbody class="sl-row-group">').find(g => g.includes('>' + name + '</a>'));
const nameCellOf = name => groupOf(name).match(/<td class="sl-cell-name">([^]*?)<\/td>/)[1];

test('Physical Column 은 표의 열이 아니다', () => {
    assert.ok(!html.includes('<th>semantic_layer.explorer.col.column</th>'));
});

test('이름을 덮어쓴 Semantic Column 에만 이름 아래 Physical Column 이 선다', () => {
    assert.match(nameCellOf('amount'), /sl-cell-name__physical[^]*>ORD_AMT<\/code>/);
    assert.ok(!nameCellOf('order_id').includes('sl-cell-name__physical'));
    assert.ok(!nameCellOf('region').includes('sl-cell-name__physical'));
});

test('이름과 같은 라벨은 되풀이하지 않고 다른 라벨은 남는다', () => {
    assert.ok(!nameCellOf('order_id').includes('sl-muted'));
    assert.match(nameCellOf('amount'), /<span class="sl-muted">주문 금액<\/span>/);
});

test('설명 줄은 이름 칸부터 표 끝까지 이어진다', () => {
    const heads = html.split('</thead>')[0].match(/<th[ >]/g).length;
    const desc = groupOf('amount').match(/<tr class="sl-row-group__desc">([^]*?)<\/tr>/)[1];
    const span = desc.match(/<td\b/g).length - 1 + Number(desc.match(/colspan="(\d+)"/)[1]);
    assert.equal(span, heads);
});
