// Purpose: incident — web_quvi eval-case-result-limit-reason 이식. 2026-12 (#8591) Tool 호출 상한 1 인 Eval Case 를 실행한 직후 결과
// 칸은 결과 비교 이유만 읽어, 머리는 Fail 인데 이유 줄이 없었다(상한을 넘었다는 사실은 Eval Run 상세로 가야 보였다). 결과 칸의 이유는 실행
// 직후든 저장된 결과든 Time·Trajectory 축 사유를 함께 보이고, 상한에 걸린 것은 Eval Run 상세와 같은 줄(무엇이 · 잰 값 > 상한 · 정한 곳)로
// 그린다. 앱에서는 그 Eval Case 의 저장값(`[data-eval-case-data]`)을 화면 모듈이 그린 Eval Case 페이지가 싣는다 — 상한을 정한
// 케이스(#7)와 비워 둔 케이스(#8)를 열어 본다. 저장값을 모르는 자리는 web_quvi 처럼 저장값 칸 없는 결과 칸 하나로 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, evalCase } from './eval-cases-page.mjs';
import { settle } from './eval-page.mjs';

const { doc, EvalCases } = await casesPage({
    address: '/admin/eval/cases/7',
    tests: [evalCase(7, 7, { maxTotalToolCalls: 1 }), evalCase(8, 8)],
    history: [],
});
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');
const { mapLatestDto } = await import('../admin/eval/eval-result-map.js');

async function openCase(no) {
    EvalCases.openCase(no);
    await settle();
}

function slotAfter(id, result) {
    Renderer.renderEvalArea(id, result);
    return doc.getElementById(`eval-eval-slot-${id}`);
}

const preview = { totalRows: 1, columns: ['n'], head: [[1]], tail: [] };

test('실행 직후 응답의 Tool 호출 상한 사유는 결과 비교가 통과여도 이유 칸에 상한 줄로 서고, 정한 곳은 그 Eval Case 다', async () => {
    await openCase(7);
    const live = {
        isPass: false, overallPassed: false, resultPassed: true, trajectoryPassed: false,
        trajectoryFailReason: 'total_tool_calls=2 > max 1',
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1, reason: null },
    };
    const hit = slotAfter(7, live).querySelector('.eval__eval-reason .eval__limit-hit');
    assert.ok(hit, '상한 줄이 이유 칸에 선다');
    assert.match(hit.textContent, /eval_run\.page\.limitHit\.total\s+eval_run\.page\.toolCalls 2\s*>\s*eval_run\.page\.limitHit\.max eval_run\.page\.toolCalls 1/);
    assert.match(hit.textContent, /eval_run\.page\.limitHit\.source\.case/);
});

test('저장된 결과도 세 축의 사유를 모두 보인다 — 비워 둔 상한은 전역이 정한 것이고, 상한 밖 사유는 이유 글에 남는다', async () => {
    await openCase(8);
    const saved = mapLatestDto({
        id: 11, runId: 3, overallPassed: false, resultPassed: false, trajectoryPassed: false,
        goldResultPreview: preview, predResultPreview: preview,
        resultFailReasonText: '행 수가 다릅니다',
        trajectoryFailReasonText: 'total_tool_calls=12 > max 10; Expected Call 누락: ExecuteSql',
    });
    const reason = slotAfter(8, saved).querySelector('.eval__eval-reason');
    assert.match(reason.querySelector('.eval__limit-hit').textContent, /eval_run\.page\.limitHit\.source\.global/);
    assert.match(reason.textContent, /행 수가 다릅니다/);
    assert.match(reason.textContent, /Expected Call 누락: ExecuteSql/);
    assert.doesNotMatch(reason.textContent, /total_tool_calls=/, '읽힌 상한 조각은 날 문자열로 되풀이하지 않는다');
});

test('저장값을 모르는 자리는 정한 곳을 적지 않는다 — Tool 별 한도만 늘 Eval Case 다', () => {
    const holder = doc.createElement('div');
    holder.innerHTML = '<div id="eval-eval-slot-99"></div><div id="eval-answer-slot-99"></div>';
    doc.body.appendChild(holder);
    const live = {
        isPass: false, overallPassed: false, trajectoryPassed: false, timePassed: false,
        timeFailReason: 'nl2sql_time=48210ms > max 30000ms',
        trajectoryFailReason: 'ExecuteSql=6 > max 3',
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1, reason: null },
    };
    const [time, tool] = slotAfter(99, live).querySelectorAll('.eval__limit-hit');
    assert.match(time.textContent, /eval_run\.page\.limitHit\.nl2sql\s+48\.2s/);
    assert.doesNotMatch(time.textContent, /limitHit\.source/);
    assert.match(tool.textContent, /eval_run\.page\.limitHit\.tool ExecuteSql.*limitHit\.source\.case/);
    holder.remove();
});

test('멀티턴은 턴마다 그 턴의 상한 사유를 보인다', async () => {
    await openCase(7);
    const multi = {
        overallPassed: false,
        turnResults: [
            { turnIndex: 0, predSql: 'SELECT 1', goldSql: 'SELECT 1', overallPassed: false, trajectoryPassed: false,
              trajectoryFailReason: 'total_tool_calls=3 > max 1', goldRowCount: 1, predRowCount: 1 },
        ],
    };
    const hit = slotAfter(7, multi).querySelector('.eval__limit-hit');
    assert.ok(hit, 'turn-0 의 이유 칸에 상한 줄이 선다');
    assert.match(hit.textContent, /eval_run\.page\.toolCalls 3/);
});
