// Purpose: refactor-safety — Semantic Table 목록은 Physical Table 을 따로 열로 세우지 않고, 이름을 덮어쓴 Semantic Table 에만
// 이름 아래에 단다(agent 가 읽는 Semantic Layer 의 alias 와 같은 규칙 — 대소문자만 다른 것은 덮어쓴 것이 아니다).
// 설명 줄은 남은 열 폭 전체를 쓴다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다. web_quvi 는 이것을
// 범위 읽기 화면(Join·Expression 열 없음)으로 쟀고, 앱은 참조 그래프를 받아 그 두 열이 서는 표로 잰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
const { SlExplorer } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [
    { tableId: 1, name: 'orders', tableName: 'orders', schemaName: 'public', visibility: 'INCLUDED', description: '주문 원장' },
    { tableId: 2, name: 'customers', tableName: 'CUSTOMERS', visibility: 'INCLUDED' },
    { tableId: 3, name: 'sales_daily', tableName: 'F_SALES_D', schemaName: 'DW', visibility: 'INCLUDED', description: '일별 판매 집계' }
] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);

const html = doc.querySelector('#slDetailInner').innerHTML;
const groupOf = name => html.split('<tbody class="sl-row-group">').find(g => g.includes('>' + name));
const nameCellOf = name => groupOf(name).match(/<td class="row-link-cell">([^]*?)<\/td>/)[1];

test('Physical Table 은 표의 열이 아니다', () => {
    assert.ok(!html.includes('<th>semantic_layer.explorer.col.table</th>'));
});

test('이름을 덮어쓴 Semantic Table 에만 이름 아래 Physical Table 이 선다', () => {
    assert.match(nameCellOf('sales_daily'), /sl-cell-name__physical[^]*>DW\.F_SALES_D<\/code>/);
    assert.ok(!nameCellOf('orders').includes('sl-cell-name__physical'));
    assert.ok(!nameCellOf('customers').includes('sl-cell-name__physical'));
});

test('설명 줄은 표 끝까지 이어진다', () => {
    const table = html.slice(html.lastIndexOf('<table'));
    const heads = table.split('</thead>')[0].match(/<th[ >]/g).length;
    for (const name of ['orders', 'sales_daily']) {
        const desc = groupOf(name).match(/<tr class="sl-row-group__desc">([^]*?)<\/tr>/)[1];
        assert.equal(Number(desc.match(/colspan="(\d+)"/)[1]), heads, name);
    }
});
