// Purpose: invariant — where the Eval reads leave held-out Eval Cases out, the Eval Cases list says how many, and nothing on the
// screen calls a held-out case absent: an all-held-out list is not the "no Eval Cases yet" guide, a number that is not among the
// cases shown may be held-out, and so may the result a run does not show. Where nothing is left out the words stay as they were.
// Rule: TI-I98
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, reopen, evalCase, classification } from './eval-cases-page.mjs';

let rows = [evalCase(11, 1), evalCase(12, 2)];
let left = { cases: 3 };
const { doc, alerts, EvalCases } = await casesPage({
    tests: () => rows,
    classify: args => classification(args.axis, {}),
    history: [],
    runCases: { rows: [] },
    runResults: { results: [], hasMore: false },
    // 도구는 뺀 수를 body 곁에 싣는다 — 잘린 몸의 조각에도 같이 온다.
    beforeOpen: () => {
        const answer = host.tools.ReadEval;
        host.tools.ReadEval = async args => {
            const out = await answer(args);
            if (out && out.data && left[args.view]) out.data.heldOutNotShown = left[args.view];
            return out;
        };
    }
});
const $ = sel => doc.querySelector(sel);
const note = () => ($('#evalHeldOutNote').hidden ? null : $('#evalHeldOutText').textContent);

test('목록은 빼놓은 Held-out 의 수를 말하고, 뺀 것이 없으면 말하지 않는다', async () => {
    assert.equal(note(), 'eval.heldOut.notShown 3');
    left = {};
    await reopen(EvalCases, '/admin/eval/cases');
    assert.equal(note(), null);
});

test('Held-out 만 있어 빈 목록은 「아직 없다」 가 아니다', async () => {
    rows = [];
    left = { cases: 2 };
    await reopen(EvalCases, '/admin/eval/cases');
    assert.equal($('#evalEmptyGuide').hidden, true);
    assert.equal($('.eval__list-head').hidden, false);
    assert.equal(note(), 'eval.heldOut.notShown 2');
    assert.equal($('#evalListContainer .data-grid__empty').textContent, 'eval.heldOut.empty');
});

test('없는 번호를 열면 Held-out 일 수 있다고 말하고, 뺀 것이 없으면 없다고 말한다', async () => {
    rows = [evalCase(11, 1)];
    left = { cases: 2 };
    await reopen(EvalCases, '/admin/eval/cases/9');
    assert.equal($('#evalCaseView .empty-state').textContent, 'eval_explorer.case.missingOrHeldOut 9 2');
    left = {};
    await reopen(EvalCases, '/admin/eval/cases/9');
    assert.equal($('#evalCaseView .empty-state').textContent, 'eval_explorer.case.missing 9');
});

test('고른 run 이 결과를 빼놓았으면 돌리지 않았다고도, 저장된 결과가 없다고도 잘라 말하지 않는다', async () => {
    left = { cases: 1, runCases: 1, runResults: 1, classify: 1 };
    alerts.length = 0;
    await reopen(EvalCases, '/admin/eval/cases/1?run=7');
    assert.equal($('#evalCaseNoResult').textContent, 'eval_explorer.case.runNoteMissingOrHeldOut 7');
    assert.deepEqual(alerts, []);
    assert.equal($('#evalCaseTwins').textContent, 'eval_explorer.case.twinsNoneShown');
});
