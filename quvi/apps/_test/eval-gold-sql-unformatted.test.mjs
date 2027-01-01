// Purpose: invariant — web_quvi eval-gold-sql-unformatted 이식. 결과가 와도 turn-0 gold 칸은 케이스에 쓴 그대로 남고(바뀐 것은 칩
// 줄이 말한다), 후속 턴 gold 는 그 실행의 gold 를 포맷하지 않고 보이며, pred 는 포맷해 보인다 — 재포맷은 운영자가 잡은 줄바꿈을 뭉개고,
// 한 케이스가 턴마다 다른 모양으로 읽힌다. 앱의 칸은 Monaco 대신 읽기 전용 SQL 칸(sql-view.js)이지만 글은 같은 `…-data` textarea 에 둔다.
// Rule: TI-I33
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { evalPage } from './eval-page.mjs';

const ID = 7;

const { doc } = await evalPage({ address: '/admin/eval/cases', markup: '<div></div>' });
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');
// 포맷을 거쳤는지 눈에 띄게 — 줄바꿈을 한 줄로 뭉갠다.
window.SqlFormat = { format: sql => 'FORMATTED ' + String(sql).replace(/\s+/g, ' ') };

const GOLD0 = 'SELECT a\n  FROM t0\n WHERE a > 0';
const GOLD0_RAN = GOLD0 + '\n-- 실행 직전 변형:\n--   sl t0 → t0_physical';
const GOLD1 = 'SELECT b\n  FROM t1\n WHERE b > 0';
const PRED1 = 'select b from t1 where b > 0';

test('turn-0 gold 칸은 쓴 그대로 두고, 후속 턴 gold 칸은 포맷하지 않고, pred 칸은 포맷한다', () => {
    doc.body.innerHTML =
        `<div id="eval-detail-${ID}" class="hidden">` +
            `<textarea id="eval-gold-sql-data-${ID}" class="hidden">${GOLD0}</textarea>` +
            `<div id="eval-status-slot-${ID}"></div><div id="eval-time-slot-${ID}"></div>` +
            `<div id="eval-pred-slot-${ID}"></div><div id="eval-pred-error-${ID}"></div>` +
            `<div id="eval-eval-slot-${ID}"></div>` +
        `</div>`;
    Renderer.renderRow(ID, {
        overallPassed: true, predSql: PRED1,
        turnResults: [
            { turnIndex: 0, predSql: 'select a from t0', goldSql: GOLD0_RAN, overallPassed: true },
            { turnIndex: 1, predSql: PRED1, goldSql: GOLD1, overallPassed: true },
        ],
    });

    assert.equal(doc.getElementById(`eval-gold-sql-data-${ID}`).value, GOLD0);
    assert.equal(doc.getElementById(`eval-turn1-gold-sql-${ID}-data`).value, GOLD1);
    assert.equal(doc.getElementById(`eval-turn1-pred-sql-${ID}-data`).value, window.SqlFormat.format(PRED1));
});
