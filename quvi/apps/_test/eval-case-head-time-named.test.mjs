// Purpose: incident — web_quvi eval-case-head-time-named 이식. 2026-12-08 (#9636 UX-1208-22) 한 번도 돌리지 않은 Eval Case 페이지
// 머리의 [편집] 왼쪽에 이름 없는 '-' 한 글자가 홀로 서서 무엇이 없다는 것인지 알 수 없었고, 없다는 것은 아래 판정 카드가 이미 말했다.
// 페이지 머리에는 목록의 열 이름이 없으니 결과가 없으면 시간 칸을 비우고, 있으면 값에 이름('답')을 붙인다. 목록 행은 결과가 없으면 '-'
// 이고, 있으면 같은 값·같은 이름이 선다. 앱에서는 web_quvi 가 손으로 지은 두 자리 대신 화면 모듈이 그린 Eval Case 페이지와 목록 행을 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, reopen, evalCase } from './eval-cases-page.mjs';

const ID = 7;
const { doc, EvalCases } = await casesPage({
    address: '/admin/eval/cases/' + ID,
    tests: [evalCase(ID, ID)],
    history: [],
});
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

const timeSlot = () => doc.getElementById(`eval-time-slot-${ID}`).textContent.trim();

// 행의 시간은 '답' 시간(nl2sqlTimeMs) 하나이고 소수 한 자리다.
const passed = { isPass: true, bucket: 'PASS', predSql: 'SELECT 1', nl2sqlTimeMs: 1234 };

test('Eval Case 페이지 머리 — 결과가 없으면 시간 칸은 비고, 있으면 이름을 단 값이 선다', () => {
    assert.ok(doc.querySelector(`[data-eval-case][data-eval-case-id="${ID}"]`), 'Eval Case 페이지가 섰다');
    assert.equal(timeSlot(), '', '돌린 적 없는 케이스를 연 첫 그리기');
    Renderer.clearRow(ID);
    assert.equal(timeSlot(), '');
    Renderer.renderRow(ID, passed);
    assert.equal(timeSlot(), 'eval_run.time.label.answer1.2s');
});

test('목록 행 — 결과가 없으면 -, 있으면 이름을 단 같은 값이 선다', async () => {
    await reopen(EvalCases, '/admin/eval/cases');
    assert.ok(doc.querySelector(`#evalListContainer .data-grid__row[data-eval-case-id="${ID}"]`), '목록 행이 섰다');
    assert.equal(timeSlot(), '-');
    Renderer.clearRow(ID);
    assert.equal(timeSlot(), '-');
    Renderer.renderRow(ID, passed);
    assert.equal(timeSlot(), 'eval_run.time.label.answer1.2s');
});
