// Purpose: incident — 2026-12-02 진행 중 단계의 경과 시간이 zone 없는 서버 시각을 브라우저 시간대로 읽어, KST 가 아닌 PC 에서는
// 시간대 차이만큼 틀리거나(KST 서쪽은 "—") 부풀려 보였다. 서버 시각은 KST 로 읽어 Date.now() 와 같은 시계로 잰다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule)가 답한다.
import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

process.env.TZ = 'America/Los_Angeles';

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

const startedAt = '2026-10-29T02:00:00';
const schedule = {
    enabled: true, isRunning: true, isPaused: false, startTime: '02:00', endTime: '06:00',
    currentCycle: {
        cycleStatus: 'RUNNING', runId: 'r1', currentStep: 'revalidate', startedAt,
        steps: [{ name: 'revalidate', status: 'RUNNING', startedAt }],
    },
};
await queryGuardTools({ views: { schedule: () => schedule, cycles: () => ({ content: [] }) } });

const { loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');

test('KST 가 아닌 PC 에서도 진행 중 단계의 경과 시간은 서버 시각(KST)에서 잰다', async () => {
    // 02:00:00 KST = 2026-10-28T17:00:00Z, 그 90초 뒤.
    const realNow = Date.now;
    mock.timers.enable({ apis: ['setTimeout'] });
    Date.now = () => Date.parse('2026-10-28T17:01:30Z');
    try {
        // loadSchedule 은 도구의 답(포트 왕복)까지 기다린다.
        await loadSchedule();
        for (let i = 0; i < 50; i++) await Promise.resolve();
    } finally {
        Date.now = realNow;
        mock.timers.reset();
    }
    const text = doc.getElementById('sch-step-timeline').textContent;
    assert.ok(text.includes('query_guard.schedule.dur.minSec|1|30'), '1분 30초여야 한다: ' + text);
});
