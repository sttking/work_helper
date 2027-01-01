// Purpose: invariant — a Schema Linking Training Set shows each turn's candidates under one row that names the question
// once, and the candidate rows under it do not repeat the question.
// web_quvi decision-training-linking-turn 의 사본 — 읽기는 fake host 의 앱 도구다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

const node = { nodeType: 'SCHEMA_LINKING', choices: [{ meaning: 'true' }, { meaning: 'false' }], fields: ['table', 'description', 'question'] };
const candidate = (id, table, workflowId) => ({ id, input: { table, description: 'd', question: 'monthly sales' }, answer: null,
    source: 'SAMPLE', status: 'USED', sourceWorkflowId: workflowId });
const page = [candidate(13, 'T3', 'wf-1'), candidate(12, 'T2', 'wf-1'), candidate(11, 'T1', 'wf-1')];
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items: page, total: page.length, distribution: {} });

const { mountDecisionTraining } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'SCHEMA_LINKING' });
await settle();

test('한 turn 의 후보는 질문을 한 번 보이는 묶음 줄 아래에 서고, 후보 줄은 질문을 되풀이하지 않는다', () => {
    const body = doc.getElementById('dtSetBody');
    const turns = body.querySelectorAll('tr.dt-turn');
    assert.equal(turns.length, 1);
    assert.ok(turns[0].textContent.includes('monthly sales'));
    const items = body.querySelectorAll('tr.dt-turn__item');
    assert.equal(items.length, 3);
    items.forEach(row => assert.ok(!row.textContent.includes('monthly sales'), 'the question is not repeated per candidate'));
});
