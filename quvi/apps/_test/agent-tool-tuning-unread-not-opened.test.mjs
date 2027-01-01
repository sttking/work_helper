// Purpose: incident — 2026-11-30 코드 리뷰: Agent 화면이 Branch 의 Tool Tuning 을 한 번 못 읽으면 빈 값을 쥐었고, 그대로 연
// Tool Tuning 창의 저장(통째로 바꾸기)이 그 Branch 의 Tool Tuning 을 모두 지웠다. 못 읽은 값으로는 창을 열지 않고, 열기 직전 다시 읽는다.
// web_quvi agent-tool-tuning-unread-not-opened 의 사본 — Tool Tuning 은 fake host 의 ListContexts·EditContext(toolTuning 영역)로 읽고
// 쓴다. 도구는 연결이 선 Branch 를 읽으므로 읽기에 versionId 가 실리는지는 보지 않는다.
// Rule: CTX-I10
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView, contextView, host as fakeHost, settle } from './agent-page.mjs';

const { doc, alerts } = await agentPage({ roles: ['SL_EDITOR'] });
const TOOLS = [{ id: 1, toolName: 'RunQuery', category: 'Query', description: 'Runs one SELECT.', productOwned: true, parameters: '{}' }];
const TUNED = { descriptions: { RunQuery: 'tuned text' }, responses: [] };

let tuningFails = true;
const tuningReads = [];
const posts = [];
serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: 'SQL_AGENT', enabled: true, toolCalling: true }] }],
    context: nodeType => contextView(nodeType, { toolCalling: true,
        tools: { entries: [{ name: 'RunQuery', category: 'Query', resident: true }] } }),
    editor: nodeType => editorView(nodeType, { toolCalling: true, tools: [{ name: 'RunQuery', category: 'Query', on: true }] }),
    tools: TOOLS,
    branch: { versionId: 7, branchName: 'b1' }
});
const routed = fakeHost.tools.ListContexts;
fakeHost.tools.ListContexts = (args) => {
    if (args.area !== 'toolTuning') return routed(args);
    tuningReads.push(args);
    if (tuningFails) return fakeHost.toolError('503');
    return { success: true, data: { body: { value: TUNED } } };
};
fakeHost.tools.EditContext = (args) => {
    posts.push(args);
    return { success: true, data: { decision: 'apply', result: TUNED } };
};
await openAgent();
doc.dispatch('click', doc.getElementById('plNav').querySelector('[data-node="SQL_AGENT"]'));
await settle();

const host = () => doc.getElementById('plNode');
const dialog = () => doc.body.querySelector('[data-act="submit"]');
const clickTuning = async () => {
    const button = host().querySelector('[data-tool-tuning]');
    assert.ok(button, 'tools 카드에 Tool Tuning 단추가 선다');
    doc.dispatch('click', button);
    await settle();
};

test('Tool Tuning 을 못 읽은 채로는 창이 열리지 않고 저장도 나가지 않는다 — 열기 직전 다시 읽어도 못 읽으면 실패를 알린다', async () => {
    assert.ok(tuningReads.length >= 1, '처음 그릴 때 Branch 의 Tool Tuning 을 읽는다');
    assert.doesNotMatch(host().innerHTML, /agent\.tuning\.pill/, '못 읽은 값으로 다듬음 표시를 세우지 않는다');

    const before = tuningReads.length;
    alerts.length = 0;
    await clickTuning();

    // 창이 열렸다면 사람이 그대로 저장한 것으로 친다 — 빈 값의 통째 바꾸기가 나가는지가 사고다.
    if (dialog()) { doc.dispatch('click', dialog()); await settle(); }
    assert.equal(posts.length, 0, '빈 값으로 Tool Tuning 을 통째 바꾸지 않는다');
    assert.equal(dialog(), null, '못 읽은 값으로 창을 열지 않는다');
    assert.equal(tuningReads.length, before + 1, '열기 직전 다시 읽는다');
    assert.ok(alerts.some(([message, type]) => type === 'error' && /agent\.tuning\.loadFailed/.test(message)), JSON.stringify(alerts));
});

test('다시 읽히면 저장된 Tool Tuning 을 든 창이 열리고, 저장은 그 값을 싣는다', async () => {
    tuningFails = false;
    await clickTuning();

    assert.ok(dialog(), '읽은 값으로 창이 열린다');
    assert.equal(doc.body.querySelector('[data-desc-text]').value, 'tuned text');
    doc.dispatch('click', dialog());
    await settle();

    assert.equal(posts.length, 1);
    assert.equal(posts[0].area, 'toolTuning');
    assert.deepEqual(posts[0].values.descriptions, { RunQuery: 'tuned text' });
});
