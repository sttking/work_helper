// Purpose: incident — web_quvi eval-run-started-by-in-summary 이식. 2026-11 노트북 폭(1280)에서 Eval Run 상세 머리의 시작 시각이
// button 묶음에 밀려 말줄임으로 잘리고, 그 뒤의 걸린 시간과 실행한 사람은 보이지 않았다(UX-1129-11). 시작 시각·걸린 시간·실행한 사람은
// 요약 띠의 실행 조건 줄에 서고, 머리에는 run 이름만 남는다. 제목의 번호는 묶지 않는다(web_quvi EvalRunTitleNumberTest — 2026-11
// 목록의 "1234" 가 "Eval Run #1,234" 로 보였다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage } from './eval-page.mjs';
import { MESSAGES } from '../admin/shared/messages.js';

// summary 만 돌려준다 — 짝지은 행 읽기가 거절되어 머리와 요약 띠만 그린 채로 멈춘다.
const { doc } = await runPage({
    runId: 1234,
    summary: {
        id: 1234, status: 'COMPLETED', label: 'Agent #3', triggeredBy: 'user1',
        startedAt: '2026-11-29T01:00:00Z', finishedAt: '2026-11-29T01:01:05Z', totalCount: 2, passCount: 1, failCount: 1,
    }
});

test('시작 시각·걸린 시간·실행한 사람은 요약 띠의 실행 조건 줄에 서고, 머리에는 run 이름만 남는다', () => {
    const cond = doc.getElementById('evalRunCond').textContent;
    assert.match(cond, /eval\.runs\.col\.started/);
    assert.match(cond, /1m 5s/);
    assert.match(cond, /eval_run\.list\.col\.by\s*user1/);
    assert.equal(doc.getElementById('evalRunMeta').textContent, 'Agent #3');
});

test('제목의 번호는 화면 언어와 무관하게 목록·주소와 같은 숫자 그대로다', () => {
    assert.equal(doc.getElementById('evalRunTitle').textContent, 'eval_run.page.title 1234');
    for (const lang of ['ko', 'en']) {
        assert.match(MESSAGES[lang]['eval_run.page.title'], /Run #\{0\}$/, lang);
    }
});
