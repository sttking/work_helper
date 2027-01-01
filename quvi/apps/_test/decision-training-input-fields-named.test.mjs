// Purpose: invariant — Training Example 창은 ANALYSIS_INTENT 가 주는 판정 입력 칸마다 문구 파일의 이름을 세우고, 코드 이름을 그대로
// 보이지 않는다. 문구 파일에 없는 칸 이름은 판정 대상에도 'Node 가 본 내용' 에도 서지 않는다.
// web_quvi decision-training-input-fields-named 의 사본 — 읽기는 fake host 의 앱 도구다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

// quvi-data 의 AnalysisIntentDecision 이 주는 판정 입력 칸
const FIELDS = ['question', 'earlierQuestions', 'earlierAnswer'];
const node = { nodeType: 'ANALYSIS_INTENT', choices: [{ meaning: 'not_analysis' }, { meaning: 'analysis' }], fields: FIELDS };
const example = {
    id: 1, source: 'MANUAL', status: 'USED', nodeType: 'ANALYSIS_INTENT', answer: 'analysis',
    input: { question: 'and by branch?', earlierQuestions: '- Why did sales drop?', earlierAnswer: 'Sales fell 12% in March.' }
};
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items: [example], total: 1, distribution: {} });
host.reads.GetDecisionTrainingExample = args => (args.id === 1 ? example : host.toolError('no example ' + args.id));

const { mountDecisionTraining } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'ANALYSIS_INTENT' });
await settle();

test('판정 입력 칸마다 문구 파일의 이름이 선다', async () => {
    doc.dispatch('click', doc.querySelector('[data-open="1"]'));
    await settle();
    const dialog = doc.body.children.find(n => n.querySelector && n.querySelector('[data-act="submit"]'));
    assert.ok(dialog, 'the Training Example dialog is open');
    const names = dialog.querySelectorAll('.dt-subject__label, .dt-context__label').map(n => n.textContent.trim());
    assert.equal(names.length, FIELDS.length, 'every field is shown once');
    for (const name of names) {
        assert.ok(name.startsWith('decision_training.'), `the field name comes from the string files, not the code name: ${name}`);
    }
});
