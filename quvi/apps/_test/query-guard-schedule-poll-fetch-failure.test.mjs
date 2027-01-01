// Purpose: incident — 2026-10-29 (#2551) 야간 사이클이 도는 중에 Schedule 조회가 한 번 실패하면 폴링이 영구히 멈추고,
// 카드는 RUNNING·멈춘 경과 시간인 채로 지금 상태처럼 남았다(실패 문구도 첫 성공 뒤에는 가려졌다).
// 실패 뒤에도 진행 중 사이클이면 다시 재고, 카드는 언제 것인지 말하며, 조회가 돌아오면 다시 그려야 한다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule·cycles)가 답한다.
// 폴링은 onScreen() 을 본다 — 이 문서에는 #query-guard-pool-content 가 없어 화면이 서 있는 것으로 친다.
import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, refuse, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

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

let scheduleUp = true;
let scheduleCalls = 0;
const liveSchedule = {
    enabled: true, isRunning: true, isPaused: false, startTime: '02:00', endTime: '06:00',
    currentCycle: {
        cycleStatus: 'RUNNING', runId: 'r1', currentStep: 'revalidate', startedAt: '2026-10-29T02:00:00',
        steps: [{ name: 'revalidate', status: 'RUNNING', startedAt: '2026-10-29T02:00:00' }],
    },
};
// web_quvi 의 502(본문 없음)는 도구의 거절이고 그 말이 그대로 사유다.
const host = await queryGuardTools({ views: {
    schedule: () => {
        scheduleCalls++;
        if (!scheduleUp) throw refuse('HTTP 502');
        return liveSchedule;
    },
    cycles: () => ({ content: [] }),
} });

const { loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');

// 폴링이 낸 조회가 포트를 돌아 그려질 때까지 — setTimeout 은 가짜 시계라 host.settle() 대신 setImmediate 로 돈다.
const flush = async () => {
    let quiet = 0;
    let last = -1;
    for (let i = 0; i < 200 && quiet < 3; i++) {
        await new Promise(resolve => setImmediate(resolve));
        quiet = host.inFlight === 0 && host.seen === last ? quiet + 1 : 0;
        last = host.seen;
    }
};
const summary = () => doc.getElementById('sch-cycle-summary').textContent;

test('진행 중 사이클에서 조회가 한 번 실패해도 폴링은 이어지고, 카드는 언제 것인지 말하며, 복구되면 다시 그린다', async () => {
    const origError = console.error;
    console.error = () => {};
    mock.timers.enable({ apis: ['setTimeout'] });
    try {
        await loadSchedule();
        assert.ok(summary().startsWith('query_guard.schedule.summary.running'), '진행 중 사이클을 그린다');

        scheduleUp = false;
        mock.timers.tick(10000);
        await flush();
        assert.equal(scheduleCalls, 2, '폴링이 실패한 조회를 냈다');
        assert.ok(summary().startsWith('query_guard.schedule.refreshFailed|'), '카드가 지금 것처럼 남지 않는다: ' + summary());
        assert.ok(summary().endsWith('|HTTP 502'), '실패 사유를 적는다');
        assert.equal(doc.getElementById('sch-cycle-status').textContent, 'RUNNING');

        mock.timers.tick(10000);
        await flush();
        assert.equal(scheduleCalls, 3, '실패 뒤에도 다시 잰다');

        scheduleUp = true;
        mock.timers.tick(10000);
        await flush();
        assert.equal(scheduleCalls, 4);
        assert.ok(summary().startsWith('query_guard.schedule.summary.running'), '복구되면 실패 문구를 걷고 다시 그린다');
    } finally {
        mock.timers.reset();
        console.error = origError;
    }
});
