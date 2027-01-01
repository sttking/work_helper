// Purpose: invariant — an off Semantic Context item is the screen's as much as an on one, as on web_quvi: it is listed (muted,
// with Turn on), its name, body and Nodes are edited through EditContext and the tab's setting area, it is deleted through
// DeleteContext and turned on through the setting area — the same calls as for an item that is on. When quvi-data refuses
// the edit or the delete, that refusal is web_quvi's "could not save" toast and the item stays as it was.
// Rule: ACC-C4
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

const off = { id: 4, kind: 'MEMORY', title: 'house style', body: 'text', active: false, citations: [], nodes: ['SQL_AGENT'], agentTypes: ['NL2SQL'] };
let items = [{ ...off }];
host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: items.map(c => ({ ...c })) });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.tools.ListContexts = () => ({ success: true, data: { body: { fields: [{ name: 'nodes', values: ['SCHEMA_LINKING', 'SQL_AGENT', 'QUVI_BOT'] }] } } });
const ok = { success: true, data: { message: 'ok', name: 'x' } };
// What quvi-data says when it cannot find the item.
const hidden = () => host.toolError('Custom context not found: house style');

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const writes = () => host.calls.filter(c => ['EditContext', 'DeleteContext'].includes(c.name)).map(c => [c.name, c.arguments]);
const detail = () => doc.querySelector('#slDetailInner').innerHTML;

async function open(address) {
    items = [{ ...off }];
    await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
    go(address, true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
}

async function editAndSave() {
    doc.querySelector('#slDetailInner [data-act="sc-edit"]').click();
    await host.settle();
    doc.querySelector('#scTitle').value = 'house style 2';
    doc.querySelector('#scBody').value = 'new text';
    const pick = doc.querySelector('[data-sc-node="QUVI_BOT"]');
    pick.checked = true;
    await doc.dispatch('change', pick);
    doc.querySelector('#slDetailInner [data-act="sc-save"]').click();
    await host.settle();
}

test('an off item is listed muted, and its page offers Turn on, Edit and Delete', async () => {
    await open('?tab=context');
    const nav = doc.querySelector('#slNavList').innerHTML;
    assert.ok(nav.includes('house style'));
    assert.ok(nav.includes('explorer__item--muted'));
    await open('?tab=context&item=house%20style');
    assert.ok(detail().includes('ctx.turnOn'));
    ['sc-toggle', 'sc-edit', 'sc-delete'].forEach(act => assert.ok(doc.querySelector(`#slDetailInner [data-act="${act}"]`), act));
});

test('editing an off item sends its name and body to EditContext and its Nodes to the setting area, under the new name', async () => {
    await open('?tab=context&item=house%20style');
    host.tools.EditContext = (args) => {
        if (!args.area) items = [{ ...off, title: 'house style 2', body: 'new text' }];
        return ok;
    };
    await editAndSave();
    assert.deepEqual(writes(), [
        ['EditContext', { type: 'memory', name: 'house style', newName: 'house style 2', content: 'new text' }],
        ['EditContext', { area: 'semanticContext', op: 'update', id: 'house style 2', values: { agentTypes: ['NL2SQL', 'BOT'], nodes: ['SQL_AGENT', 'QUVI_BOT'] } }]
    ]);
    assert.deepEqual(alerts.filter(a => a[1] === 'error'), []);
    assert.ok(detail().includes('new text'), 'the page reads the saved item back');
});

test('deleting an off item is DeleteContext by name and owner', async () => {
    await open('?tab=context&item=house%20style');
    host.tools.DeleteContext = () => { items = []; return { success: true, data: 'deleted' }; };
    doc.querySelector('#slDetailInner [data-act="sc-delete"]').click();
    await host.settle();
    assert.deepEqual(writes(), [['DeleteContext', { type: 'memory', name: 'house style' }]]);
    assert.deepEqual(alerts, [['semantic_layer.explorer.ctx.deleted|house style', 'success']]);
    assert.ok(!doc.querySelector('#slNavList').innerHTML.includes('house style'));
});

test('turning an off item on is the setting area\'s enable', async () => {
    await open('?tab=context&item=house%20style');
    host.tools.EditContext = () => { items = [{ ...off, active: true }]; return ok; };
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    await host.settle();
    assert.deepEqual(writes(), [['EditContext', { area: 'semanticContext', op: 'enable', id: 'house style' }]]);
    assert.ok(detail().includes('ctx.turnOff'));
});

test('a refused edit and delete are the "could not save" toast and the item stays', async () => {
    await open('?tab=context&item=house%20style');
    host.tools.EditContext = (args) => args.area ? ok : hidden();
    await editAndSave();
    assert.deepEqual(writes().map(w => w[0]), ['EditContext'], 'the Nodes are not sent after the text was refused');
    assert.deepEqual(alerts, [['semantic_layer.explorer.ctx.saveFailed|Custom context not found: house style', 'error']]);
    assert.ok(doc.querySelector('#scTitle'), 'the edit stays open with what was typed');

    await open('?tab=context&item=house%20style');
    host.tools.DeleteContext = hidden;
    doc.querySelector('#slDetailInner [data-act="sc-delete"]').click();
    await host.settle();
    assert.deepEqual(alerts, [['semantic_layer.explorer.ctx.saveFailed|Custom context not found: house style', 'error']]);
    assert.ok(doc.querySelector('#slNavList').innerHTML.includes('house style'));
    assert.ok(detail().includes('ctx.turnOn'));
});
