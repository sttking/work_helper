// Purpose: incident — 2026-12-01: SCHEMA_LINKING 의 안쪽 탭을 보던 중 주소창에 같은 화면의 `#LABEL_REVIEW/decision` 을 넣으면
// 주소는 LABEL_REVIEW 인데 화면은 앞 Node 탭에 머물렀다(#8591). 주소의 `#<node>/<안쪽 탭>` 만 바뀌어도 그 Node·안쪽 탭이 선다.
// web_quvi agent-node-hash-reopens-node 의 사본 — 앱은 주소가 frame-history 에 살고, 같은 화면의 뒤로·앞으로 가기는 화면의 `pop` 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODES = ['ORCHESTRATOR', 'LABEL_REVIEW'];
serveAgent({ groups: [{ agentType: 'ASK', nodes: NODES.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }] });
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');
const Agent = await openAgent();

const host = () => doc.getElementById('plNode');
const shownNode = () => host().querySelector('[data-node-bar]')?.getAttribute('data-node-bar');
const activeNodeTab = () => doc.getElementById('plNodeTabs').querySelector('.item-tab--active')?.getAttribute('data-ntab');
const selectedSection = () => host().querySelector('[role="tab"][data-node-section][aria-selected="true"]')?.getAttribute('data-node-section');
const goTo = async hash => {
    frameHistory.pushState(null, '', hash);
    await Agent.pop();
    await settle();
};

test('주소의 Node 부분만 바꾸면 그 Node 탭과 안쪽 탭이 선다', async () => {
    assert.equal(shownNode(), 'ORCHESTRATOR');

    await goTo('#LABEL_REVIEW/settings');
    assert.equal(activeNodeTab(), 'LABEL_REVIEW');
    assert.equal(shownNode(), 'LABEL_REVIEW');
    assert.equal(selectedSection(), 'settings');
    assert.equal(frameLocation.hash, '#LABEL_REVIEW/settings');
});

test('같은 Node 의 안쪽 탭만 바꾼 주소(뒤로·앞으로 포함)는 그 안쪽 탭을 연다', async () => {
    await goTo('#LABEL_REVIEW');
    assert.equal(shownNode(), 'LABEL_REVIEW');
    assert.equal(selectedSection(), 'prompt');
    assert.equal(frameLocation.hash, '#LABEL_REVIEW');

    await goTo('#ORCHESTRATOR');
    assert.equal(activeNodeTab(), 'ORCHESTRATOR');
    assert.equal(shownNode(), 'ORCHESTRATOR');
});

test('다른 탭을 보던 중 Node 주소를 넣으면 By node 탭으로 건너가 그 Node 를 연다', async () => {
    doc.dispatch('click', doc.getElementById('plTabs').querySelector('[data-tab="prompts"]'));
    await settle();
    assert.equal(frameLocation.hash, '');

    await goTo('?#LABEL_REVIEW/settings');
    assert.equal(doc.querySelector('[data-panel="node"]').hidden, false);
    assert.equal(shownNode(), 'LABEL_REVIEW');
    assert.equal(selectedSection(), 'settings');
});

test('없는 Node 를 가리키는 주소는 지금 보는 Node 의 주소로 되돌린다', async () => {
    await goTo('#NO_SUCH_NODE');
    assert.equal(shownNode(), 'LABEL_REVIEW');
    assert.equal(frameLocation.hash, '#LABEL_REVIEW/settings');
});
