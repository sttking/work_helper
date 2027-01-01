// Purpose: boundary — the app↔host seam that replaces web_quvi's REST writes. Each edit of the Semantic Layer explorer goes out as
// `tools/call` to the operator tool that makes it, aimed by name and carrying only what changed; after it the screen reads again as
// web_quvi did. When the person rejects the host's confirmation (or the server refuses) the host answers `isError` with the words —
// and when the host cannot call, a JSON-RPC error — and the screen stays as it was: no re-read, the same page, web_quvi's error
// toast with those words (or, in an edit window, the window stays open with them).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage();
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
const asked = [];
globalThis.ConfirmDialog = { show: async (message) => { asked.push(message); return true; }, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');
const { frameLocation } = await import('../admin/core/frame-history.js');

const READS = ['ListSemanticTables', 'ListExpressions', 'ListJoins', 'ListSemanticContext'];
host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, versionId: 2, name: 'orders', tableName: 'ORDERS', description: 'old', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [
    { columnId: 31, tableId: 3, name: 'status', column: 'STATUS', type: 'VARCHAR', visibility: 'INCLUDED', description: 'd', label: 'Status' },
    { columnId: 32, tableId: 3, name: 'code', column: 'CODE', type: 'VARCHAR', visibility: 'INCLUDED' }
] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 4, name: 'net_sales', expr: 'SUM(amount)', referenceable: false }] });
host.reads.ListJoins = () => ({ joins: [{ joinId: 5, name: 'orders_customers', expr: 'JOIN customers ON 1=1' }] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.reads.GetSourceComments = () => ({ tracked: false });
host.reads.GetMaskingCapability = () => ({ atRestKeyPresent: true });
host.reads.ListMaskingFormats = () => ({ formats: [{ id: 'FULL' }] });

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const ok = (data) => () => ({ success: true, data });
const reads = () => host.readCalls.filter(c => READS.includes(c.name)).length;
const topModal = () => doc.body.children[doc.body.children.length - 1];
const field = (modal, name) => modal.querySelector('[name="' + name + '"]');

async function open(address) {
    go(address, true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
}

// web_quvi 는 지우기 전에 남는 인용·함께 지워지는 Expression 을 두 번째 확인으로 보였다(sl-expression-delete-shows-kept-citations).
// 그 목록은 이제 서버가 호스트를 거쳐 사람에게 묻는다 — 앱은 위험 확인 하나 뒤에 호출 하나만 낸다.
test('deleting an Expression asks once, calls DeleteExpression by name once and reads the Semantic Layer again', async () => {
    await open('?expression=net_sales');
    asked.length = 0;
    host.tools.DeleteExpression = ok({ message: 'deleted', expressionName: 'net_sales' });
    doc.querySelector('#slDetailInner [data-act="delete"]').click();
    await host.settle();
    assert.deepEqual(asked, ['semantic_layer.expressions.deleteConfirm']);
    assert.deepEqual(host.calls.filter(c => c.name === 'DeleteExpression'), [{ name: 'DeleteExpression', arguments: { name: 'net_sales' } }]);
    assert.ok(reads() >= 4, 'reads again after the write');
    assert.deepEqual(alerts, [['semantic_layer.expressions.deleted', 'success']]);
});

test('a rejected confirmation leaves the screen as it was, with web_quvi\'s error toast', async () => {
    await open('?join=orders_customers');
    const before = doc.querySelector('#slDetailInner').innerHTML;
    host.tools.DeleteJoin = () => host.toolError('The person declined this call.');
    doc.querySelector('#slDetailInner [data-act="delete"]').click();
    await host.settle();
    assert.deepEqual(host.calls.map(c => c.name), ['DeleteJoin']);
    assert.equal(reads(), 0, 'nothing read again');
    assert.equal(frameLocation.search, '?join=orders_customers');
    assert.equal(doc.querySelector('#slDetailInner').innerHTML, before);
    assert.deepEqual(alerts, [['semantic_layer.common.failed|The person declined this call.', 'error']]);
});

test('a host that cannot call (JSON-RPC error) is drawn the same way', async () => {
    await open('?table=orders');
    delete host.tools.DeleteTable;
    doc.querySelector('#slDetailInner [data-act="delete"]').click();
    await host.settle();
    assert.equal(reads(), 0);
    assert.equal(alerts.length, 1);
    assert.match(alerts[0][0], /^semantic_layer\.common\.failed\|Tool not declared/);
    assert.equal(alerts[0][1], 'error');
});

test('editing an Expression sends only what changed, under its current name', async () => {
    await open('?expression=net_sales');
    host.tools.EditExpression = ok({ message: 'ok', expressionName: 'net', changes: [] });
    doc.querySelector('#slDetailInner [data-act="edit"]').click();
    await host.settle();
    const modal = topModal();
    field(modal, 'name').value = 'net';
    await doc.dispatch('click', modal.querySelector('.gm-save-btn'));
    await host.settle();
    assert.deepEqual(host.calls[0], { name: 'EditExpression', arguments: { name: 'net_sales', newName: 'net' } });
    assert.equal(modal.parentNode, null, 'the window closed');
});

test('a rejected edit keeps the window open with the words and reads nothing again', async () => {
    await open('?table=orders');
    host.tools.EditTable = () => host.toolError('Rejected by the person.');
    doc.querySelector('#slDetailInner [data-act="edit"]').click();
    await host.settle();
    const modal = topModal();
    field(modal, 'description').value = 'new';
    await doc.dispatch('click', modal.querySelector('.gm-save-btn'));
    await host.settle();
    assert.deepEqual(host.calls.map(c => c.name), ['ListTables', 'EditTable']);
    assert.deepEqual(host.readCalls.map(c => c.name), ['GetSourceComments']);
    assert.deepEqual(host.calls[1].arguments, { tableName: 'orders', description: 'new' });
    assert.equal(reads(), 0);
    assert.ok(modal.parentNode, 'the window stays open');
    assert.match(modal.querySelector('.gm-save-error').textContent, /Rejected by the person\./);
});

test('the Semantic Table window edits Schema and Database as web_quvi did — only what changed, empty clearing it', async () => {
    const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
    host.tools.EditTable = ok({ message: 'ok', tableName: 'orders', changes: [] });
    await open('?table=orders');
    doc.querySelector('#slDetailInner [data-act="edit"]').click();
    await host.settle();
    const modal = topModal();
    assert.equal(field(modal, 'schemaName').hasAttribute('readonly'), false);
    assert.equal(field(modal, 'dbName').hasAttribute('readonly'), false);
    assert.equal(field(modal, 'tableName').hasAttribute('readonly'), true);
    field(modal, 'schemaName').value = 'archive';
    await doc.dispatch('click', modal.querySelector('.gm-save-btn'));
    await host.settle();
    assert.deepEqual(host.calls.filter(c => c.name === 'EditTable'), [{ name: 'EditTable', arguments: { tableName: 'orders', schemaName: 'archive' } }]);
    assert.equal(modal.parentNode, null, 'the window closed');

    host.calls.length = 0;
    const table = { name: 'orders', tableName: 'ORDERS', description: 'd', schemaName: 'sales', dbName: 'warehouse' };
    await SemanticLayerAPI.updateSemanticTable(table, { name: 'orders', description: 'd', schemaName: '', dbName: 'warehouse' });
    assert.deepEqual(host.calls.map(c => c.arguments), [{ tableName: 'orders', schemaName: '' }]);
});

test('the column table edits one row at a time — no picks and no bulk bar; a bulk visibility change is asked in chat', async () => {
    await open('?table=orders');
    const box = doc.querySelector('#slDetailInner');
    assert.equal(box.querySelectorAll('[data-act="edit-element"]').length, 2);
    assert.equal(box.querySelector('[data-act="pick-element"]'), null);
    assert.equal(box.querySelector('[data-act="pick-all"]'), null);
    assert.equal(box.querySelector('[data-act="bulkbar"]'), null);
    assert.equal(box.querySelector('[data-target="EXCLUDED"]'), null);
});

test('Masking examples go to EditColumn as an array, not the JSON text the window holds, and unchanged ones are not sent', async () => {
    const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
    host.tools.EditColumn = ok({ message: 'ok', columnName: 'orders.status' });
    host.calls.length = 0;
    const table = { name: 'orders', tableName: 'ORDERS' };
    const rows = [{ note: 'n', value: '010-1234-5678', expected: '010-****-5678' }];
    const column = { name: 'status', column: 'STATUS', maskLevel: 'NONE' };
    await SemanticLayerAPI.updateSemanticColumn(table, column,
        { name: 'status', maskLevel: 'HIDE_FROM_USERS', maskFormat: 'PHONE', maskSamples: JSON.stringify(rows) });
    assert.deepEqual(host.calls.filter(c => c.name === 'EditColumn'), [{ name: 'EditColumn', arguments:
        { columnName: 'orders.status', maskLevel: 'HIDE_FROM_USERS', maskFormat: 'PHONE', maskSamples: rows } }]);

    host.calls.length = 0;
    const masked = { name: 'status', column: 'STATUS', maskLevel: 'HIDE_FROM_USERS', maskFormat: 'PHONE', maskSamples: JSON.stringify(rows) };
    await SemanticLayerAPI.updateSemanticColumn(table, masked,
        { name: 'status', maskLevel: 'HIDE_FROM_USERS', maskFormat: 'PHONE', maskSamples: JSON.stringify(rows) });
    assert.deepEqual(host.calls.filter(c => c.name === 'EditColumn'), []);

    host.calls.length = 0;
    await SemanticLayerAPI.updateSemanticColumn(table, masked,
        { name: 'status', maskLevel: 'HIDE_FROM_USERS', maskFormat: 'PHONE', maskSamples: '' });
    assert.deepEqual(host.calls[0].arguments, { columnName: 'orders.status', maskSamples: [] });
});

test('one save of the column window goes out as the tools that take each part, the new name aiming the later ones', async () => {
    await open('?table=orders&column=status');
    const calls = ['EditColumn', 'EditColumnLabel', 'SetColumnVisibility'];
    calls.forEach(name => { host.tools[name] = ok({ message: 'ok', columnName: 'orders.state' }); });
    doc.querySelector('#slDetailInner [data-act="edit"]').click();
    await host.settle();
    const modal = topModal();
    field(modal, 'name').value = 'state';
    field(modal, 'label').value = '';
    field(modal, 'visibility').value = 'EXCLUDED';
    await doc.dispatch('click', modal.querySelector('.gm-save-btn'));
    await host.settle();
    assert.deepEqual(host.calls.filter(c => calls.includes(c.name)), [
        { name: 'EditColumn', arguments: { columnName: 'orders.status', newName: 'state' } },
        { name: 'EditColumnLabel', arguments: { column: 'orders.state', remove: true } },
        { name: 'SetColumnVisibility', arguments: { tableName: 'orders', columnNames: ['state'], visibility: 'EXCLUDED' } }
    ]);
});
