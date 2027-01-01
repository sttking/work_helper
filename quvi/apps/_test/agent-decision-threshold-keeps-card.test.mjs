// Purpose: incident — 2026-12-01 Provider Decision 의 Threshold 칸에 값을 치고 바로 [Node 구성 적용] 을 누르면, 그 blur 의
// change 가 판정 방식 카드를 다시 그려 누름이 삼켜졌다(확인 창이 두 번째 누름에야 떴다). 치는 동안 손잡이가 서고 카드는 그대로다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODE = 'SCHEMA_LINKING';
const fake = serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: NODE, enabled: true, toolCalling: false }] }],
    editor: nodeType => editorView(nodeType, { override: { decisionMode: 'PROVIDER' } }),
    context: nodeType => ({ nodeType, contextName: 'schema_linking', toolCalling: false, systemPrompt: { description: 'sys', content: 'body' } })
});
fake.reads.GetDecisionTrainingSummary = () => ({ backend: 'PROVIDER', mode: 'PROVIDER', accuracy: null, reason: null, headId: null });
fake.reads.ListDecisionTrainingHeads = () => ({ heads: [] });

// 카드는 판정 요약과 head 를 읽고 decision-training.js 를 동적으로 불러온 뒤에야 선다 — CI 가 바쁘면 고정 횟수의 tick 으로는 모자란다.
// 서면 곧바로 끝나므로 상한은 넉넉히 둔다 — 5초로는 다른 일과 CPU 를 나눌 때 카드가 서기 전에 지났다. 지나면 그 사실로 실패한다.
const until = async (ok, ms = 60_000) => {
    const end = Date.now() + ms;
    while (!ok()) {
        if (Date.now() >= end) throw new Error(`waited ${ms} ms for: ${ok}`);
        await new Promise(r => setTimeout(r, 5));
    }
};
await openAgent();

const host = () => doc.getElementById('plNode');
const card = () => host().querySelector('[data-card="decision"]');
const threshold = () => card().querySelector('[data-wire="ov_decisionThreshold"]');

test('Threshold 를 치는 동안 [Node 구성 적용] 이 서고, 칸을 떠나도 카드를 다시 그리지 않는다', async () => {
    doc.dispatch('click', host().querySelector('[role="tab"][data-node-section="decision"]'));
    await until(() => card());
    const input = threshold();
    assert.ok(input, 'Provider Decision 인 Linking Node 에는 Threshold 칸이 선다');
    assert.equal(card().querySelector('[data-apply="decision"]'), null);

    input.value = '0.3';
    doc.dispatch('input', input);
    assert.ok(card().querySelector('[data-apply="decision"]'), '초점이 나가기 전에 손잡이가 서 있다');

    doc.dispatch('change', input);
    await settle();
    assert.strictEqual(threshold(), input, '칸을 떠나도 카드가 그대로라 그 사이의 누름이 삼켜지지 않는다');
    assert.ok(card().querySelector('[data-apply="decision"]'));
});
