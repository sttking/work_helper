// Purpose: invariant — ANALYSIS_INTENT 예제 창은 Training Run 이 그 질문 앞에 붙이는 앞 교환을 보이고, 붙지 않는 예제만
// 「학습에 실리지 않음」으로 표시한다. 가져온 Trace 예제도 head 가 판정해 교환이 남은 turn 이면 앞 교환이 붙는다.
// web_quvi decision-training-trace-example-earlier-exchanges 의 사본 — 예제 하나의 읽기는 fake host 의 GetDecisionTrainingExample 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

const node = { nodeType: 'ANALYSIS_INTENT', choices: [{ meaning: 'A' }, { meaning: 'B' }], fields: ['question', 'earlierQuestions'] };
const input = { question: 'and by branch?', earlierQuestions: '- Why did sales drop?' };
const exchange = { question: 'Why did sales drop?', answer: null, workflowId: 'wf-1' };
const examples = [
    { id: 1, input, answer: '', source: 'TRACE', status: 'USED', nodeType: 'ANALYSIS_INTENT', earlierExchanges: [exchange] },
    { id: 2, input, answer: '', source: 'TRACE', status: 'USED', nodeType: 'ANALYSIS_INTENT', earlierExchanges: [] },
    { id: 3, input, answer: '', source: 'MANUAL', status: 'USED', nodeType: 'ANALYSIS_INTENT' }
];
const requested = [];
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
// 목록의 행에는 앞 교환이 없다
host.reads.ListDecisionTrainingExamples = () => {
    const rows = examples.map(({ earlierExchanges, ...row }) => row);
    return { items: rows, total: rows.length, distribution: {} };
};
host.reads.GetDecisionTrainingExample = args => {
    requested.push(args.id);
    return examples.find(e => e.id === args.id);
};

const { mountDecisionTraining } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'ANALYSIS_INTENT' });
await settle();

async function openDialog(id) {
    doc.dispatch('click', doc.querySelector(`[data-open="${id}"]`));
    await settle();
    const dialog = doc.body.children.find(n => n.querySelector && n.querySelector('[data-act="submit"]'));
    assert.ok(dialog, 'the Training Example dialog is open');
    return dialog;
}

async function close(dialog) {
    await doc.dispatch('click', dialog.querySelector('[data-act="cancel"]'));
    await settle();
}

const UNTRAINED = 'decision_training.edit.earlierQuestions.untrained';

test('앞 교환이 붙는 Trace 예제는 앞 교환을 보이고 학습에 실리지 않음 표시가 없다', async () => {
    const dialog = await openDialog(1);
    assert.ok(requested.includes(1), 'the example is read whole, with its earlier exchanges');
    assert.ok(dialog.textContent.includes('Why did sales drop?'));
    assert.ok(!dialog.textContent.includes(UNTRAINED));
    await close(dialog);
});

test('앞 교환이 붙지 않는 Trace 예제는 질문만 학습한다고 표시한다', async () => {
    const dialog = await openDialog(2);
    assert.ok(dialog.textContent.includes(UNTRAINED));
    await close(dialog);
});

test('사람이 쓴 예제는 앞 교환을 불러오지 않고 질문만 학습한다고 표시한다', async () => {
    const dialog = await openDialog(3);
    assert.ok(!requested.includes(3));
    assert.ok(dialog.textContent.includes(UNTRAINED));
    await close(dialog);
});
