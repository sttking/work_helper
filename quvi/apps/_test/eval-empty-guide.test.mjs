// Purpose: invariant — web_quvi eval-empty-guide 이식. 거르기 없이 읽은 Eval Case 목록이 0 건이면 Universe 에 Eval Case 가 없는
// 것이다: 걸 것 없는 거르기 줄·빈 표·⋯ 의 목록 전체의 일을 걷고 안내 카드 한 곳이 「없음」과 만드는 길을 말한다. 거르기가 걸린 0 건은
// 「맞는 것 없음」이라 거르기 줄을 남겨 걷을 수 있게 하고, Eval Case 가 생기면 카드는 걷힌다. 목록을 받는 동안은 둘 중 무엇인지
// 정하기 전이라 거르기 줄·표 대신 읽는 중 줄 하나만 서고, 받으면 걷힌다.
// 앱에서는 web_quvi 서버가 0 건을 그린 첫 화면(listPending) 자리에 목록 view(ReadEval cases)를 기다리는 동안이 선다. 머리줄의
// [새 Eval Case]·실행과 카드의 만들기·올리기 단추는 앱에 없다(채팅에서 에이전트가 한다) — 목록 전체의
// 일은 [화면의 결과 지우기], 화면 전체의 일은 [Eval Profiles] 로 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, reopen, evalCase, settle } from './eval-cases-page.mjs';

let rows = [];
let hold = null;
const { doc, EvalCases } = await casesPage({
    roles: ['SL_EDITOR'],
    tests: () => (hold ? hold.promise : rows),
    classify: { axis: 'HETEROGENEOUS', versionId: 100, groups: [], evalCaseIdToGroupKey: {} }
});
const $ = (sel) => doc.querySelector(sel);
const guideShown = () => $('#evalEmptyGuide').hidden === false;

/** 다음 목록 읽기를 붙잡는다 — release() 로 그때의 rows 를 답한다. */
function holdList() {
    let release;
    const promise = new Promise(r => { release = () => r([{ universeId: 1, versionId: 100, writable: true, tests: rows }]); });
    hold = { promise, release: () => { hold = null; release(); } };
    return hold;
}

test('거르기 없이 0 건이면 안내 카드만 서고 거르기 줄·표·목록 전체의 일은 걷힌다', () => {
    assert.equal(guideShown(), true);
    assert.equal($('.eval__list-head').hidden, true, '걸 것 없는 거르기 줄');
    assert.equal($('#evalListContainer').hidden, true, '빈 표 머리');
    assert.equal($('#evalClearResultsBtn').hidden, true, '지울 결과가 없다');
    assert.notEqual($('#evalProfilesBtn').hidden, true, '화면 전체의 일은 남는다');
    assert.equal($('#evalListPending').hidden, true, '읽는 중 줄은 걷혔다');
});

test('거르기가 걸린 0 건은 「맞는 것 없음」이다 — 거르기 줄과 빈 목록이 남고, 거르기를 걷으면 카드가 선다', async () => {
    await reopen(EvalCases, '/admin/eval/cases?q=net');
    assert.equal(guideShown(), false);
    assert.equal($('.eval__list-head').hidden, false);
    assert.equal($('#evalListContainer').hidden, false);
    assert.equal($('#evalFilterResetBtn').hidden, false, '걷을 자리가 선다');

    await doc.dispatch('click', $('#evalFilterResetBtn'));
    await settle();
    assert.equal(guideShown(), true);
    assert.equal($('.eval__list-head').hidden, true);
});

test('Eval Case 가 있으면 카드는 걷히고 목록이 선다', async () => {
    rows = [evalCase(11, 1), evalCase(12, 2), evalCase(13, 3)];
    await reopen(EvalCases, '/admin/eval/cases');
    assert.equal(guideShown(), false);
    assert.equal($('.eval__list-head').hidden, false);
    assert.equal($('#evalListContainer').hidden, false);
    assert.equal($('#evalClearResultsBtn').hidden, false);
});

test('목록을 받는 동안은 읽는 중 줄 하나만 서고 거르기 줄·표·카드는 감춘다 — 받으면 카드와 목록 중 하나로 정해 걷힌다', async () => {
    rows = [];
    let held = holdList();
    let opened = EvalCases.open();
    await settle();
    assert.equal($('#evalListPending').hidden, false, '읽는 중 줄');
    assert.equal(guideShown(), false, '아직 「없음」인지 모른다');
    assert.equal($('.eval__list-head').hidden, true);
    assert.equal($('#evalListContainer').hidden, true);
    held.release();
    await settle();
    await opened;
    assert.equal($('#evalListPending').hidden, true);
    assert.equal(guideShown(), true);
    assert.equal($('.eval__list-head').hidden, true);

    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', '/admin/eval/cases?q=net');
    held = holdList();
    opened = EvalCases.open();
    await settle();
    assert.equal($('#evalListPending').hidden, false);
    assert.equal(guideShown(), false, '앞서 선 카드도 읽는 동안은 걷힌다 — 읽는 중 줄 하나만 선다');
    assert.equal($('.eval__list-head').hidden, true);
    held.release();
    await settle();
    await opened;
    assert.equal($('#evalListPending').hidden, true);
    assert.equal(guideShown(), false);
    assert.equal($('.eval__list-head').hidden, false, '거르기가 걸린 0 건은 거르기 줄이 선다');
    assert.equal($('#evalListContainer').hidden, false);
});
