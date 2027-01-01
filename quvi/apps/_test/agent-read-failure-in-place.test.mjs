// Purpose: incident — 2026-12-30 야간 화면 리뷰(#13168): Agent 설정 읽기 넷이 모두 실패하면 구석 알림 넷이 떴다 사라지고 본문에는
// 설정이 없다는 말만 남아, 지워진 것으로 읽히고 다시 읽을 길이 없었다. 본문 한자리에 까닭과 [다시 읽기] 가 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, host, settle } from './agent-page.mjs';

const READS = ['ListAgentNodes', 'ListAgentPrompts', 'ListAgentTools', 'ListAgentResponseFormats'];
const { doc, alerts } = await agentPage({ roles: ['SL_EDITOR'] });
serveAgent({ groups: [{ agentType: 'ASK', nodes: [{ nodeType: 'SQL_AGENT', enabled: true }] }],
    branch: { versionId: 7, branchName: 'b1' } });
const answers = { ...host.reads };
const fail = names => READS.forEach(n => { host.reads[n] = names.includes(n) ? () => host.toolError('no access') : answers[n]; });

const box = () => doc.getElementById('plLoadFailed');
const body = () => doc.getElementById('plBody');

fail(READS);
const Agent = await openAgent();

test('넷을 모두 못 읽으면 알림 없이 본문 한자리에 까닭과 다시 읽기가 서고, 설정이 없다고 말하지 않는다', () => {
    assert.deepEqual(alerts, []);
    assert.equal(box().hidden, false);
    assert.equal(body().hidden, true);
    assert.match(box().innerHTML, /agent\.load\.failed\.reason\|no access/);
    assert.equal(box().querySelectorAll('li').length, 4);
    assert.doesNotMatch(doc.getElementById('plNav').innerHTML, /agent\.nav\.empty/);
});

test('다시 읽기를 누르면 다시 읽고, 읽히면 Node 목록이 선다', async () => {
    fail([]);
    doc.dispatch('click', box().querySelector('[data-agent-reload]'));
    await settle();
    assert.equal(box().hidden, true);
    assert.equal(body().hidden, false);
    assert.ok(doc.getElementById('plNav').querySelector('[data-node="SQL_AGENT"]'));
});

test('일부만 못 읽으면 읽은 것을 그리고 못 읽은 것만 알린다', async () => {
    fail(['ListAgentPrompts']);
    await Agent.open();
    await settle();
    assert.equal(box().hidden, true);
    assert.ok(doc.getElementById('plNav').querySelector('[data-node="SQL_AGENT"]'));
    assert.deepEqual(alerts, [['agent.load.prompts: no access', 'error']]);
});
