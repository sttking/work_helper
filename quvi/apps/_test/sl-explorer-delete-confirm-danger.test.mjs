// Purpose: invariant — Semantic Layer 탐색기에서 Semantic Table·Semantic Column·Expression·Join 을 지우는 것은 되돌릴 수 없다.
// 그래서 첫 확인 창부터 위험 확인(danger)이고 확인 버튼은 "삭제" 다 — 의존성이 있을 때 서버가 묻는 것만 그런 것이 아니다.
// 취소를 고르면 아무 도구도 부르지 않는다(호스트의 허락 창까지 가지 않는다).
// web_quvi src/test/js/sl-explorer-delete-confirm-danger.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call 로.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
const asked = [];
globalThis.ConfirmDialog = { show: async (message, opts) => { asked.push({ message, opts: opts || {} }); return false; } };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, versionId: 2, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [{ columnId: 31, tableId: 3, name: 'old_code', column: 'old_code', type: 'VARCHAR', visibility: 'DEPRECATED' }] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 4, name: 'net_sales', expr: 'SUM(amount)' }] });
host.reads.ListJoins = () => ({ joins: [{ joinId: 5, name: 'orders_customers', expr: 'JOIN customers ON 1=1' }] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'main', isMain: true });
await host.settle();

const DELETES = ['DeleteTable', 'DeleteColumn', 'DeleteExpression', 'DeleteJoin'];

async function pressDelete(address, selector, expectedMessage) {
    asked.length = 0;
    host.calls.length = 0;
    go(address, true);
    await host.settle();
    const button = doc.querySelector('#slDetailInner ' + selector);
    assert.ok(button, address + ' 에 삭제 단추가 있다');
    button.click();
    await host.settle();
    assert.equal(asked.length, 1);
    assert.equal(asked[0].message, expectedMessage);
    assert.equal(asked[0].opts.danger, true);
    assert.equal(asked[0].opts.confirmLabel, 'semantic_layer.common.delete');
    assert.deepEqual(host.calls.filter(c => DELETES.includes(c.name)), []);
}

test('Semantic Table 삭제 확인은 위험 확인이고 버튼이 삭제다', async () => {
    await pressDelete('?table=orders', '[data-act="delete"]', 'semantic_layer.tables.deleteTableConfirm');
});

test('Semantic Table 의 컬럼 목록에서 Semantic Column 을 지울 때도 위험 확인이다', async () => {
    await pressDelete('?table=orders', '[data-act="delete-element"]', 'semantic_layer.tables.deleteColumnConfirm');
});

test('Semantic Column 화면의 삭제 확인은 위험 확인이다', async () => {
    await pressDelete('?table=orders&column=old_code', '[data-act="delete"]', 'semantic_layer.tables.deleteColumnConfirm');
});

test('Expression 삭제 확인은 위험 확인이다', async () => {
    await pressDelete('?expression=net_sales', '[data-act="delete"]', 'semantic_layer.expressions.deleteConfirm');
});

test('Join 삭제 확인은 위험 확인이다', async () => {
    await pressDelete('?join=orders_customers', '[data-act="delete"]', 'semantic_layer.joins.deleteConfirm');
});
