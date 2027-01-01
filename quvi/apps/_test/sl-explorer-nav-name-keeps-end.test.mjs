// Purpose: incident — 2026-11 Semantic Layer 목록에서 끝 몇 글자만 다른 긴 Semantic Table 이름 둘이 똑같은 '…' 로 잘려
// 구별되지 않았다(#5730). 긴 이름은 가운데를 줄이고 끝 글자는 줄지 않는 칸에 따로 남긴다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
const { SlExplorer } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [
    { tableId: 1, name: 'sales_order_detail_history_2023', visibility: 'INCLUDED' },
    { tableId: 2, name: 'sales_order_detail_history_2024', visibility: 'INCLUDED' },
    { tableId: 3, name: 'orders', visibility: 'INCLUDED' }
] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
await SlExplorer.load(1);

function nameOf(table) {
    const item = doc.querySelectorAll('#slNavList .explorer__item').find(a => a.getAttribute('data-branch') === table);
    assert.ok(item, table + ' 이 목록에 있다');
    return item.querySelector('.explorer__item-name');
}

test('끝만 다른 긴 이름은 서로 다른 끝 글자를 줄지 않는 칸에 남긴다', () => {
    const tails = ['sales_order_detail_history_2023', 'sales_order_detail_history_2024'].map(table => {
        const name = nameOf(table);
        assert.equal(name.textContent, table, '이름 전체는 그대로 있다');
        const tail = name.querySelector('.explorer__item-name-tail');
        assert.ok(tail, table + ' 의 끝 글자 칸이 있다');
        assert.ok(table.endsWith(tail.textContent));
        return tail.textContent;
    });
    assert.notEqual(tails[0], tails[1]);
});

test('잘릴 일 없는 짧은 이름은 나누지 않는다', () => {
    const name = nameOf('orders');
    assert.equal(name.textContent, 'orders');
    assert.equal(name.querySelector('.explorer__item-name-tail'), null);
});
