// Purpose: incident — web_quvi eval-case-pred-error-once 이식. 2026-12-03 (#8895 UX-1203-25) Gold SQL 이 못 돈 Eval Case 를 Eval Case
// 페이지에서 돌리면 그 사유가 예측 SQL 칸 아래와 결과 칸 '이유' 에 같은 빨간 상자로 두 번 섰고, 예측 SQL 칸은 줄번호 1 만 있는 빈 편집기였다.
// 결과 칸이 싣는 사유는 예측 SQL 칸에 되풀이하지 않고(다른 글이면 그대로 둔다), 예측 SQL 이 없으면 칸 대신 없다고 한 줄로 말한다.
// 앱에서는 Monaco 대신 읽기 전용 SQL 칸(sql-view.js)이고, 그 칸들을 화면 모듈이 그린 Eval Case 페이지 위에서 본다. 실행 직후 결과(실행
// driver 가 넘기던 모양)도 web_quvi 처럼 그려 본다 — 그 실행은 아직 잇지 않았지만 그리기는 같은 길이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, evalCase } from './eval-cases-page.mjs';

const ID = 7;
const GOLD_ERROR = 'Gold SQL 실행 실패: table not found';

const { doc } = await casesPage({ address: '/admin/eval/cases/' + ID, tests: [evalCase(ID, ID)], history: [] });
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');
const { mapLatestDto } = await import('../admin/eval/eval-result-map.js');

function render(result) {
    Renderer.renderRow(ID, result);
    return {
        pred: doc.getElementById(`eval-pred-slot-${ID}`),
        predError: doc.getElementById(`eval-pred-error-${ID}`),
        evalSlot: doc.getElementById(`eval-eval-slot-${ID}`),
    };
}

const preview = { totalRows: 1, columns: ['n'], head: [[1]], tail: [] };

test('실행 직후 Gold 가 못 돈 사유는 결과 칸에만 서고, 예측 SQL 칸은 빈 칸 대신 없다고 한 줄로 말한다', () => {
    const { pred, predError, evalSlot } = render({ isPass: false, bucket: 'FAIL', predSql: null, evalResult: null,
        error: GOLD_ERROR, resultFailReason: GOLD_ERROR });
    assert.match(evalSlot.textContent, /table not found/);
    assert.equal(predError.textContent, '');
    assert.equal(pred.querySelector('textarea'), null, 'SQL 칸을 세우지 않는다');
    assert.equal(pred.querySelector('.eval__sql-box'), null);
    assert.match(pred.textContent, /eval_result\.pred\.none/);
});

test('저장된 결과로 다시 열어도 같은 사유를 두 번 세우지 않는다', () => {
    const saved = mapLatestDto({ id: 11, runId: 3, overallPassed: false, resultPassed: false, bucket: 'FAIL',
        errorMessage: GOLD_ERROR, resultFailReasonText: GOLD_ERROR, goldResultPreview: preview });
    saved._detailLoaded = true;
    const { predError, evalSlot } = render(saved);
    assert.match(evalSlot.textContent, /table not found/);
    assert.equal(predError.textContent, '');
});

test('멀티턴의 첫 턴도 같다 — 결과 칸이 싣는 첫 턴의 사유를 예측 SQL 칸에 되풀이하지 않는다', () => {
    const { predError, evalSlot } = render({ isPass: false, bucket: 'FAIL', turnResults: [
        { turnIndex: 0, predSql: null, error: GOLD_ERROR, resultFailReason: GOLD_ERROR, overallPassed: false },
    ] });
    assert.match(evalSlot.textContent, /table not found/);
    assert.equal(predError.textContent, '');
});

test('결과 칸 사유와 다른 에러는 예측 SQL 칸 아래에 남고, 예측 SQL 이 있으면 SQL 칸이 선다', () => {
    const { pred, predError, evalSlot } = render({ isPass: false, bucket: 'FAIL', predSql: 'SELECT 1',
        error: 'NL2SQL failed: 표를 찾지 못했습니다', goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1, reason: 'NL2SQL failed' } });
    assert.match(predError.textContent, /표를 찾지 못했습니다/);
    assert.match(evalSlot.textContent, /NL2SQL failed/);
    assert.ok(pred.querySelector(`#eval-pred-sql-data-${ID}`), 'SQL 칸 자리가 선다');
    assert.doesNotMatch(pred.textContent, /eval_result\.pred\.none/);
});
