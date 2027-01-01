// Purpose: incident — web_quvi eval-reason-tone-follows-verdict 이식. 2026-12 (#10206) Eval Case 결과 칸의 판정 줄은 회색
// Undecidable 과 '실패가 아닙니다' 인데 바로 아래 이유 상자는 Fail 과 같은 빨간 상자로 서서, 사람은 고쳐야 할 실패로 읽었다. 이유 상자의
// 색은 판정의 뜻을 따른다 — Fail 빨강, Undecidable·판정 없음 회색, Grain·Range 주황 — 그리고 Time·Trajectory 축이 걸렸으면 판정과
// 무관하게 Fail 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { evalPage } from './eval-page.mjs';

const ID = 7;

const { doc } = await evalPage({ address: '/admin/eval/cases', markup: '<div></div>' });
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

const preview = { totalRows: 1, columns: ['n'], head: [[1]], tail: [] };

// 이유 상자(라벨이 reason.label 인 상자)의 class
function reasonClass(result) {
    doc.body.innerHTML = `<div id="eval-eval-slot-${ID}"></div><div id="eval-answer-slot-${ID}"></div>`;
    Renderer.renderEvalArea(ID, result);
    const boxes = doc.getElementById(`eval-eval-slot-${ID}`).querySelectorAll('.eval__eval-reason');
    const box = Array.from(boxes).find(b => /eval_result\.reason\.label/.test(b.textContent));
    assert.ok(box, '이유 상자가 선다');
    return box.className;
}

function judged(verdict, extra = {}) {
    return {
        isPass: false, overallPassed: false, resultPassed: false,
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1, verdict, verdictDetail: null, reason: '비교 사유' },
        ...extra,
    };
}

test('Undecidable 의 이유 상자는 판정 줄과 같은 회색이다', () => {
    const cls = reasonClass(judged('UNDECIDABLE'));
    assert.match(cls, /eval__eval-reason--undecidable/);
});

test('Grain·Range 의 이유 상자는 주황이다', () => {
    assert.match(reasonClass(judged('GRAIN_MISMATCH')), /eval__eval-reason--grain/);
    assert.match(reasonClass(judged('RANGE_WIDER')), /eval__eval-reason--grain/);
});

test('Fail 의 이유 상자는 빨강(수식 없는 상자)이다', () => {
    assert.doesNotMatch(reasonClass(judged('FAIL')), /--(undecidable|grain|info)/);
});

test('판정이 Undecidable 이어도 Trajectory 축이 걸렸으면 Fail 의 빨강이다', () => {
    const cls = reasonClass(judged('UNDECIDABLE', { trajectoryPassed: false, trajectoryFailReason: 'total_tool_calls=3 > max 1' }));
    assert.doesNotMatch(cls, /--(undecidable|grain|info)/);
});

test('견주지 못하고 끝난 판정 없음은 회색이고, Fail 로 닫힌 것은 빨강이다', () => {
    const notJudged = reasonClass({ overallPassed: null, bucket: 'NOT_JUDGED', error: 'Gold 실행 실패' });
    assert.match(notJudged, /eval__eval-reason--undecidable/);
    const failed = reasonClass({ overallPassed: false, bucket: 'FAIL', error: 'Gold 실행 실패' });
    assert.doesNotMatch(failed, /--(undecidable|grain|info)/);
});

test('멀티턴의 첫 턴은 그 턴의 판정으로 이유 상자 색을 정한다', () => {
    const result = {
        overallPassed: false,
        turnResults: [
            { turnIndex: 0, predSql: 'SELECT 1', goldSql: 'SELECT 1', overallPassed: false, resultVerdict: 'FAIL',
              resultFailReason: '행 수가 다릅니다', goldRowCount: 1, predRowCount: 1 },
        ],
    };
    assert.doesNotMatch(reasonClass(result), /--(undecidable|grain|info)/);
    result.turnResults[0].resultVerdict = 'UNDECIDABLE';
    assert.match(reasonClass(result), /eval__eval-reason--undecidable/);
});
