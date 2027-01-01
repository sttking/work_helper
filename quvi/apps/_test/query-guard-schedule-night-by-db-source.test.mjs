// Purpose: invariant — 야간 사이클의 단계가 다 SUCCESS 로 끝나도 멈췄거나 실측하지 못한 DB Source 가 있으면, 카드는 초록 SUCCESS 로
// 읽히지 않고 그 DB Source 를 맨 앞 한 줄에 상태·사유와 함께 보인다. 단계마다 되풀이되던 DB Source 를 한 줄로 접은 뒤에도
// 멈춘 밤이 정상으로 보이면 안 된다. 단계 기록도 같다 — 그 DB Source 를 재지 못한 단계는 초록 ✓ 가 아니라 「일부만 실측」이다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule, DB Source 이름은
// ReadUniverses view dbSources)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<div id="sch-cycle-card"><span id="sch-cycle-status"></span><span id="sch-cycle-summary"></span>'
    + '<span id="sch-cycle-runid"></span><span id="sch-cycle-scope"></span>'
    + '<div id="sch-night" hidden><table><tbody id="sch-night-tbody"></tbody></table></div><div id="sch-night-empty" hidden></div>'
    + '<details id="sch-step-fold"><summary id="sch-step-fold-summary"></summary><ol id="sch-step-timeline"></ol></details></div>'
    + '<div class="admin-table-wrapper"><table><tbody id="query-guard-runs-tbody"></tbody></table></div>'
    + '<div id="query-guard-runs-empty"><span id="query-guard-runs-empty-text"></span></div>';
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('?tab=schedule');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
globalThis.SemanticUtils = { showAlert() {} };
globalThis.ConfirmDialog = { show: async () => true };
await timeText();

const HALT = '담당자가 지정되지 않았다';
const at = '2026-03-04T02:00:31';
const step = (name, rows) => ({ name, status: 'SUCCESS', startedAt: at, endedAt: at, metricsJson: JSON.stringify(rows) });
const schedule = {
    enabled: true, isRunning: false, isPaused: false, startTime: '02:00', endTime: '06:00',
    currentCycle: {
        cycleStatus: 'SUCCESS', runId: 'r1', startedAt: at, endedAt: at,
        steps: [
            step('revalidate', [
                { dbConnectionId: 1, demoted: 0, measured: 3, skipped: 0 },
                { dbConnectionId: 2, demoted: 0, measured: 0, skipped: 0, stopped: false, haltReason: HALT },
            ]),
            step('promote_candidate', [
                { dbConnectionId: 1, promoted: 1, measured: 2, skipped: 0 },
                { dbConnectionId: 2, promoted: 0, measured: 0, skipped: 0, haltReason: HALT },
            ]),
            step('tune_blocked', [{ dbConnectionId: 1, tuningAttempts: 0 }, { dbConnectionId: 2, tuningAttempts: 0 }]),
            step('resync_pool', [{ dbConnectionId: 1, poolResynced: true }, { dbConnectionId: 2, poolResynced: true }]),
            step('purge', [{ verdictsDeleted: 0, verdictRetentionDays: 30 }]),
        ],
    },
};
await queryGuardTools({
    catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }, { dbSourceId: 2, label: 'my://b/acct', dbType: 'MYSQL' }],
    views: { schedule: () => schedule, cycles: () => ({ content: [] }) },
});

const { loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');
await loadSchedule();

test('멈춘 DB Source 가 있으면 단계가 다 SUCCESS 여도 머리는 SUCCESS 가 아니고 몇 개가 실측되지 않았는지 말한다', () => {
    const status = doc.getElementById('sch-cycle-status');
    assert.equal(status.textContent, 'query_guard.schedule.partlyMeasured');
    assert.doesNotMatch(status.className, /pill--green/);
    assert.match(doc.getElementById('sch-cycle-summary').textContent, /^query_guard\.schedule\.summary\.unmeasured\|2\|1 · /);
});

test('DB Source 하나가 한 줄이고, 멈춘 DB Source 가 맨 앞에서 상태·사유·담당자 안내를 단다', () => {
    assert.equal(doc.getElementById('sch-night').hidden, false);
    const html = doc.getElementById('sch-night-tbody').innerHTML;
    assert.equal((html.match(/<tr/g) || []).length, 2, '전역 purge 행은 DB Source 줄이 아니다');
    const halted = html.indexOf('my://b/acct');
    const fine = html.indexOf('pg://a/sales');
    assert.ok(halted >= 0 && fine > halted, '멈춘 DB Source 가 앞에 선다');
    assert.match(html, /status-badge--warning">query_guard\.schedule\.night\.state\.halted</);
    assert.ok(html.includes(HALT), '멈춘 사유가 보인다');
    assert.match(html, /query_guard\.schedule\.night\.next\.operator/);
    assert.match(html, /status-badge--success">query_guard\.schedule\.night\.state\.measured</);
});

test('단계 기록은 다 끝난 밤에 접혀 있다', () => {
    assert.equal(doc.getElementById('sch-step-fold').open, false);
    assert.match(doc.getElementById('sch-step-fold-summary').textContent, /query_guard\.schedule\.stepFold\.allDone\|5/);
});

test('DB Source 하나를 재지 못한 단계는 SUCCESS 여도 초록 ✓ 가 아니고, 접힌 줄이 그 단계를 이름으로 말한다', () => {
    const items = doc.getElementById('sch-step-timeline').innerHTML.split('</li>');
    const icon = name => {
        const li = items.find(x => x.includes('query_guard.schedule.stepShort.' + name));
        return (li.match(/query-guard__step-icon--(\w+)/) || [])[1];
    };
    assert.equal(icon('revalidate'), 'partial');
    assert.equal(icon('promoteCandidate'), 'partial');
    assert.equal(icon('tuneBlocked'), 'success', '그 DB Source 가 멈추지 않은 단계는 그대로 SUCCESS');
    assert.equal(icon('resyncPool'), 'success');
    const summary = doc.getElementById('sch-step-fold-summary').textContent;
    assert.match(summary, /query_guard\.schedule\.stepPartlyMeasured\|query_guard\.schedule\.stepShort\.revalidate/);
    assert.match(summary, /query_guard\.schedule\.stepPartlyMeasured\|query_guard\.schedule\.stepShort\.promoteCandidate/);
    assert.doesNotMatch(summary, /stepPartlyMeasured\|query_guard\.schedule\.stepShort\.tuneBlocked/);
});
