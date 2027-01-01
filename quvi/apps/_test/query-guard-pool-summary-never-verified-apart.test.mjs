// Purpose: incident — 2026-12-22 (#11697) 방금 등록해 아직 야간 검증 전인 Safe SQL 까지 "검증 유효기간 30일을 넘겼습니다" 건수에
// 들어, 같은 SQL 의 행은 "검증 없음"인데 경고는 기간이 지났다고 했다. 경고는 한 번도 검증되지 않은 것과 유효기간이 지난 것을
// 따로 세어 말하고, 0건인 쪽은 띄우지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<div id="query-guard-gate-warnings" hidden><div id="query-guard-gate-warnings-text"></div></div>';
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('?tab=pool');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
globalThis.InfoTip = { html: text => '<i-tip>' + text + '</i-tip>' };
globalThis.SemanticUtils = { showAlert() {} };
globalThis.ConfirmDialog = { show: async () => true };

let counts = {};
await queryGuardTools({ views: { poolSummary: () => ({
    safeCount: 12, candidateCount: 0, blockedPendingCount: 0, poolResyncFailed: false, measurementHaltReason: null,
    safetyTtlDays: 30, pendingStale1hCount: 0, mature: true, ...counts,
}) } });

const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');
setSelectedDbConnection(7);
const { loadPoolSummary } = await import('../admin/query-guard/pool/summary.js');

const warningsOf = async (never, expired) => {
    counts = { safeStaleCount: never + expired, safeNeverVerifiedCount: never, safeExpiredCount: expired };
    await loadPoolSummary();
    return doc.querySelectorAll('#query-guard-gate-warnings-text p').map(p => p.textContent);
};

test('검증된 적 없는 것과 유효기간이 지난 것을 제 건수로 따로 말한다', async () => {
    const lines = await warningsOf(2, 1);
    assert.equal(lines.length, 2, lines.join('\n'));
    assert.ok(lines[0].startsWith('query_guard.pool.warn.neverVerified|2'), lines[0]);
    assert.ok(lines[1].startsWith('query_guard.pool.warn.stale|1|30'), lines[1]);
});

test('방금 등록한 것뿐이면 유효기간을 넘겼다고 하지 않는다', async () => {
    const lines = await warningsOf(3, 0);
    assert.equal(lines.length, 1, lines.join('\n'));
    assert.ok(!lines[0].includes('query_guard.pool.warn.stale'), lines[0]);
});

test('유효기간이 지난 것뿐이면 그 문장만 선다', async () => {
    const lines = await warningsOf(0, 4);
    assert.equal(lines.length, 1, lines.join('\n'));
    assert.ok(lines[0].startsWith('query_guard.pool.warn.stale|4|30'), lines[0]);
});
