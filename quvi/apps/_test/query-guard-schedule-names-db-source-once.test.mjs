// Purpose: invariant — Schedule 탭은 DB Source 를 사람이 아는 이름으로 한 번만 부른다. 이 사람이 읽을 수 없는 DB Source 는
// 내부 번호(db=N)가 아니라 「읽을 수 없는 DB Source」이고, 번호는 title 에만 있다. 아래 실행 이력은 카드 머리와 같은 말을
// 한다 — 단계가 다 SUCCESS 여도 DB Source 를 재지 못한 밤은 초록 SUCCESS·초록 「5 / 5 단계」가 아니라 「일부만 실측」이다.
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
            ]),
            step('promote_candidate', [
                { dbConnectionId: 1, promoted: 1, measured: 2, skipped: 0 },
                { dbConnectionId: 9, promoted: 0, measured: 0, skipped: 0, haltReason: HALT },
            ]),
            step('tune_blocked', [{ dbConnectionId: 1, tuningAttempts: 0 }, { dbConnectionId: 9, tuningAttempts: 0 }]),
            step('resync_pool', [{ dbConnectionId: 1, poolResynced: true }, { dbConnectionId: 9, poolResynced: true }]),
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
    // 이 사람의 카탈로그에는 1번만 있다 — 9번은 다른 Universe 가 묶은 DB Source 다.
    catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }],
    views: { schedule: () => schedule, cycles: () => cycles },
});

const { loadSchedule, loadCycleHistory } = await import('../admin/query-guard/tabs/tab-schedule.js');
await loadSchedule();
await loadCycleHistory();

const nightRows = () => doc.getElementById('sch-night-tbody').innerHTML.split('</tr>').filter(r => r.includes('<tr'));
// 화면에 보이는 글만 — 속성(title·href)은 뺀다.
const visibleText = html => html.replace(/<[^>]*>/g, ' ');
const runRows = () => doc.getElementById('query-guard-runs-tbody').innerHTML.split('</tr>').filter(r => r.includes('<tr'));

test('읽을 수 없는 DB Source 는 번호가 아니라 「읽을 수 없는 DB Source」로 한 번 불리고, 번호는 title 에만 있다', () => {
    const halted = nightRows()[0];
    assert.ok(halted.includes(HALT), '멈춘 DB Source 가 맨 앞 줄이다');
    assert.equal((halted.match(/query_guard\.common\.dbSourceOutOfView</g) || []).length, 1, '이름은 한 번');
    assert.doesNotMatch(visibleText(halted), /db=9|dbConnectionId/, '보이는 글에 내부 번호가 없다');
    assert.match(halted, /title="query_guard\.common\.dbSourceOutOfViewTitle\|9"/);
});

test('읽을 수 있는 DB Source 는 이름 한 번과 DB 종류이고, 번호는 title 에만 있다', () => {
    const fine = nightRows()[1];
    assert.equal((fine.match(/pg:\/\/a\/sales</g) || []).length, 1);
    assert.ok(fine.includes('POSTGRESQL'));
    assert.doesNotMatch(visibleText(fine), /db=1|dbConnectionId/);
});

test('실행 이력은 DB Source 를 재지 못한 밤을 카드 머리와 같은 「일부만 실측」으로 부르고 초록으로 칠하지 않는다', () => {
    assert.equal(doc.getElementById('sch-cycle-status').textContent, 'query_guard.schedule.partlyMeasured');
    const partly = runRows()[0];
    assert.match(partly, /pill--amber[^>]*>query_guard\.schedule\.partlyMeasured</);
    assert.doesNotMatch(partly, /pill--green/, '상태도 단계 수도 초록이 아니다');
    assert.ok(partly.includes('query_guard.schedule.stepPartlyMeasured|query_guard.schedule.stepShort.revalidate'));
    assert.ok(partly.includes('query_guard.schedule.stepPartlyMeasured|query_guard.schedule.stepShort.promoteCandidate'));
});

test('모든 DB Source 를 잰 밤은 그대로 초록 SUCCESS 다', () => {
    const clean = runRows()[1];
    assert.match(clean, /pill--green[^>]*>SUCCESS</);
    assert.doesNotMatch(clean, /partlyMeasured/i);
});
