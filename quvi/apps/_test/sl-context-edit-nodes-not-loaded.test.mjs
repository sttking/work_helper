// Purpose: incident — node 후보를 받지 못한(또는 아직 받는) 편집 판은 SQL_AGENT 밖의 자리를 그리지 못한다. 그때 저장하면서 자리를
// 보내면 적혀 있던 다른 Node 가 지워진다 — 후보 없이는 자리를 보내지 않고, 받지 못한 것을 알린다. 자리를 바꾸지 않았으면 보내지 않는다.
// web_quvi src/test/js/sl-context-edit-nodes-not-loaded.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call 로(자리는 EditContext
// 의 area semanticContext update, 후보는 ListContexts 의 그 area 가 말하는 nodes 의 값).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage();
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push({ msg, type }) };
// 본문 속 [[인용]] 을 칩으로 바꾸는 걸음만 쓰는 것 — 이 test 의 본문에는 인용이 없다.
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const item = { id: 9, kind: 'MEMORY', title: 'rule1', body: 'text', active: true, citations: [],
    nodes: ['SQL_AGENT', 'QUVI_BOT'], agentTypes: ['NL2SQL', 'BOT'] };
let nodesCall;
host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [item] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.tools.ListContexts = () => nodesCall();
host.tools.EditContext = () => ({ success: true, data: { message: 'saved' } });

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

const writes = () => host.calls.filter(c => c.name === 'EditContext').map(c => c.arguments);

async function editAndSave() {
    alerts.length = 0;
    go('?tab=context&item=rule1', true);
    await host.settle();
    host.calls.length = 0;
    doc.querySelector('#slDetailInner [data-act="sc-edit"]').click();
    await host.settle();
    return async () => {
        doc.querySelector('#scBody').value = 'changed';
        doc.querySelector('#slDetailInner [data-act="sc-save"]').click();
        await host.settle();
    };
}

const fieldsWith = (values) => ({ success: true, data: { view: 'semanticContext', body: { ops: ['enable', 'disable', 'update'], fields: [
    { name: 'agentTypes', type: 'array', values: ['NL2SQL', 'BOT', 'ORCHESTRATOR'] }, { name: 'nodes', type: 'array', values } ], value: {} } } });

test('node 후보를 받지 못한 채 저장해도 SQL_AGENT 밖의 자리를 보내지 않고, 받지 못한 것을 알린다', async () => {
    nodesCall = () => { throw new Error('boom'); };
    const save = await editAndSave();
    await save();
    assert.deepEqual(writes(), [{ type: 'memory', name: 'rule1', content: 'changed' }]);
    assert.ok(alerts.some(a => a.type === 'error' && a.msg.startsWith('semantic_layer.explorer.loadFailed')));
});

test('node 후보를 받기 전에 저장해도 자리를 보내지 않는다', async () => {
    nodesCall = () => host.pending();
    const save = await editAndSave();
    await save();
    assert.deepEqual(writes(), [{ type: 'memory', name: 'rule1', content: 'changed' }]);
});

test('node 후보를 받았고 자리를 바꾸지 않았으면 자리를 보내지 않는다', async () => {
    nodesCall = () => fieldsWith(['SCHEMA_LINKING', 'SQL_AGENT', 'QUVI_BOT']);
    const save = await editAndSave();
    await save();
    assert.deepEqual(writes(), [{ type: 'memory', name: 'rule1', content: 'changed' }]);
});

test('자리를 바꾸면 그 탭의 설정 영역으로 이름을 겨눠 보낸다 — SQL_AGENT 는 늘 남는다', async () => {
    nodesCall = () => fieldsWith(['SCHEMA_LINKING', 'SQL_AGENT', 'QUVI_BOT']);
    const save = await editAndSave();
    const schemaLinking = doc.querySelector('[data-sc-node="SCHEMA_LINKING"]');
    schemaLinking.checked = true;
    await doc.dispatch('change', schemaLinking);
    await save();
    assert.deepEqual(writes(), [
        { type: 'memory', name: 'rule1', content: 'changed' },
        { area: 'semanticContext', op: 'update', id: 'rule1', values: { agentTypes: ['NL2SQL', 'BOT'], nodes: ['SQL_AGENT', 'SCHEMA_LINKING', 'QUVI_BOT'] } }
    ]);
});
