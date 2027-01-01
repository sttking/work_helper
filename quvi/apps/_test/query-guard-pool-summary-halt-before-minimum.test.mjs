// Purpose: incident — 2026-12-03 (#8895) Safe SQL 이 하나도 없는 빈 Pool 에서도 '야간 실측이 멈췄습니다' 노란 띠가
// 세 문장으로 서서 목록을 밀었다 — 최소 건수 아래에서는 담당자가 없는 것이 처음부터의 모양이다.
// 최소 건수 아래면 경고 띠 대신 담당자 자리에 회색 한 줄, 위에서 멈췄으면 한 줄 경고와 담당자 규칙은 i 로 접는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view poolSummary)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils } from './query-guard-tools.mjs';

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

let summaryData;
await queryGuardTools({ views: { poolSummary: () => summaryData } });

const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');
setSelectedDbConnection(7);
const { loadPoolSummary } = await import('../admin/query-guard/pool/summary.js');

const text = id => doc.getElementById(id).textContent;
const hidden = id => doc.getElementById(id).hidden;
const summary = over => ({
    safeCount: 0, candidateCount: 0, blockedPendingCount: 0, poolResyncFailed: false, safeStaleCount: 0,
    safetyTtlDays: 30, pendingStale1hCount: 0, minSafePoolSize: 10, mature: false,
    measurementOperatorUserId: null, measurementHaltReason: 'no operator', ...over,
});

test('최소 건수 아래의 빈 Pool 은 경고 띠를 세우지 않고 담당자 자리에 회색 한 줄로 말한다', async () => {
    summaryData = summary({});
    await loadPoolSummary();
    assert.equal(hidden('query-guard-gate-warnings'), true);
    assert.equal(text('query-guard-gate-warnings-text'), '');
    assert.equal(hidden('query-guard-measurement-operator'), false);
    assert.equal(text('query-guard-measurement-operator'), 'query_guard.pool.warn.operatorPending');
});

test('최소 건수 위에서 멈추면 한 줄 경고에 담당자 규칙을 i 로 접고, 옛 담당자 이름은 세우지 않는다', async () => {
    summaryData = summary({ safeCount: 12, mature: true, measurementOperatorUserId: 'user1',
                            measurementHaltReason: 'user1 expired' });
    await loadPoolSummary();
    assert.equal(hidden('query-guard-gate-warnings'), false);
    const html = doc.getElementById('query-guard-gate-warnings-text').innerHTML;
    assert.ok(html.includes('query_guard.pool.warn.halted|user1 expired'), html);
    assert.ok(html.includes('<i-tip>query_guard.pool.warn.haltedTip</i-tip>'), html);
    assert.equal(hidden('query-guard-measurement-operator'), true);
    assert.equal(text('query-guard-measurement-operator'), '');
});

test('담당자가 유효하면 경고 없이 담당자 이름을 보인다', async () => {
    summaryData = summary({ safeCount: 12, mature: true, measurementOperatorUserId: 'user1',
                            measurementHaltReason: null });
    await loadPoolSummary();
    assert.equal(hidden('query-guard-gate-warnings'), true);
    assert.equal(text('query-guard-measurement-operator'), 'query_guard.pool.warn.operator|user1');
});
