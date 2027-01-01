// Purpose: incident — 2026-10-29 코드 리뷰(#2569): Agent 화면에서 node 를 빨리 바꿔 고르면 앞 node 의 늦은 응답이 그 카드와
// 배선을 다시 그리고, node 를 못 읽으면 앞 node 의 카드가 남아, Apply 가 앞 node 의 prompt·tool·override 를 지금 고른 node 에 썼다.
// web_quvi agent-node-switch-stale-wiring 의 사본 — Apply 는 fake host 의 EditContext(agentNodes 영역)로 가고, 겨눈 Node 는 그 id 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView as emptyEditor, contextView as emptyContext, host as fakeHost, settle as tick } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODES = ['ORCHESTRATOR', 'PROSPECTOR'];
const contextView = nodeType => emptyContext(nodeType, {
    systemPrompt: { description: 'sys-' + nodeType, content: 'body of ' + nodeType } });
const editorView = nodeType => emptyEditor(nodeType, { systemPromptDescription: 'sys-' + nodeType,
    promptChoices: [{ description: 'sys-' + nodeType }], override: { maxIterations: nodeType === NODES[0] ? 11 : 22 } });

// 읽기를 붙잡아 두면 node 하나의 두 읽기(context·배선)가 쌓이고, 테스트가 순서를 골라 푼다.
let hold = false;
const held = [];
const posts = [];
const read = (nodeType, data) => {
    if (!hold) return data;
    return new Promise((resolve, reject) => held.push({ nodeType, ok: () => resolve(data), fail: () => reject(new Error('boom')) }));
};
serveAgent({
    groups: [{ agentType: 'ASK', nodes: NODES.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }],
    editor: nodeType => read(nodeType, editorView(nodeType)),
    context: nodeType => read(nodeType, contextView(nodeType)),
    branch: { versionId: 7, branchName: 'b1' }
});
// Node 배선의 Apply 는 agentNodes 영역의 카드다 — 겨눈 Node 는 id, 실은 배선은 values.
fakeHost.tools.EditContext = (args) => {
    if (args.area === 'agentNodes') posts.push({ nodeType: args.id, body: args.values || {} });
    return { success: true, data: { decision: 'apply', result: {} } };
};
await openAgent();

const host = () => doc.getElementById('plNode');
const shownNode = () => host().querySelector('[data-node-bar]')?.getAttribute('data-node-bar');
const pick = nodeType => doc.dispatch('click', doc.getElementById('plNav').querySelector(`[data-node="${nodeType}"]`));
const settle = async nodeType => { held.filter(h => h.nodeType === nodeType).forEach(h => h.ok()); await tick(); };

/** Node 설정 카드의 maxIterations 칸을 고치고 그 카드의 Apply 를 누른다 — 무엇이 어느 node 로 나갔는가를 돌려준다. */
async function editAndApply(value) {
    const input = host().querySelector('[data-wire="ov_maxIterations"]');
    assert.ok(input, 'Node 설정 카드의 maxIterations 칸이 서 있다');
    input.value = value;
    doc.dispatch('input', input);
    const apply = host().querySelector('[data-apply="node"]');
    assert.ok(apply, '고친 카드에 Apply 가 선다');
    posts.length = 0;
    hold = false;
    doc.dispatch('click', apply);
    await tick();
    return posts.slice();
}

test('앞 node 의 늦은 응답은 뒤에 고른 node 의 카드를 덮지 않고, Apply 는 지금 보이는 node 에 그 node 의 배선을 쓴다', async () => {
    hold = true;
    held.length = 0;
    pick(NODES[0]);
    await tick();
    pick(NODES[1]);
    await tick();
    await settle(NODES[1]);
    await settle(NODES[0]);

    assert.equal(shownNode(), NODES[1]);
    const sent = await editAndApply('33');
    assert.equal(sent.length, 1);
    assert.equal(sent[0].nodeType, NODES[1]);
    assert.equal(sent[0].body.systemPromptDescription, 'sys-' + NODES[1]);
});

test('고른 node 를 못 읽으면 앞 node 의 카드와 Apply 가 남지 않는다', async () => {
    hold = false;
    pick(NODES[0]);
    await tick();
    assert.equal(shownNode(), NODES[0]);
    const input = host().querySelector('[data-wire="ov_maxIterations"]');
    input.value = '44';
    doc.dispatch('input', input);
    assert.ok(host().querySelector('[data-apply="node"]'));

    hold = true;
    held.length = 0;
    pick(NODES[1]);
    await tick();
    held.forEach(h => h.fail());
    await tick();

    assert.equal(shownNode(), NODES[1]);
    assert.equal(host().querySelector('[data-apply]'), null);
    assert.equal(host().querySelector('[data-card]'), null);
    assert.match(host().querySelector('.empty-state').textContent, /agent\.load\.node/);
    hold = false;
});
