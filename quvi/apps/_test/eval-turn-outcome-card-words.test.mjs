// Purpose: refactor-safety — web_quvi eval-turn-outcome-card-words 이식. 결과 칸의 후속 턴 카드는 기대·실제 종류를 편집 화면 카드와
// 같은 문구(「SQL 로 답한다」·「되물어 본다」, 실제 전용 ERROR 는 「실패」)로 적는다(input → output). enum 이름(PRODUCES_SQL·
// ASKS_CLARIFICATION)을 적으면 작성자가 고른 카드와 한 번 더 옮겨 읽어야 맞댈 수 있다. 문장은 앱의 한국어 문장(shared/messages.js)이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES as BUNDLES } from '../admin/shared/messages.js';
import { evalPage } from './eval-page.mjs';

const ID = 7;
const MESSAGES = BUNDLES.ko;
const SQL = MESSAGES['eval_case.edit.kind.sql'];
const ASK = MESSAGES['eval_case.edit.kind.ask'];
const FAILED = MESSAGES['eval_result.outcome.error'];

const { doc } = await evalPage({
    address: '/admin/eval/cases', markup: '<div></div>',
    t: (key, ...args) => (MESSAGES[key] ?? key).replace(/''/g, "'").replace(/\{(\d+)\}/g, (_, n) => String(args[n] ?? '')),
});
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

function render(followUps) {
    doc.body.innerHTML =
        `<div id="eval-detail-${ID}" class="hidden">` +
            `<textarea id="eval-gold-sql-data-${ID}" class="hidden">g</textarea>` +
            `<div id="eval-status-slot-${ID}"></div><div id="eval-time-slot-${ID}"></div>` +
            `<div id="eval-pred-slot-${ID}"></div><div id="eval-pred-error-${ID}"></div>` +
            `<div id="eval-eval-slot-${ID}"></div>` +
        `</div>`;
    Renderer.renderRow(ID, {
        overallPassed: false, predSql: 'select 1',
        turnResults: [{ turnIndex: 0, predSql: 'select 1', goldSql: 'select 1', overallPassed: true }, ...followUps],
    });
    return doc.getElementById(`eval-eval-slot-${ID}`).innerHTML;
}

test('기대·실제 종류는 편집 화면 카드의 문구로 적고 enum 이름을 적지 않는다', () => {
    const html = render([
        { turnIndex: 1, question: 'q1', predSql: null, goldSql: 'select 2', overallPassed: false, error: 'boom',
          outcomeExpected: 'PRODUCES_SQL', outcomeActual: 'ERROR', outcomeTypePassed: false },
        { turnIndex: 2, question: 'q2', overallPassed: true,
          outcomeExpected: 'ASKS_CLARIFICATION', outcomeActual: 'ASKS_CLARIFICATION', outcomeTypePassed: true },
    ]);

    assert.ok(html.includes(MESSAGES['eval_result.outcome.chipMismatch'].replace('{0}', SQL).replace('{1}', FAILED)), html);
    assert.ok(html.includes(MESSAGES['eval_result.outcome.chip'].replace('{0}', ASK)), html);
    assert.ok(html.includes(`'${ASK}'`), '되물은 턴의 판정 문장도 카드 문구로 적는다');
    for (const code of ['PRODUCES_SQL', 'ASKS_CLARIFICATION', '>ERROR', ' ERROR']) {
        assert.ok(!html.includes(code), `${code} 가 화면에 적혔다`);
    }
});

test('되물어야 하는데 SQL 이 나온 턴은 기대값·실제를 카드 문구로 적는다', () => {
    const html = render([
        { turnIndex: 1, question: 'q1', predSql: 'select 3', overallPassed: false,
          outcomeExpected: 'ASKS_CLARIFICATION', outcomeActual: 'PRODUCES_SQL', outcomeTypePassed: false },
    ]);

    assert.ok(html.includes(MESSAGES['eval_result.outcome.mismatch'].replace('{0}', ASK).replace('{1}', SQL)), html);
});
