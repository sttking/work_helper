// Purpose: invariant — web_quvi eval-nav-status-counts 이식. Eval Case 목록의 판정 칩이 드는 건수는 지금 분류·거르기에 드는
// Eval Case 전부의 것이다. 판정 칩 하나를 골라도 다른 칩의 건수는 줄지 않고(고르면 몇 건이 남는지를 말하는 수다), 색인을 받기 전에는
// 0 이 아니라 기다림(–)이다. 지워서 색인을 다시 받는 동안에도 지운 것을 센 낡은 건수 대신 기다림이다. 최신 결과를 받기 전에는 판정별
// 칸이 기다림(–)이다 — 비어 있는 store 를 "돌리지 않았다" 로 읽어 미실행으로 세지 않는다.
// 앱에서는 색인이 목록과 같은 view(ReadEval cases)이고 최신 결과가 view latestResults 다. 머리줄의 [보이는 것 실행 | ▾] 는 앱에
// 없다(실행은 채팅에서 에이전트가 한다) — 그 대상이던 shownIds 를 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, evalCase, savedResult, settle } from './eval-cases-page.mjs';

const lists = (tests) => [{ universeId: 1, versionId: 100, writable: true, tests }];
const ROWS = [11, 12, 13, 14, 15].map((id, i) => evalCase(id, i + 1));
// 11·12 Pass, 13 Fail, 14·15 미실행
const LATEST = [savedResult(11, 40), savedResult(12, 40), savedResult(13, 40, { bucket: 'FAIL', overallPassed: false })];
// 화면이 처음 설 때의 색인(목록과 같은 읽기)을 붙잡아 둔다 — 첫 시험이 풀어 준다.
let holdIndex = true;
let releaseIndex = null;
let holdLatest = false;
let releaseLatest = null;
const { doc, EvalCases } = await casesPage({
    tests: () => (holdIndex ? new Promise(r => { releaseIndex = () => r(lists(ROWS)); }) : ROWS),
    latest: () => (holdLatest ? new Promise(r => { releaseLatest = () => r(LATEST); }) : LATEST),
    classify: { axis: 'HETEROGENEOUS', versionId: 100, groups: [], evalCaseIdToGroupKey: {} }
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const count = s => doc.querySelector(`#evalFilterStatusGroup [data-status="${s}"] .segmented__count`).textContent;
const statusChip = s => doc.querySelector(`#evalFilterStatusGroup [data-status="${s}"]`);

test('색인을 받기 전에는 건수가 기다림이고, 받으면 판정마다 센다', async () => {
    assert.equal(count('all'), '–', '모르는 동안은 0 이 아니라 기다림이다');
    assert.equal(count('notRun'), '–');
    holdIndex = false;
    releaseIndex();
    await settle();
    assert.deepEqual(['all', 'success', 'grain', 'fail', 'notRun'].map(count), ['5', '2', '0', '1', '2']);
});

test('Eval Case 를 지워 색인을 다시 받는 동안 건수는 낡은 값이 아니라 기다림이다', async () => {
    holdIndex = true;
    const done = nav.reload();
    await settle();
    assert.deepEqual(['all', 'success', 'fail', 'notRun'].map(count), ['–', '–', '–', '–']);
    holdIndex = false;
    releaseIndex();
    await done;
    assert.deepEqual(['all', 'success', 'fail', 'notRun'].map(count), ['5', '2', '1', '2']);
});

test('판정 칩 하나를 골라도 다른 칩의 건수는 그대로다 — 실행 대상만 좁혀진다', async () => {
    await doc.dispatch('click', statusChip('fail'));
    await settle();
    try {
        assert.deepEqual(['all', 'success', 'fail', 'notRun'].map(count), ['5', '2', '1', '2']);
        assert.deepEqual(nav.shownIds(), [13]);
    } finally {
        await doc.dispatch('click', statusChip('all'));
        await settle();
    }
});

test('최신 결과를 받기 전에는 판정별 칸이 기다림이고, 받으면 판정마다 센다', async () => {
    holdLatest = true;
    const opened = EvalCases.open();
    await settle();
    assert.equal(typeof releaseLatest, 'function', '다시 선 화면은 최신 결과를 다시 받는다');
    assert.equal(EvalCases.resultsPending(), true);
    assert.deepEqual(['all', 'success', 'grain', 'fail', 'notRun'].map(count), ['5', '–', '–', '–', '–'],
        '거르지 않은 목록의 건수는 색인만으로 안다');
    holdLatest = false;
    releaseLatest();
    await opened;
    await settle();
    assert.deepEqual(['all', 'success', 'grain', 'fail', 'notRun'].map(count), ['5', '2', '0', '1', '2']);
});
