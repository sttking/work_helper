// Purpose: incident — 2026-12-18 (#11118) 사이클이 끝나 카드는 SUCCESS 인데 실행 이력의 첫 행은 새로고침할 때까지 RUNNING 으로
// 남았다. 폴링을 멈추는 조회가 이력을 다시 읽지 않아, 실행 중에 지난 사이클을 보다가 끝난 뒤 돌아오거나 이력 조회가 사이클이 닫히기
// 직전에 나가면 이력을 고칠 차례가 오지 않는다. 끝난 것을 본 조회가 이력을 다시 읽고, 늦게 온 옛 이력은 새 이력을 덮지 않는다.
import { test, mock } from 'node:test';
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
doc.getElementById('sch-cycle-card').style = { setProperty() {}, removeProperty() {} };

const at = '2026-03-04T02:00:31';
const past = { runId: 'r0', status: 'SUCCESS', cycleStatus: 'SUCCESS', startedAt: '2026-03-03T02:00:31', endedAt: '2026-03-03T03:00:31', steps: [] };
let status = 'RUNNING';
const history = () => ({ content: [{ runId: 'r1', status, startedAt: at, endedAt: null }, past] });
let answerCycles = async () => history();
const host = await queryGuardTools({ views: {
    schedule: () => ({
        enabled: true, isRunning: status === 'RUNNING', isPaused: false, startTime: '02:00', endTime: '06:00',
        currentCycle: { cycleStatus: status, runId: 'r1', startedAt: at, steps: [] },
    }),
    cycles: () => answerCycles(),
    cycle: () => ({ summary: past, steps: [] }),
} });

const { showSchedule, loadCycleHistory } = await import('../admin/query-guard/tabs/tab-schedule.js');
const { go, onAddressChange } = await import('../admin/query-guard/core/query-guard-nav.js');
onAddressChange(showSchedule);

// 폴링의 시계만 가짜라 host.settle() 대신 setImmediate 로 조용해질 때까지 돈다.
const flush = async () => {
    let quiet = 0;
    let last = -1;
    for (let i = 0; i < 200 && quiet < 3; i++) {
        await new Promise(resolve => setImmediate(resolve));
        quiet = host.inFlight === 0 && host.seen === last ? quiet + 1 : 0;
        last = host.seen;
    }
};
const cardStatus = () => doc.getElementById('sch-cycle-status').textContent;
const firstRow = () => doc.querySelectorAll('#query-guard-runs-tbody tr')[0].querySelector('.pill').textContent;

test('실행 중에 지난 사이클을 보다가 끝난 뒤 돌아오면 이력 첫 행도 끝난 상태다', async () => {
    mock.timers.enable({ apis: ['setTimeout'] });
    try {
        showSchedule();
        await flush();
        assert.equal(firstRow(), 'RUNNING');

        go({ run: 'r0' }, true);
        await flush();
        status = 'SUCCESS';
        go({ run: '' }, true);
        await flush();
        assert.equal(cardStatus(), 'SUCCESS');
        assert.equal(firstRow(), 'SUCCESS');
    } finally {
        mock.timers.reset();
    }
});

test('폴링의 이력 조회 직후 사이클이 닫혀도 이력 첫 행은 끝난 상태가 된다', async () => {
    mock.timers.enable({ apis: ['setTimeout'] });
    try {
        status = 'RUNNING';
        go({ run: 'r0' }, true);
        go({ run: '' }, true);
        await flush();
        assert.equal(cardStatus(), 'RUNNING');

        const beforeClose = history();
        status = 'SUCCESS';
        let asked = 0;
        answerCycles = async () => (asked++ === 0 ? beforeClose : history());
        mock.timers.tick(10000);
        await flush();
        assert.equal(cardStatus(), 'SUCCESS');
        assert.equal(firstRow(), 'SUCCESS');
    } finally {
        answerCycles = async () => history();
        mock.timers.reset();
    }
});

test('늦게 온 옛 이력은 새 이력을 덮지 않는다', async () => {
    status = 'RUNNING';
    const old = history();
    status = 'SUCCESS';
    const replies = [];
    answerCycles = () => new Promise(resolve => replies.push(resolve));
    const older = loadCycleHistory();
    const newer = loadCycleHistory();
    while (replies.length < 2) await new Promise(resolve => setImmediate(resolve));
    replies[1](history());
    await newer;
    assert.equal(firstRow(), 'SUCCESS');
    replies[0](old);
    await older;
    assert.equal(firstRow(), 'SUCCESS');
});
