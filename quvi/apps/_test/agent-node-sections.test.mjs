// Purpose: refactor-safety — By node 의 Node 안쪽 탭: 고른 탭의 카드만 보이고 그 탭이 주소(#<node>/<탭>)에 실리며,
// Node 설정은 바꾼 칸만 먼저 보이고 Universe 설정·기본값을 따르는 칸은 접혀 있다가 펼쳐진다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODE = 'ORCHESTRATOR';
// 바꾼 칸은 maxIterations 하나 — 나머지(retryCount …)는 위 층을 따른다
serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: NODE, enabled: true, toolCalling: false }] }],
    editor: nodeType => editorView(nodeType, { override: { maxIterations: 11 } })
});
const { frameLocation } = await import('../admin/core/frame-history.js');
await openAgent();

const host = () => doc.getElementById('plNode');
const card = key => host().querySelector(`[data-card="${key}"]`);
const sectionTab = sec => host().querySelector(`[role="tab"][data-node-section="${sec}"]`);

test('처음에는 Prompt 탭의 카드만 보이고, 다른 탭을 고르면 그 카드만 보이며 주소에 탭이 실린다', async () => {
    assert.equal(card('system').hidden, false);
    assert.equal(card('node').hidden, true);
    assert.equal(frameLocation.hash, '');

    doc.dispatch('click', sectionTab('settings'));
    await settle();
    assert.equal(card('system').hidden, true);
    assert.equal(card('node').hidden, false);
    assert.equal(sectionTab('settings').getAttribute('aria-selected'), 'true');
    assert.equal(frameLocation.hash, `#${NODE}/settings`);
});

test('Node 설정은 바꾼 칸만 먼저 보이고, 따르는 칸은 펼치기를 눌러야 보인다', async () => {
    const row = key => card('node').querySelector(`[data-wire="${key}"]`).closest('.settings-field');
    assert.equal(row('ov_maxIterations').hidden, false);
    assert.equal(row('ov_retryCount').hidden, true);

    doc.dispatch('click', card('node').querySelector('[data-settings-following]'));
    await settle();
    assert.equal(row('ov_retryCount').hidden, false);
    assert.equal(card('node').hidden, false, '펼친 뒤에도 Node 설정 탭에 머문다');
});

test('고치는 칸이 있는 안쪽 탭에 점이 선다', async () => {
    const input = card('node').querySelector('[data-wire="ov_retryCount"]');
    input.value = '3';
    doc.dispatch('input', input);
    assert.ok(sectionTab('settings').classList.contains('pl-nbar__tab--dirty'));
    assert.ok(!sectionTab('prompt').classList.contains('pl-nbar__tab--dirty'));
});
