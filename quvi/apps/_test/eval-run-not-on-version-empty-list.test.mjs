// Purpose: incident — web_quvi EvalRunNotOnVersionEmptyListTest(Java view 시험) 이식. 2026-11-30 (#8545) 지금 version 에 없는
// Eval Case 만 든 Eval Run 을 Eval Case 목록에 걸면 '전체 0' 과 'Eval Case 가 없습니다' 만 떠, 결과가 사라졌는지 거르기가 잘못됐는지
// 알 수 없었다. 고른 run 하나로만 좁힌 목록이 비면 그 run 의 Eval Case 가 지금 version 에 없다고 말하고, 다른 거르기가 함께 걸렸으면
// 기본 문구를 둔다. 앱에서는 web_quvi 서버가 그리던 목록 조각을 화면(eval-cases.js)이 그린다 — 같은 문구 key 를 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, reopen } from './eval-cases-page.mjs';

const { doc, EvalCases } = await casesPage({
    tests: [],
    runResults: { results: [], hasMore: false },
    classify: { axis: 'HETEROGENEOUS', versionId: 100, groups: [], evalCaseIdToGroupKey: {} }
});
const emptyText = () => doc.getElementById('evalListContainer').querySelector('.data-grid__empty:not([data-list-reading])').textContent;

// 맨 주소로 다시 열면 이 문서에서 마지막으로 걸어 둔 거르기가 되살아난다 — 거르기 없는 경우를 먼저 본다.
test('run 을 고르지 않은 빈 목록은 기본 문구를 둔다', () => {
    assert.equal(emptyText(), 'eval.list.empty');
});

test('고른 run 만으로 좁힌 빈 목록은 그 run 의 Eval Case 가 지금 version 에 없다고 말한다', async () => {
    await reopen(EvalCases, '/admin/eval/cases?run=12');
    assert.equal(emptyText(), 'eval.list.emptyRunNotOnVersion');
});

test('검색어가 함께 걸린 빈 목록은 기본 문구를 둔다', async () => {
    await reopen(EvalCases, '/admin/eval/cases?q=sales&run=12');
    assert.equal(emptyText(), 'eval.list.empty');
});
