// Purpose: incident — 2026-12-18 (#11041) Query Guard 를 켠 DB Source 가 없는 사이클의 단계 상세가 성공 아래 `[]` 만 보여 무슨 뜻인지
// 알 수 없었고, 아직 아무것도 하지 않는 tune_blocked 단계가 튜닝을 시도한 것처럼 읽혔다. 처리할 DB Source 가 없어 끝난 단계는 그렇다고
// 말하고, 야간 창이 닫혀 시작도 못 하고 멈춘 단계는 대상이 없었다고 하지 않으며, tune_blocked 의 상세는 하는 일이 없음을 말한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<div id="sch-cycle-card"><span id="sch-cycle-status"></span><span id="sch-cycle-summary"></span>'
    + '<span id="sch-cycle-runid"></span><span id="sch-cycle-scope"></span><details id="sch-step-fold"><summary id="sch-step-fold-summary"></summary>'
    + '<ol id="sch-step-timeline"></ol></details></div>'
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

const at = '2026-03-04T02:00:31';
let run = 0;
let steps = [];
const host = await queryGuardTools({
    catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }],
    views: {
        schedule: () => ({
            enabled: true, isRunning: false, isPaused: false, startTime: '02:00', endTime: '06:00',
            currentCycle: { cycleStatus: 'SUCCESS', runId: 'r' + run, startedAt: at, endedAt: at, steps },
        }),
        cycle: () => ({ summary: null, steps: steps.map((s, i) => ({ id: i + 1, stepName: s.name, ...s })) }),
    },
});
const { loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');

/** 그 단계 하나만 돈 사이클에서 단계 칩을 눌러 연 상세 창. */
async function detailOf(name, metrics, status = 'SUCCESS') {
    run++;
    steps = [{ name, status, startedAt: at, endedAt: at, metricsJson: JSON.stringify(metrics) }];
    doc.querySelectorAll('.modal').forEach(m => m.remove());
    await loadSchedule();
    doc.dispatch('click', doc.querySelector('button[data-step-detail]'));
    await host.settle();
    return doc.querySelector('.query-guard__step-detail');
}
const rawShown = detail => detail.querySelector('pre') !== null;

test('처리할 DB Source 가 없어 끝난 단계는 [] 대신 그 뜻을 말한다', async () => {
    for (const name of ['revalidate', 'promote_candidate', 'tune_blocked']) {
        const detail = await detailOf(name, []);
        assert.equal(rawShown(detail), false, name);
        assert.match(detail.textContent, /query_guard\.schedule\.noEnabledTarget/, name);
    }
});

test('Pool 재동기는 켜짐 여부를 보지 않으므로 켠 DB Source 가 없다고 하지 않는다', async () => {
    const detail = await detailOf('resync_pool', []);
    assert.equal(rawShown(detail), false);
    assert.match(detail.textContent, /query_guard\.schedule\.noTarget/);
    assert.doesNotMatch(detail.textContent, /noEnabledTarget/);
});

test('첫 DB Source 전에 멈춘 단계는 대상이 없었다고 하지 않는다', async () => {
    const detail = await detailOf('revalidate', [], 'PAUSED');
    assert.equal(rawShown(detail), false);
    assert.match(detail.textContent, /query_guard\.schedule\.noMetrics/);
    assert.doesNotMatch(detail.textContent, /Target/);
});

test('tune_blocked 의 상세는 이 단계가 하는 일이 없음을 말하고, 다른 단계에는 그 말이 없다', async () => {
    const tune = await detailOf('tune_blocked', [{ dbConnectionId: 1, tuningAttempts: 0 }]);
    assert.match(tune.textContent, /query_guard\.schedule\.stepNote\.tuneBlocked/);
    assert.equal(rawShown(tune), true, '결과가 있으면 원문은 그대로 둔다');
    const revalidate = await detailOf('revalidate', [{ dbConnectionId: 1, demoted: 0, measured: 1, skipped: 0 }]);
    assert.doesNotMatch(revalidate.textContent, /stepNote/);
});
