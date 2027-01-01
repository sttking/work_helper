// Purpose: boundary — the app↔host seam that replaces web_quvi's REST reads. A read goes out as `tools/call` with the tool's
// arguments and comes back unwrapped to the shape web_quvi's REST gave (a list out of its one field), and a failure — the
// tool's own `isError` result or the host's JSON-RPC error — reaches the screen as web_quvi's REST failure did: an Error
// carrying the server's words, drawn as "could not load: <words>".
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage();
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const ORDERS = { tableId: 3, name: 'orders', visibility: 'INCLUDED' };

test('a list comes back as the array under its one field, and a read sends the tool its arguments', async () => {
    host.calls.length = 0;
    host.reads.ListSemanticTables = () => ({ tables: [ORDERS] });
    host.reads.ListSemanticColumns = (args) => ({ columns: [{ columnId: 31, tableId: args.tableId ?? 9, name: 'status' }] });
    host.reads.GetReferenceGraph = () => ({ columns: { 31: { exprCount: 1, testCount: 0 } }, expressions: {}, joins: {} });

    assert.deepEqual(await SemanticLayerAPI.getSemanticTables(1), [ORDERS]);
    assert.deepEqual((await SemanticLayerAPI.getSemanticColumns(3)).map(c => c.tableId), [3]);
    assert.deepEqual((await SemanticLayerAPI.getAllSemanticColumns(1)).map(c => c.tableId), [9]);
    assert.deepEqual(await SemanticLayerAPI.getReferenceGraph(1), { columns: { 31: { exprCount: 1, testCount: 0 } }, expressions: {}, joins: {} });
    assert.deepEqual(host.calls, [
        { name: 'ListTables', arguments: { area: 'semanticLayer', view: 'tables' } },
        { name: 'ListTables', arguments: { area: 'semanticLayer', view: 'columns', filters: { tableId: 3 } } },
        { name: 'ListTables', arguments: { area: 'semanticLayer', view: 'columns' } },
        { name: 'ListTables', arguments: { area: 'semanticLayer', view: 'referenceGraph' } },
    ]);
});

test('Semantic Context comes back in the REST shape, items and applicability, from ListContexts area semanticContext', async () => {
    const value = { items: [{ id: 9, kind: 'SKILL', title: 'revenue', active: true, citations: [] }], applicability: { slot: true, skillLinked: false } };
    host.reads.ListSemanticContext = () => value;
    host.calls.length = 0;
    assert.deepEqual(await SemanticLayerAPI.getSemanticContext(1), value);
    assert.deepEqual(host.calls, [{ name: 'ListContexts', arguments: { area: 'semanticContext', view: 'items' } }]);
});

test('the editors read views of ListTables area semanticLayer: the Masking Format list and the deployment fact share one, the previews take what is being written', async () => {
    host.reads.ListMaskingFormats = () => ({ formats: [{ id: 'LAST4' }] });
    host.reads.GetMaskingCapability = () => ({ atRestKeyPresent: false });
    host.reads.PreviewMaskingFormat = () => ({ valid: true, results: [] });
    host.reads.PreviewEncryption = () => ({ proxy: false });
    host.reads.GetSourceComments = () => ({ tracked: false });
    host.calls.length = 0;

    assert.deepEqual(await SemanticLayerAPI.getMaskFormats(), [{ id: 'LAST4' }]);
    assert.deepEqual(await SemanticLayerAPI.getMaskingCapability(), { atRestKeyPresent: false });
    await SemanticLayerAPI.previewMaskFormat('LAST4', ['1234']);
    await SemanticLayerAPI.previewEnc(9, { sql: 'select 1' });
    await SemanticLayerAPI.getSourceComments(9);
    assert.deepEqual(host.calls.map(c => c.arguments), [
        { area: 'semanticLayer', view: 'maskFormats' },
        { area: 'semanticLayer', view: 'maskFormats' },
        { area: 'semanticLayer', view: 'maskFormatPreview', filters: { format: 'LAST4', values: ['1234'] } },
        { area: 'semanticLayer', view: 'encryptionPreview', filters: { tableId: 9, sql: 'select 1' } },
        { area: 'semanticLayer', view: 'sourceComments', filters: { tableId: 9 } },
    ]);
});

// ListTables is an operator tool: its result is the tool's envelope, and a setting area's value sits under
// data.body.value.
const areaRead = (area, value) => ({ success: true, data: { view: area, body: { ops: ['update'], editable: false, fields: [], value } } });

test('the two masking settings are read with ListTables by area and unwrapped to the REST shape', async () => {
    host.calls.length = 0;
    const exceptions = { unreadable: false, groups: [{ group: 'CONSOLE', roles: ['SYSTEM_ADMIN'] }], exceptions: { CONSOLE: { SYSTEM_ADMIN: 'ORIGINAL' } } };
    host.tools.ListTables = (args) => args.area === 'maskPolicyFallback'
        ? areaRead(args.area, [{ id: '7', label: 'warehouse', name: 'secMaskEtc' }, { id: '8', label: 'ledger', name: null }])
        : areaRead(args.area, exceptions);

    assert.deepEqual(await SemanticLayerAPI.getMaskPolicyFallback(1), [
        { universeSourceId: 7, label: 'warehouse', name: 'secMaskEtc' },
        { universeSourceId: 8, label: 'ledger', name: null },
    ]);
    assert.deepEqual(await SemanticLayerAPI.getMaskingExceptions(), { ...exceptions, editable: false });
    assert.deepEqual(host.calls, [
        { name: 'ListTables', arguments: { area: 'maskPolicyFallback' } },
        { name: 'ListTables', arguments: { area: 'maskingExceptions' } },
    ]);
});

test('an area body cut for length is a failure, not an empty table', async () => {
    host.tools.ListTables = (args) => ({ success: true, data: { view: args.area, totalChars: 20000, offset: 0, nextOffset: 12000, bodyText: '{"ops"' } });
    await assert.rejects(SemanticLayerAPI.getMaskingExceptions(), /maskingExceptions/);
});

test('an isError result rejects with the server\'s words, as a REST failure did', async () => {
    host.reads.ListJoins = () => host.toolError('This person may not read the Semantic Layer.');
    await assert.rejects(SemanticLayerAPI.getJoins(1), { message: 'This person may not read the Semantic Layer.' });
});

test('a success that carries no structured result is a failure, not an empty list', async () => {
    host.reads.ListExpressions = () => ({ content: [{ type: 'text', text: '[]' }], isError: false, raw: true });
    await assert.rejects(SemanticLayerAPI.getExpressions(1), /ListTables returned no structured result/);
});

test('a refused read is drawn as the REST failure was — the toast for a list, "could not load" on the page', async () => {
    alerts.length = 0;
    host.reads.ListSemanticTables = () => ({ tables: [ORDERS] });
    host.reads.ListExpressions = () => host.toolError('denied');
    host.reads.ListJoins = () => ({ joins: [] });
    host.reads.GetReferenceGraph = () => host.pending();
    // The host could not call it at all — its JSON-RPC error, not a tool result.
    host.reads.ListSemanticColumns = () => { throw new Error('appTool.unavailable'); };
    SlExplorer.mount();
    await SlExplorer.load(1);
    assert.deepEqual(alerts, [['semantic_layer.explorer.loadFailed|denied', 'error']]);

    go('?table=orders&column=status', true);
    await host.settle();
    assert.match(doc.querySelector('#slDetailInner').innerHTML, /common\.loadFailed: appTool\.unavailable/);
});
