// Purpose: invariant — 화면에 보이는 Eval Case 번호는 삭제로 번호가 당겨진 뒤의 번호를 따른다. 목록을 열어 둔 채 다른 탭이나
// 에이전트가 Eval Case 를 지웠으면, 돌아왔을 때 목록의 행과 navigator 의 색인·건수가 지운 것 없이 새 번호로 선다.
// Rule: TI-C5
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, classification, evalCase, settle } from './eval-cases-page.mjs';

const before = [evalCase(11, 1), evalCase(12, 2), evalCase(13, 3), evalCase(14, 4), evalCase(15, 5)];
// 13 을 지운 뒤 — 뒤의 두 케이스가 당겨진다.
const after = [evalCase(11, 1), evalCase(12, 2), evalCase(14, 3), evalCase(15, 4)];
let rows = before;
const { doc, EvalCases } = await casesPage({
    tests: () => rows,
    classify: () => classification('HETEROGENEOUS', { orders: [11, 14], users: rows.map(r => r.id).filter(id => id !== 11 && id !== 14) })
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const shown = () => doc.querySelectorAll('#evalListContainer .data-grid__row')
    .map(row => [Number(row.dataset.evalCaseId), Number(row.querySelector('[data-case-open]').dataset.caseOpen)]);
const numbers = (list) => list.map(r => [r.id, r.displayNo]);
const total = () => doc.querySelector('#evalFilterStatusGroup [data-status="all"] .segmented__count').textContent;
const comeBack = async () => { doc.dispatchEvent({ type: 'visibilitychange' }); await settle(); };

test('다른 곳에서 Eval Case 를 지운 뒤 돌아오면 목록과 색인이 당겨진 번호로 선다', async () => {
    assert.deepEqual(shown(), numbers(before));
    rows = after;
    await comeBack();
    assert.deepEqual(shown(), numbers(after));
    assert.equal(nav.displayNoOf(15), 4);
    assert.equal(nav.displayNoOf(13), null);
    assert.equal(total(), '4');
    assert.deepEqual(nav.shownIds(), [11, 12, 14, 15]);
});

test('연 Eval Case 의 묶음 이름은 번호가 당겨져도 그 케이스의 것이다', async () => {
    rows = before;
    await comeBack();
    EvalCases.openCase(4, false);
    await settle();
    const crumb = () => doc.getElementById('evalCaseCrumbGroup').textContent;
    assert.equal(crumb(), ' / orders');
    rows = after;
    await comeBack();
    assert.equal(crumb(), ' / orders', '4 번은 이제 users 묶음의 다른 케이스다');
});
