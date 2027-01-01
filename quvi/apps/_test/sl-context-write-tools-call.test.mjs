// Purpose: boundary — the Semantic Context tab's writes go out as `tools/call` to the operator tools that make them: a new item is
// AddContext (Nodes in the tool's camelCase, SQL_AGENT always among them), its text EditContext by name `*`, turning it on
// or off the tab's setting area (EditContext area semanticContext, keyed by name), deleting DeleteContext. A rejected confirmation
// (`isError`) leaves the page as it was, with web_quvi's "could not save" toast and no re-read.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage();
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push([msg, type]) };
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const skill = { id: 3, kind: 'SKILL', title: 'revenue', when: 'sales questions', body: 'use net_sales', active: true, citations: [], nodes: ['SQL_AGENT'], agentTypes: ['NL2SQL'] };
host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [{ ...skill }] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.tools.ListContexts = () => ({ success: true, data: { body: { fields: [{ name: 'nodes', values: ['SCHEMA_LINKING', 'SQL_AGENT', 'QUVI_BOT'] }] } } });
const ok = { success: true, data: { message: 'ok', name: 'x' } };

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const writes = () => host.calls.filter(c => ['AddContext', 'EditContext', 'DeleteContext'].includes(c.name));

async function open(address) {
    go(address, true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
}

test('a new Skill is AddContext with its condition, body and Nodes (SQL_AGENT kept, camelCase)', async () => {
    await open('?tab=context');
    host.tools.AddContext = () => ok;
    doc.querySelector('#slNavList [data-act="sc-add"][data-kind="SKILL"]').click();
    await host.settle();
    doc.querySelector('#scTitle').value = 'margin';
    doc.querySelector('#scWhen').value = 'margin questions';
    doc.querySelector('#scBody').value = 'body';
    const pick = doc.querySelector('[data-sc-node="QUVI_BOT"]');
    pick.checked = true;
    await doc.dispatch('change', pick);
    doc.querySelector('#slDetailInner [data-act="sc-save"]').click();
    await host.settle();
    assert.deepEqual(writes(), [{ name: 'AddContext', arguments: {
        type: 'skill', name: 'margin', content: 'body', description: 'margin questions', agentTypes: ['NL2SQL', 'BOT'], nodes: ['sqlAgent', 'quviBot'] } }]);
});

test('editing the text is EditContext by name, only what changed', async () => {
    await open('?tab=context&item=revenue');
    host.tools.EditContext = () => ok;
    doc.querySelector('#slDetailInner [data-act="sc-edit"]').click();
    await host.settle();
    doc.querySelector('#scTitle').value = 'revenue2';
    doc.querySelector('#slDetailInner [data-act="sc-save"]').click();
    await host.settle();
    assert.deepEqual(writes().map(c => c.arguments), [{ type: 'skill', name: 'revenue', newName: 'revenue2' }]);
});

test('turning off is the tab\'s setting area, and deleting is DeleteContext', async () => {
    await open('?tab=context&item=revenue');
    host.tools.EditContext = () => ok;
    host.tools.DeleteContext = () => ({ success: true, data: 'deleted' });
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    await host.settle();
    assert.deepEqual(writes().map(c => [c.name, c.arguments]), [['EditContext', { area: 'semanticContext', op: 'disable', id: 'revenue' }]]);
    await open('?tab=context&item=revenue');
    doc.querySelector('#slDetailInner [data-act="sc-delete"]').click();
    await host.settle();
    assert.deepEqual(writes().map(c => [c.name, c.arguments]), [['DeleteContext', { type: 'skill', name: 'revenue' }]]);
    assert.deepEqual(alerts, [['semantic_layer.explorer.ctx.deleted|revenue', 'success']]);
});

test('a rejected confirmation leaves the item as it was, with the "could not save" toast and no re-read', async () => {
    await open('?tab=context&item=revenue');
    const before = doc.querySelector('#slDetailInner').innerHTML;
    host.tools.EditContext = () => host.toolError('The person declined this call.');
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    await host.settle();
    assert.deepEqual(writes().map(c => c.arguments), [{ area: 'semanticContext', op: 'disable', id: 'revenue' }]);
    assert.equal(host.calls.filter(c => c.name === 'ListSemanticContext').length, 0);
    assert.equal(doc.querySelector('#slDetailInner').innerHTML, before);
    assert.deepEqual(alerts, [['semantic_layer.explorer.ctx.saveFailed|The person declined this call.', 'error']]);
});
