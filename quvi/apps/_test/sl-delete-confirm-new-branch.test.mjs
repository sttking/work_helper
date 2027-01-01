// Purpose: invariant — Semantic Layer 화면이 main 위에 서 있으면 삭제 확인 문구는 "새 Branch 에서" 지운다고 말한다. 그 삭제는
// 새 Branch 에 담기기 때문이다(앱은 보내기 전에 Branch 를 묻는다). 쓸 수 있는 Branch 위에서는 원래 문구를 쓴다.
// Rule: SV-C16
// web_quvi src/test/js/sl-delete-confirm-new-branch.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call 로.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
// Semantic Context 본문의 [[이름]] 칩 바꾸기 — 본문에 칩이 없으니 빈 걸음이면 된다.
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
const asked = [];
globalThis.ConfirmDialog = { show: async message => { asked.push(message); return false; } };

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [{ columnId: 31, tableId: 3, name: 'old_code', column: 'old_code', type: 'VARCHAR', visibility: 'DEPRECATED' }] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 4, name: 'net_sales', expr: 'SUM(amount)' }] });
host.reads.ListJoins = () => ({ joins: [{ joinId: 5, name: 'orders_customers', expr: 'JOIN customers ON 1=1' }] });
host.reads.ListSemanticContext = () => ({ items: [{ id: 7, title: 'month_end', kind: 'MEMORY', active: true, body: 'x', citations: [], nodes: [] }] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

SlExplorer.mount();

const DELETES = [
    ['?table=orders', '[data-act="delete"]', 'semantic_layer.tables.deleteTableConfirm'],
    ['?table=orders', '[data-act="delete-element"]', 'semantic_layer.tables.deleteColumnConfirm'],
    ['?table=orders&column=old_code', '[data-act="delete"]', 'semantic_layer.tables.deleteColumnConfirm'],
    ['?expression=net_sales', '[data-act="delete"]', 'semantic_layer.expressions.deleteConfirm'],
    ['?join=orders_customers', '[data-act="delete"]', 'semantic_layer.joins.deleteConfirm'],
    ['?tab=context&item=month_end', '[data-act="sc-delete"]', 'semantic_layer.explorer.ctx.delete.confirm']
];

async function askedOn(isMain) {
    SemanticLayerAPI.setVersion(isMain ? 1 : 2, isMain);
    await SlExplorer.load('pinned', true, { name: isMain ? 'main' : 'edit-user1', isMain });
    await host.settle();
    const messages = [];
    for (const [address, selector] of DELETES) {
        asked.length = 0;
        go(address, true);
        await host.settle();
        const button = doc.querySelector('#slDetailInner ' + selector);
        assert.ok(button, address + ' 에 삭제 단추가 있다');
        button.click();
        await host.settle();
        assert.equal(asked.length, 1, address + ' 에서 확인을 한 번 묻는다');
        messages.push(asked[0]);
    }
    return messages;
}

test('main 위의 삭제 확인은 새 Branch 문구다', async () => {
    const messages = await askedOn(true);
    assert.deepEqual(messages, DELETES.map(([, , key]) => key.replace(/(confirm|Confirm)$/, '$1NewBranch')));
});

test('쓸 수 있는 Branch 위의 삭제 확인은 원래 문구다', async () => {
    const messages = await askedOn(false);
    assert.deepEqual(messages, DELETES.map(([, , key]) => key));
});
