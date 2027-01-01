// Purpose: incident — 2026-12-03 (#8895) Schedule 탭을 열면 응답이 오기 전 1초 남짓 카드에 DISABLED·설정 경고 문구·PENDING 다섯이
// 먼저 섰다가, 응답이 오자 SUCCESS 로 바뀌었다. 응답 전에는 불러오는 중만 서고, DISABLED 는 응답이 enabled=false 일 때만 선다.
// incident — 2026-12-13 (#10206) 읽는 동안 카드가 i 하나만 든 빈 상자로 섰다가 이번 밤 표가 들어서며 290px 남짓 커져
// 실행 이력을 밀어 냈다. 읽는 동안은 이번 밤 표 자리에 Loading 이 서고 카드는 지난 화면에서 잰 높이를 미리 잡는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 조회는 fetch 대신 호스트의 도구(ReadResources view schedule·cycles)가 답하고,
// 응답 전은 schedule 의 답을 붙잡아 둔 동안이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils, timeText } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<div id="sch-cycle-card"><span id="sch-cycle-status">IDLE</span><span id="sch-cycle-summary"></span>'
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
const stored = new Map([['quvi.queryGuard.scheduleCardHeight', '312']]);
globalThis.localStorage = { getItem: k => stored.get(k) ?? null, setItem: (k, v) => { stored.set(k, v); } };
const card = doc.getElementById('sch-cycle-card');
card.style = { setProperty(k, v) { this[k] = v; }, removeProperty(k) { delete this[k]; } };
card.getBoundingClientRect = () => ({ top: 0, bottom: 280, left: 0, right: 0, width: 0, height: 280 });

const at = '2026-12-03T02:00:31';
let schedule = {
    enabled: true, isRunning: false, isPaused: false, startTime: '02:00', endTime: '06:00',
    currentCycle: {
        cycleStatus: 'SUCCESS', runId: 'r1', startedAt: at, endedAt: at,
        steps: ['revalidate', 'promote_candidate', 'tune_blocked', 'resync_pool', 'purge']
            .map(name => ({ name, status: 'SUCCESS', startedAt: at, endedAt: at })),
    },
};
let answer;
const gate = new Promise(resolve => { answer = resolve; });
const host = await queryGuardTools({ views: {
    schedule: async () => {
        await gate;
        return schedule;
    },
    cycles: () => ({ content: [] }),
} });

const { showSchedule, loadSchedule } = await import('../admin/query-guard/tabs/tab-schedule.js');

// 응답 전 — schedule 조회가 호스트에 닿을 때까지만 돈다(그 답은 gate 가 붙잡고 있다).
const scheduleAsked = async () => {
    for (let i = 0; i < 200; i++) {
        if (host.calls.some(c => c.name === 'ReadResources' && c.arguments.view === 'schedule')) return;
        await new Promise(resolve => setTimeout(resolve, 0));
    }
};
const el = id => doc.getElementById(id);

test('응답 전에는 카드가 불러오는 중만 세우고 상태·설정 경고·단계를 단정하지 않는다', async () => {
    showSchedule();
    await scheduleAsked();
    assert.equal(el('sch-cycle-status').hidden, true, '상태 칩이 응답 전에 서지 않는다');
    assert.doesNotMatch(el('sch-cycle-summary').textContent, /windowInvalid/);
    assert.equal(el('sch-night').hidden, false, '이번 밤 표 자리가 응답 전부터 선다');
    assert.match(el('sch-night-tbody').textContent, /common\.loading/, '그 자리에 Loading 이 선다');
    assert.ok(card.classList.contains('query-guard__cycle-card--loading'), '카드가 읽는 동안의 높이를 잡는다');
    assert.equal(card.style['--query-guard-cycle-card-height'], '312px', '잡는 높이는 지난 화면에서 잰 높이다');
    assert.equal(el('sch-step-fold').hidden, true, '단계 기록이 응답 전에 서지 않는다');
    assert.doesNotMatch(el('sch-step-timeline').innerHTML, /PENDING/);
});

test('응답이 오면 그 사이클을 그린다', async () => {
    answer();
    await host.settle();
    assert.equal(el('sch-cycle-status').hidden, false);
    assert.equal(el('sch-cycle-status').textContent, 'SUCCESS');
    assert.equal(el('sch-step-fold').hidden, false);
    assert.match(el('sch-step-fold-summary').textContent, /query_guard\.schedule\.stepFold\.allDone\|5/);
    assert.equal(card.classList.contains('query-guard__cycle-card--loading'), false, '다 읽으면 잡아 둔 높이를 놓는다');
    assert.equal(card.style['--query-guard-cycle-card-height'], undefined);
    assert.equal(stored.get('quvi.queryGuard.scheduleCardHeight'), '280', '다음 화면이 잡을 높이로 지금 높이를 남긴다');
});

test('DISABLED 는 응답이 enabled=false 일 때 선다', async () => {
    schedule = { enabled: false, isRunning: false, isPaused: false, currentCycle: null };
    await loadSchedule();
    assert.equal(el('sch-cycle-status').textContent, 'DISABLED');
    assert.equal(el('sch-cycle-summary').textContent, 'query_guard.schedule.summary.windowInvalid');
});
