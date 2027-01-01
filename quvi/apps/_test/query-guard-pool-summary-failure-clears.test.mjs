// Purpose: incident — 2026-10-29 (#2551) Pool 탭의 건수·게이트 경고 조회가 실패하면 catch 가 그냥 돌아가, 지난 성공의
// 건수와 경고(재동기 실패·실측 멈춤 포함)·실측 담당자가 지금 값처럼 화면에 남았고 실패는 브라우저 콘솔에만 찍혔다.
// 실패하면 옛 값을 비우고 조회 실패를 경고 자리에 띄워야 하며, 조회가 돌아오면 다시 그려야 한다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view poolSummary)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, refuse, atAddress, domUtils } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<span id="count-safe"></span><span id="count-candidate"></span><span id="count-blocked"></span>'
    + '<div id="query-guard-gate-warnings" hidden><div id="query-guard-gate-warnings-text"></div></div>'
    + '<span id="query-guard-measurement-operator" hidden></span>';
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('?tab=pool');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
globalThis.InfoTip = { html: text => '<i-tip>' + text + '</i-tip>' };
globalThis.SemanticUtils = { showAlert() {} };
globalThis.ConfirmDialog = { show: async () => true };

let summaryUp = true;
const summaryData = {
    safeCount: 12, candidateCount: 3, blockedPendingCount: 1,
    poolResyncFailed: false, measurementHaltReason: null, safeStaleCount: 2, safetyTtlDays: 30,
    pendingStale1hCount: 0, measurementOperatorUserId: 'user1',
};
// web_quvi 의 502(본문 없음)는 도구의 거절이고 그 말이 그대로 사유다.
await queryGuardTools({ views: {
    poolSummary: () => { if (!summaryUp) throw refuse('HTTP 502'); return summaryData; }
} });

const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');
setSelectedDbConnection(7);
const { loadPoolSummary } = await import('../admin/query-guard/pool/summary.js');

const text = id => doc.getElementById(id).textContent;
const hidden = id => doc.getElementById(id).hidden;

test('조회가 실패하면 지난 건수·경고·담당자를 비우고 조회 실패를 경고 자리에 띄운다 — 돌아오면 다시 그린다', async () => {
    await loadPoolSummary();
    assert.equal(text('count-safe'), (12).toLocaleString());
    assert.ok(text('query-guard-gate-warnings-text').includes('query_guard.pool.warn.stale'));
    // 시효 초과 경고는 한 줄 요약만 눈에 두고, 야간 사이클 설명은 i 안에 있다.
    assert.ok(doc.getElementById('query-guard-gate-warnings-text').innerHTML.includes('<i-tip>query_guard.pool.warn.staleTip</i-tip>'));
    assert.equal(hidden('query-guard-measurement-operator'), false);

    const origWarn = console.warn;
    console.warn = () => {};
    try {
        summaryUp = false;
        await loadPoolSummary();
    } finally {
        console.warn = origWarn;
    }
    // 비우지 않고 기다림(–)으로 둔다 — 0 이 아니고, 칩 폭도 그대로라 뒤의 칩이 옮겨 가지 않는다.
    assert.deepEqual(['count-safe', 'count-candidate', 'count-blocked'].map(text), ['–', '–', '–']);
    assert.equal(hidden('query-guard-gate-warnings'), false);
    const warnings = text('query-guard-gate-warnings-text');
    assert.ok(warnings.includes('query_guard.pool.warn.summaryFailed'), warnings);
    assert.ok(warnings.includes('HTTP 502'), warnings);
    assert.ok(!warnings.includes('query_guard.pool.warn.stale'), warnings);
    assert.equal(hidden('query-guard-measurement-operator'), true);
    assert.equal(text('query-guard-measurement-operator'), '');

    summaryUp = true;
    await loadPoolSummary();
    assert.equal(text('count-safe'), (12).toLocaleString());
    const recovered = text('query-guard-gate-warnings-text');
    assert.ok(!recovered.includes('query_guard.pool.warn.summaryFailed'), recovered);
    assert.ok(recovered.includes('query_guard.pool.warn.stale'), recovered);
});
