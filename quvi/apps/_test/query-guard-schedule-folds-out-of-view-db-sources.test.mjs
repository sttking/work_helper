// Purpose: invariant — 이 사람이 읽을 수 없는 DB Source 가 여럿이면 Schedule 탭은 같은 이름의 줄을 여럿 세우지 않고 한 줄로 묶어
// 건수로 말한다(번호는 그 줄 이름의 title 에만). 읽을 수 있는 DB Source 는 그대로 한 줄씩이다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule·cycles, DB Source
// 이름은 ReadUniverses view dbSources)가 답한다.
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
                { dbConnectionId: 9, demoted: 0, measured: 0, skipped: 0, haltReason: HALT },
                { dbConnectionId: 10, demoted: 0, measured: 0, skipped: 0, haltReason: HALT },
                { dbConnectionId: 11, demoted: 2, measured: 2, skipped: 0 },
            ]),
            step('promote_candidate', [
                { dbConnectionId: 1, promoted: 1, measured: 2, skipped: 0 },
                { dbConnectionId: 9, promoted: 0, measured: 0, skipped: 0, haltReason: HALT },
                { dbConnectionId: 10, promoted: 0, measured: 0, skipped: 0, haltReason: HALT },
                { dbConnectionId: 11, promoted: 1, measured: 1, skipped: 0 },
            ]),
            step('tune_blocked', [1, 9, 10, 11].map(id => ({ dbConnectionId: id, tuningAttempts: 0 }))),
            step('resync_pool', [1, 9, 10, 11].map(id => ({ dbConnectionId: id, poolResynced: true }))),
            step('purge', [{ verdictsDeleted: 0, verdictRetentionDays: 30 }]),
        ],
    },
};
const cycles = {
    content: [
        { runId: 'r1', status: 'SUCCESS', statusDerived: false, startedAt: at, endedAt: at, stepsCompleted: 5, stepsTotal: 5,
          failedSteps: [], partlyMeasuredSteps: ['revalidate', 'promote_candidate'] },
        { runId: 'r0', status: 'SUCCESS', statusDerived: false, startedAt: at, endedAt: at, stepsCompleted: 5, stepsTotal: 5,
          failedSteps: [], partlyMeasuredSteps: [] },
    ],
};
await queryGuardTools({
    // 이 사람의 카탈로그에는 1번만 있다 — 9·10·11번은 다른 Universe 가 묶은 DB Source 다.
    catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }],
    views: { schedule: () => schedule, cycles: () => cycles },
});

const { loadSchedule, loadCycleHistory } = await import('../admin/query-guard/tabs/tab-schedule.js');
await loadSchedule();
await loadCycleHistory();

const nightRows = () => doc.getElementById('sch-night-tbody').innerHTML.split('</tr>').filter(r => r.includes('<tr'));
const visibleText = html => html.replace(/<[^>]*>/g, ' ');

test('읽을 수 없는 DB Source 셋은 같은 이름의 줄 셋이 아니라 건수를 단 한 줄이다', () => {
    const rows = nightRows();
    assert.equal(rows.length, 2, '읽을 수 있는 1번 한 줄과 묶음 한 줄');
    const group = rows.find(r => r.includes('outOfViewGroup'));
    assert.ok(group.includes('query_guard.schedule.night.outOfViewGroup|3'));
    assert.doesNotMatch(group, /query_guard\.common\.dbSourceOutOfView</, '같은 이름이 줄마다 되풀이되지 않는다');
    assert.doesNotMatch(visibleText(group), /db=|dbConnectionId|\b(9|10|11)\b/, '보이는 글에 내부 번호가 없다');
    assert.match(group, /title="[^"]*query_guard\.common\.dbSourceOutOfViewTitle\|9, 10, 11"/);
});

test('묶음 줄 title 은 실측 못 한 번호를 맨 앞에 따로 적고 나머지는 전체 번호로 둔다', () => {
    const group = nightRows().find(r => r.includes('outOfViewGroup'));
    assert.match(group, /title="query_guard\.schedule\.night\.groupUnmeasuredIds\|9, 10\nquery_guard\.common\.dbSourceOutOfViewTitle\|9, 10, 11"/);
});

test('묶음 줄은 상태별 건수를 말하고 읽을 수 없는 DB Source 의 Pool 탭 링크는 달지 않는다', () => {
    const group = nightRows().find(r => r.includes('outOfViewGroup'));
    assert.ok(group.includes('query_guard.schedule.night.state.halted'));
    assert.ok(group.includes('query_guard.schedule.night.groupCount|2'), '멈춤 둘');
    assert.ok(group.includes('query_guard.schedule.night.groupCount|1'), '1개인 칩도 수를 적는다');
    assert.ok(group.includes('query_guard.schedule.night.state.measured'));
    assert.doesNotMatch(group, /href=/);
});

test('읽을 수 있는 DB Source 는 묶이지 않고 그대로 한 줄이다', () => {
    const fine = nightRows().find(r => r.includes('pg://a/sales'));
    assert.ok(fine && !fine.includes('outOfViewGroup'));
});
