// Purpose: incident — web_quvi eval-run-compare-row-steady 이식. 2026-11 Eval Run 상세를 열자마자 비교 줄의 '이 Eval Run 에
// 없음' 칩을 눌렀는데 '나아짐' 이 눌렸다(UX-1130-44-8273). 비교 대상 칸이 목록을 받은 뒤 넓어지고 '변경 내역' 단추가 뒤늦게 끼어들어 칩
// 줄이 밀렸다. 비교 대상 칸은 처음부터 제 폭이고(eval-run-markup 이 CSS 를 잰다), 칩이 처음 그려질 때 '변경 내역' 단추는 이미
// 제자리에 서 있다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { runPage } from './eval-page.mjs';

// 비교 대상 목록과 변경 내역은 행보다 늦게 온다 — 이 시험 동안 끝내 오지 않는다.
const { doc } = await runPage({
    summary: { id: 7, status: 'COMPLETED', totalCount: 2, passCount: 1, failCount: 1 },
    cases: { baseRunId: 6, rows: [
        { displayNo: 1, viewEvalCaseId: 11, viewDisplayNo: 1, question: 'q1', change: 'BETTER', before: { bucket: 'FAIL' }, now: { bucket: 'PASS' } },
        { displayNo: 2, viewEvalCaseId: 12, viewDisplayNo: 2, question: 'q2', change: 'ONLY_BEFORE', before: { bucket: 'FAIL' }, now: null }
    ] },
    runList: () => host.pending(),
    settingsDiff: () => host.pending()
});

test('칩이 처음 그려질 때 변경 내역 단추는 응답 전에도 이미 서 있다', () => {
    assert.ok(doc.querySelector('#evalRunShows [data-show="gone"]'), 'chips drawn');
    const btn = doc.getElementById('evalRunSettingsDiff');
    assert.equal(btn.hidden, false);
    assert.equal(btn.disabled, true);
    assert.equal(btn.textContent, 'eval_run.settingsDiff.button –');
});

test('비교 대상이 된 Eval Run 이 판정 칸의 머리와 기본 칩(바뀜)을 정한다', () => {
    assert.equal(doc.getElementById('evalRunVerdictHead').textContent, 'eval_run.page.col.verdictPair #6 #7');
    const active = doc.querySelector('#evalRunShows .segmented__option--active');
    assert.equal(active.getAttribute('data-show'), 'changed');
    assert.equal(doc.getElementById('evalRunBody').querySelectorAll('tr').length, 1);
});
