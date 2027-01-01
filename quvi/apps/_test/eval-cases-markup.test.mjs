// Purpose: incident — web_quvi 의 EvalCaseListCountsKeepSlotTest · EvalCaseVerdictFilterWrapsTest · FilterRowSegmentedScrollsOnPhoneTest 가운데
// markup 을 읽는 쪽을 앱의 index.html 로 옮긴 것. 규칙(CSS) 쪽은 eval-cases-css.test.mjs 가 본다 —
// 규칙이 있어도 markup 이 그 클래스·자리에 서지 않으면 닿지 않는다. 날짜와 증상은 각 시험 곁에 적는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { screenMarkup, RUN_ROOT } from './eval-page.mjs';

const CASES_ROOT = 'eval-content';

// 2026-12 (UX-1207-08) 800 폭의 Eval Case 목록에서 판정 고르기 줄의 끝 칸 '미실행' 이 줄 밖으로 밀려 보이지 않았다.
test('Eval Case 목록의 판정 고르기는 꺾기 줄이다', () => {
    assert.match(screenMarkup(CASES_ROOT),
        /<div class="segmented[^"]*\bsegmented--wrap\b[^"]*" id="evalFilterStatusGroup"/);
});

// 2026-11 (UX-1126-09) 폰 폭(390×664)의 Eval Run 상세에서 보기 고르기 줄의 끝 칸이 화면 밖에서 잘려 누를 수 없었다.
test('Eval Run 상세의 보기 고르기는 조건 줄 바로 안에 서서 옆으로 미는 규칙이 닿는다', () => {
    assert.match(screenMarkup(RUN_ROOT),
        /<div class="admin-filters">(?:(?!<\/div>|<div)[\s\S])*<div class="segmented[^"]*" id="evalRunShows"/);
});
