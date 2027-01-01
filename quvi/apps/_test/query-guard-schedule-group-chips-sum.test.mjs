// Purpose: invariant — Schedule 탭의 읽을 수 없는 DB Source 묶음 줄은 칩마다 DB Source 수를 적고(1개도 적는다) 칩의 수를 더하면
// 묶음 줄의 건수가 된다 — 실측 못 함의 SQL 건수는 칩을 쪼개지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule, DB Source 이름은
// ReadUniverses view dbSources)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';
import '../admin/shared/escape.js';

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
globalThis.Loading = { html: () => '<span class="loading"></span>', failHtml: m => m };
await timeText();
await import('../admin/shared/clip.js');

const at = '2026-03-04T02:00:31';
const step = (name, rows) => ({ name, status: 'SUCCESS', startedAt: at, endedAt: at, metricsJson: JSON.stringify(rows) });
// 읽을 수 없는 DB Source 넷: 멈춤 1 · SQL 건수가 서로 다른 실측 못 함 2 · 할 일 없음 1. 읽을 수 있는 것은 1번뿐이다.
const schedule = {
    enabled: true, isRunning: false, isPaused: false, startTime: '02:00', endTime: '06:00',
    currentCycle: {
        cycleStatus: 'SUCCESS', runId: 'r1', startedAt: at, endedAt: at,
        steps: [
            step('revalidate', [
                { dbConnectionId: 1, demoted: 0, measured: 3, skipped: 0 },
                { dbConnectionId: 9, demoted: 0, measured: 0, skipped: 0, haltReason: 'no operator' },
                { dbConnectionId: 10, demoted: 0, measured: 1, skipped: 30 },
                { dbConnectionId: 11, demoted: 0, measured: 1, skipped: 5 },
                { dbConnectionId: 12, demoted: 0, measured: 0, skipped: 0 },
            ]),
            step('promote_candidate', [1, 9, 10, 11, 12].map(id => ({ dbConnectionId: id, promoted: 0, measured: 0, skipped: 0 }))),
            step('tune_blocked', [1, 9, 10, 11, 12].map(id => ({ dbConnectionId: id, tuningAttempts: 0 }))),
            step('resync_pool', [1, 9, 10, 11, 12].map(id => ({ dbConnectionId: id, poolResynced: true }))),
            step('purge', [{ verdictsDeleted: 0, verdictRetentionDays: 30 }]),
        ],
    },
};
await queryGuardTools({
    catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }],
    views: { schedule: () => schedule, cycles: () => ({ content: [] }) },
});

const { loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');
await loadSchedule();

test('묶음 줄의 칩은 DB Source 수를 나누고 그 합이 머리 문장이 말하는 읽을 수 없는 DB Source 수와 같다', () => {
    const group = doc.getElementById('sch-night-tbody').innerHTML.split('</tr>').find(r => r.includes('outOfViewGroup'));
    assert.ok(group.includes('outOfViewGroup|4'));
    const chips = [...group.matchAll(/<span class="status-badge[^>]*>([^<]*)<\/span>/g)].map(m => m[1].trim());
    assert.deepEqual(chips.sort(), [
        'query_guard.metrics.skipped query_guard.schedule.night.groupCount|2',
        'query_guard.schedule.night.state.halted query_guard.schedule.night.groupCount|1',
        'query_guard.schedule.night.state.nothing query_guard.schedule.night.groupCount|1',
    ].sort(), '실측 못 함은 SQL 건수와 무관하게 한 칩이고 1개인 칩도 수를 적는다');
});
