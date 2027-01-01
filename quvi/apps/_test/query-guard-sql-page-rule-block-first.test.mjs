// Purpose: invariant — Guard Rule 이 막은 SQL 의 page 는 막은 규칙(게이트 Verdict 표의 사유)을 SQL 바로 아래에 세운다.
// 규칙 판정은 이웃과 견주지 않으므로 견준 이웃이 없으면 그 칸은 서지 않는다. 유사도로만 판정된 SQL 은 종전 순서 그대로다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — SQL 상세는 fetch 대신 호스트의 도구(ReadResources view sql)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<a id="sqlPageBack"><span id="sqlPageBackLabel"></span></a><h2 id="sqlPageTitle"></h2>'
    + '<span id="sqlPageState"></span><div id="sqlPageActions"></div><div id="sqlPageBody"></div>';
doc.body.querySelector('#sqlPageTitle').focus = () => {};
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('?tab=log');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
globalThis.SemanticUtils = { showAlert() {} };
globalThis.ConfirmDialog = { show: async () => true };
globalThis.InfoTip = { html: () => '<span class="info-tip"></span>' };
await timeText(); // web_quvi 의 mini-dom 이 두던 TimeText

const RULE = JSON.stringify(['Guard Rule no-full-scan: table ORDERS without WHERE']);
const BLOCK = JSON.stringify(['wlknn BLOCK: nearest slow 0.9123 (sql 45) >= nearest fast 0.8800 (sql 12)']);
const details = {
    7: { id: 7, state: 'REFUSED', sqlText: 'select * from orders', verdicts: [
        { judgedAt: '2026-12-10T09:00:00', verdict: 'RULE_BLOCK', rationaleJson: RULE },
    ] },
    8: { id: 8, state: 'BLOCKED', sqlText: 'select 1', verdicts: [
        { judgedAt: '2026-12-10T09:00:00', verdict: 'BLOCK', rationaleJson: BLOCK },
    ] },
    45: { id: 45, state: 'BLOCKED', sqlText: 'select 2' },
    12: { id: 12, state: 'SAFE', sqlText: 'select 3' },
};
const host = await queryGuardTools({ views: { sql: (filters) => details[filters.sqlId] || {} } });

const { S } = await import('../admin/query-guard/core/query-guard-nav.js');
const { syncSqlPage } = await import('../admin/query-guard/pool/sql-page.js');

const flush = () => host.settle();

async function sectionsOf(id) {
    S.sql = id;
    syncSqlPage();
    await flush();
    return doc.querySelectorAll('#sqlPageBody .query-guard__section-title')
        .map(h => h.textContent.split('|')[0].replace(/^query_guard\.pool\./, ''));
}

test('Guard Rule 이 막은 SQL 은 판정 표가 SQL 바로 아래에 서고, 이웃 없는 견준 이웃 칸은 서지 않는다', async () => {
    const sections = await sectionsOf(7);
    assert.deepEqual(sections, ['SQL', 'detail.gateVerdicts', 'detail.stateChanges', 'detail.executions']);
    assert.match(doc.getElementById('sqlPageBody').innerHTML, /Guard Rule no-full-scan: table ORDERS without WHERE/);
});

test('유사도로 막힌 SQL 은 견준 이웃이 SQL 아래, 판정 표는 맨 끝 그대로다', async () => {
    const sections = await sectionsOf(8);
    assert.deepEqual(sections, ['SQL', 'sqlPage.judgedAgainst', 'detail.stateChanges', 'detail.executions', 'detail.gateVerdicts']);
});
