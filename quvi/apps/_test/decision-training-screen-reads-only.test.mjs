// Purpose: invariant — Decision Training only reads: the Training Set and Training Run tabs, an opened Training Example,
// an opened Training Run and the Decision Head table offer no control that writes, and using every one of them sends
// no POST — Training Examples, Training Runs and Decision Heads are written through the operator tools alone.
// web_quvi decision-training-screen-reads-only 의 사본 — 앱에는 POST 가 없고 쓰기는 편집 도구다: 「POST 가 나가지 않는다」는 「쓰는 도구를
// 부르지 않는다」다.
// Rule: DN-C4
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle, isWrite } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

const node = { nodeType: 'LABEL_REVIEW', choices: [{ meaning: 'asis' }, { meaning: 'reword' }],
    fields: ['column', 'label', 'question'], importsFromTrace: true, importsFromEvalCases: true };
const items = [
    { id: 1, input: { column: 'c1', label: 'L1', question: 'q' }, answer: 'asis', reference: 'reword', source: 'TRACE', status: 'USED' },
    { id: 2, input: { column: 'c2', label: 'L2', question: 'q' }, answer: '', source: 'SAMPLE', status: 'EXCLUDED', memo: 'm' }
];
const run = { id: 7, nodeType: 'LABEL_REVIEW', status: 'DONE', exampleCount: 40, heldOutCount: 40, modelName: 'm',
    createdAt: '2026-12-01T00:00:00', finishedAt: '2026-12-01T00:01:00',
    result: { trainCount: 40, folds: 5, failures: 0, accuracy: { head: 0.9, readout: 0.8 } } };
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items, total: items.length, distribution: { asis: 1 }, labeled: { asis: 1 }, minLabeled: 30 });
host.reads.GetDecisionTrainingExample = args => items.find(x => x.id === args.id);
host.reads.ListDecisionTrainingRuns = () => ({ runs: [run] });
host.reads.GetDecisionTrainingRun = () => run;

const { mountDecisionTraining, headTableHtml } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'LABEL_REVIEW' });
await settle();

/** 보이는 것만 — hidden 이 걸린 자신이나 조상 안의 것은 사람이 누를 수 없다. */
function shown(element) {
    for (let n = element; n && n !== doc.body; n = n.parentNode) if (n.hidden) return false;
    return true;
}

const fieldsIn = scope => ['input', 'textarea', 'select'].flatMap(tag => scope.querySelectorAll(tag)).filter(shown);
const buttonsIn = scope => scope.querySelectorAll('button').filter(shown);

function dialog() {
    return doc.body.children.find(n => n.querySelector && n.querySelector('[data-act="submit"], [data-act="close"]'));
}

test('Training Set 탭에는 거르기·새로고침·보기·쪽 넘기기 말고 누를 것이 없다', () => {
    const panel = doc.getElementById('dtPanel-set');
    assert.ok(!panel.hidden);
    assert.ok(panel.querySelectorAll('[data-open]').length === items.length, 'every row opens its example to read');
    assert.deepEqual(fieldsIn(panel).map(f => f.id), ['dtAnswer'], 'the answer filter is the only field');
    const odd = buttonsIn(panel).filter(b => !(b.id === 'dtSetRefresh' || b.hasAttribute('data-status') || b.hasAttribute('data-open')
        || b.id === 'dtSetPrev' || b.id === 'dtSetNext' || b.closest('.info-tip')));
    assert.deepEqual(odd.map(b => b.outerHTML || b.textContent), []);
});

test('Training Example 창은 고칠 칸 없이 읽기만 하고 닫기로 닫힌다', async () => {
    doc.dispatch('click', doc.querySelector('[data-open="1"]'));
    await settle();
    const open = dialog();
    assert.ok(open, 'the Training Example dialog is open');
    assert.deepEqual(fieldsIn(open), [], 'no field to change');
    assert.equal(open.querySelector('[data-act="submit"]').textContent.trim(), 'ops.close');
    assert.deepEqual(buttonsIn(open).filter(b => !['cancel', 'submit'].includes(b.getAttribute('data-act'))).map(b => b.textContent.trim()), []);
    await doc.dispatch('click', open.querySelector('[data-act="submit"]'));
    await settle();
    assert.ok(!doc.contains(open));
});

test('Training Run 탭과 그 run 의 창에는 실행·Apply 가 없다', async () => {
    await doc.dispatch('click', doc.getElementById('dtTab-run'));
    await settle();
    const panel = doc.getElementById('dtPanel-run');
    assert.ok(!panel.hidden);
    assert.deepEqual(fieldsIn(panel), []);
    assert.deepEqual(buttonsIn(panel).filter(b => !(b.id === 'dtRunRefresh' || b.hasAttribute('data-run') || b.closest('.info-tip')))
        .map(b => b.textContent.trim()), []);

    doc.dispatch('click', doc.querySelector('[data-run="7"]'));
    await settle();
    const open = dialog();
    assert.ok(open, 'the Training Run dialog is open');
    assert.deepEqual(open.querySelectorAll('[data-action]'), [], 'no action on the run');
    await doc.dispatch('click', open.querySelector('[data-act="close"]'));
    await settle();
});

test('Decision Head 표에는 고르기(위 카드의 배선) 말고 손잡이가 없다', () => {
    const box = doc.createElement('div');
    box.innerHTML = headTableHtml([{ id: 3, fits: true, accuracy: 0.9, served: { count: 0 } }], { chosenId: '3', choosable: true });
    assert.deepEqual(box.querySelectorAll('button').map(b => b.outerHTML || b.textContent), []);
    assert.deepEqual(box.querySelectorAll('input').map(i => i.getAttribute('data-wire')), ['ov_decisionHeadId']);
});

test('화면을 쓰는 내내 POST 는 한 번도 나가지 않는다', async () => {
    await doc.dispatch('click', doc.getElementById('dtTab-set'));
    await settle();
    await doc.dispatch('click', doc.querySelector('#dtStatus [data-status="EXCLUDED"]'));
    await settle();
    const answer = doc.getElementById('dtAnswer');
    answer.value = 'asis';
    await doc.dispatch('change', answer);
    await settle();
    await doc.dispatch('click', doc.getElementById('dtSetRefresh'));
    await settle();
    assert.ok(host.calls.length > 0);
    assert.deepEqual(host.calls.filter(c => isWrite(c.name)).map(c => c.name), []);
});
