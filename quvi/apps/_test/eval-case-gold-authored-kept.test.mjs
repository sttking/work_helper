// Purpose: incident — web_quvi eval-case-gold-authored-kept 이식. 2026-12-13 (#10206 UX-1213-31) Eval Case 페이지에서 날짜 토큰이
// 든 Gold SQL 을 돌리면 'SQL 보기' 의 '작성 원문' 편집기가 그날 날짜로 풀리고 '-- 실행 직전 변형' 주석이 붙은 SQL 로 덮여, 저장 때 토큰이
// 굳은 것으로 읽혔다. 결과가 와도 turn-0 Gold SQL 칸은 케이스 정의 그대로다 — 실행된 문장은 실행문 층이 싣는다.
// 앱에서는 Monaco 대신 읽기 전용 SQL 칸(sql-view.js)이고, web_quvi 가 서버에서 그리던 몸통을 화면 모듈이 그린다 — 그 칸을 연 Eval Case
// 페이지 위에서 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, evalCase } from './eval-cases-page.mjs';

const ID = 7;
const AUTHORED = "SELECT * FROM sales WHERE sale_date = '{{today}}'";
const EXECUTED_ANNOTATED = "SELECT * FROM sales WHERE sale_date = '2026-12-13'\n-- 실행 직전 변형:\n--   date '{{today}}' → '2026-12-13'";

const { doc } = await casesPage({
    address: '/admin/eval/cases/' + ID,
    tests: [evalCase(ID, ID, { goldSql: AUTHORED })],
    history: [],
});
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');
const { viewOf } = await import('../admin/eval/sql-view.js');

function render(result) {
    Renderer.renderRow(ID, result);
    return {
        data: doc.getElementById(`eval-gold-sql-data-${ID}`).value,
        shown: viewOf(`eval-gold-sql-${ID}`).getValue(),
        painted: doc.getElementById(`eval-gold-sql-${ID}`).textContent,
    };
}

const preview = { totalRows: 1, columns: ['n'], head: [[1]], tail: [] };

test('단일 턴 결과가 와도 Gold SQL 작성 원문은 저장된 정의 그대로다', () => {
    const { data, shown, painted } = render({ isPass: true, bucket: 'PASS', goldSql: EXECUTED_ANNOTATED, predSql: 'SELECT 1',
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1 } });
    assert.equal(shown, AUTHORED);
    assert.equal(data, AUTHORED);
    assert.equal(painted, AUTHORED);
});

test('멀티턴의 첫 턴 결과가 와도 같다', () => {
    const { data, shown, painted } = render({ isPass: true, bucket: 'PASS', turnResults: [
        { turnIndex: 0, goldSql: EXECUTED_ANNOTATED, predSql: 'SELECT 1', overallPassed: true },
    ] });
    assert.equal(shown, AUTHORED);
    assert.equal(data, AUTHORED);
    assert.equal(painted, AUTHORED);
});
