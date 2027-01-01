// Purpose: boundary — the column page's [Exclude…] (shown for an INCLUDED column once the reference graph is read) takes that one
// column out of the query surface through `SetColumnVisibility`, after web_quvi's confirmation, and the screen reads again. A
// rejection leaves the screen as it was with web_quvi's error toast.
// incident — 2026-12-17: taking the bulk column change out of the app (#10858) left this button calling the removed bulk handler,
// so a click threw and nothing happened.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage();
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
const asked = [];
let answer = true;
globalThis.ConfirmDialog = { show: async (message) => { asked.push(message); return answer; }, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const READS = ['ListSemanticTables', 'ListExpressions', 'ListJoins', 'ListSemanticContext'];
host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, versionId: 2, name: 'orders', tableName: 'ORDERS', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [
    { columnId: 31, tableId: 3, name: 'status', column: 'STATUS', type: 'VARCHAR', visibility: 'INCLUDED' },
    { columnId: 32, tableId: 3, name: 'code', column: 'CODE', type: 'VARCHAR', visibility: 'INCLUDED' }
] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => ({ columns: { 31: { exprCount: 0, testCount: 0 } }, expressions: {}, joins: {} });
host.tools.ListTables = () => host.pending();
host.reads.GetSourceComments = () => ({ tracked: false });

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const reads = () => host.readCalls.filter(c => READS.includes(c.name)).length;

async function openStatus() {
    go('?table=orders&column=status', true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
    asked.length = 0;
}
const excludeButton = () => doc.querySelector('#slDetailInner [data-act="exclude"]');

test('[Exclude…] asks once, sends SetColumnVisibility for that one column and reads the Semantic Layer again', async () => {
    await openStatus();
    answer = true;
    host.tools.SetColumnVisibility = () => ({ success: true, data: { tableName: 'orders', visibility: 'EXCLUDED', changed: 1, unchanged: 0 } });
    assert.ok(excludeButton(), 'an INCLUDED column shows [Exclude…] once the graph is read');
    excludeButton().click();
    await host.settle();
    assert.deepEqual(asked, ['semantic_layer.tables.bulkConfirm|1|EXCLUDED\n\nsemantic_layer.tables.bulkExcludeNote']);
    assert.deepEqual(host.calls.filter(c => c.name === 'SetColumnVisibility'),
        [{ name: 'SetColumnVisibility', arguments: { tableName: 'orders', columnNames: ['status'], visibility: 'EXCLUDED' } }]);
    assert.ok(reads() >= 4, 'reads again after the write');
    assert.deepEqual(alerts, [['semantic_layer.tables.bulkChanged|1', 'success']]);
});

test('declining the confirmation calls nothing', async () => {
    await openStatus();
    answer = false;
    excludeButton().click();
    await host.settle();
    assert.equal(asked.length, 1);
    assert.deepEqual(host.calls, []);
    assert.deepEqual(alerts, []);
    answer = true;
});

test('a rejected call leaves the screen as it was, with web_quvi\'s error toast', async () => {
    await openStatus();
    host.tools.SetColumnVisibility = () => host.toolError('The person declined this call.');
    const before = doc.querySelector('#slDetailInner').innerHTML;
    excludeButton().click();
    await host.settle();
    assert.equal(reads(), 0);
    assert.equal(doc.querySelector('#slDetailInner').innerHTML, before);
    assert.deepEqual(alerts, [['semantic_layer.tables.bulkFailed|The person declined this call.', 'error']]);
});
