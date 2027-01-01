// Purpose: incident — 2026-12-01 Threshold 칸을 치는 중에 범위만 짚도록 바꾸며 판정 방식 카드의 INPUT 을 모두 그 길에 태웠더니,
// head 표의 고르기 단추(radio)도 거기 걸려 head 를 바꿔도 앞 head 의 Threshold 가 draft 에 남고 카드가 다시 그려지지 않았다.
// head 를 고르면 Threshold 는 기본으로 돌아가고 카드가 그 head 로 다시 그려진다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, editorView } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODE = 'SCHEMA_LINKING';
const point = threshold => ({ threshold, questionCoverage: 0.9, resultTokens: 100, candidateShare: 0.4 });
// head id 가 1 보다 크면 Threshold 범위 검사에 걸리는 값이다 — radio 가 그 길을 타면 칸이 사유를 단다
const heads = [{ id: 1, thresholds: [point(0.3)] }, { id: 7, thresholds: [point(0.6)] }];
const host = serveAgent({
    groups: [{ agentType: 'ASK', nodes: [{ nodeType: NODE, enabled: true, toolCalling: false }] }],
    editor: nodeType => editorView(nodeType, { override: { decisionMode: 'HEAD', decisionHeadId: 1, decisionThreshold: 0.3 } }),
    context: nodeType => ({ nodeType, contextName: 'schema_linking', toolCalling: false, systemPrompt: { description: 'sys', content: 'body' } })
});
host.reads.GetDecisionTrainingSummary = () => ({ backend: 'HEAD', mode: 'HEAD', accuracy: null, reason: null, headId: 1 });
host.reads.ListDecisionTrainingHeads = () => ({ heads });

// 카드는 판정 요약과 head 를 읽고 decision-training.js 를 동적으로 불러온 뒤에야 선다 — CI 가 바쁘면 고정 횟수의 tick 으로는 모자란다.
// 서면 곧바로 끝나므로 상한은 넉넉히 둔다 — 5초로는 다른 일과 CPU 를 나눌 때 카드가 서기 전에 지났다. 지나면 그 사실로 실패한다.
const until = async (ok, ms = 60_000) => {
    const end = Date.now() + ms;
    while (!ok()) {
        if (Date.now() >= end) throw new Error(`waited ${ms} ms for: ${ok}`);
        await new Promise(r => setTimeout(r, 5));
    }
};
const { Agent } = await import('../admin/agent/agent.js');
Agent.mount();
Agent.open();

const card = () => doc.getElementById('plNode').querySelector('[data-card="decision"]');
const pick = id => card().querySelector(`input[name="plDmHeadPick"][value="${id}"]`);
await until(() => card());

test('head 표에서 다른 head 를 고르면 Threshold 가 기본으로 돌아가고 카드가 그 head 로 다시 그려진다', async () => {
    const radio = pick(7);
    assert.ok(radio, 'head 표의 고르기 단추가 선다');

    radio.checked = true;
    doc.dispatch('input', radio);
    doc.dispatch('change', radio);
    await until(() => card() && pick(7) && pick(7) !== radio);

    assert.notStrictEqual(pick(7), radio, '카드를 다시 그린다');
    assert.equal(pick(7).getAttribute('aria-invalid'), null, 'head 고르기는 Threshold 범위 검사를 타지 않는다');
    const options = [...card().querySelectorAll('#plDmThreshold option')];
    assert.ok(options.some(o => o.getAttribute('value') === '0.6'), 'Threshold 칸은 고른 head 가 잰 값을 보인다');
    assert.ok(!options.some(o => o.getAttribute('value') === '0.3'), '앞 head 의 Threshold 는 남지 않는다');
});
