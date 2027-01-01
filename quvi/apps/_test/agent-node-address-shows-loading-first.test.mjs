// Purpose: incident — 2026-12-14: Agent 화면을 Node 탭 주소(`#SQL_AGENT/decoding`)로 직접 열면 Node 를 읽는 동안 판이 머리띠만 있는
// 빈 면으로 섰다(#10367). 주소가 가리키는 Node 의 머리띠와 불러오는 표시가 읽기 전에 먼저 서고, 읽고 나면 카드로 바뀐다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, editorView, contextView, settle } from './agent-page.mjs';

const NODE = 'LABEL_REVIEW';
const { doc } = await agentPage({ roles: ['SL_EDITOR'], address: '/admin/agent#' + NODE + '/settings' });
globalThis.Loading = { ...globalThis.Loading, html: () => '<div class="loading-status" data-test-loading></div>' };
// Node 를 읽는 두 요청은 열어 줄 때까지 붙들어 둔다
let release;
const gate = new Promise(r => { release = r; });
serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: NODE, enabled: true, toolCalling: false }] }],
    editor: nodeType => gate.then(() => editorView(nodeType)),
    context: nodeType => gate.then(() => contextView(nodeType))
});
// open 은 Node 를 다 읽어야 끝나므로 기다리지 않는다 — 읽는 동안의 판을 본다.
const { Agent } = await import('../admin/agent/agent.js');
Agent.mount();
const opened = Agent.open();
await settle();

const host = () => doc.getElementById('plNode');

test('주소로 연 Node 는 읽는 동안 머리띠와 불러오는 표시가 서고, 읽고 나면 카드로 바뀐다', async () => {
    assert.equal(host().querySelector('[data-node-bar]')?.getAttribute('data-node-bar'), NODE);
    assert.ok(host().querySelector('[data-test-loading]'), 'loading shown while the node is read');
    assert.equal(host().querySelector('[data-card]'), null);

    release();
    await opened;
    await settle();
    assert.equal(host().querySelector('[data-test-loading]'), null);
    assert.ok(host().querySelector('[data-card]'), 'cards stand after the read');
    assert.equal(host().querySelector('[role="tab"][data-node-section][aria-selected="true"]')?.getAttribute('data-node-section'), 'settings');
});
