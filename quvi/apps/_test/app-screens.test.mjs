// Purpose: invariant — the pages web_quvi opened one by one live in one app document: an address of web_quvi's shape picks the
// one screen that stands, a `/admin/…` link moves to it without leaving the frame, back and forward walk the in-app addresses
// as they walked web_quvi's pages, the rail lights the row web_quvi's rail lit for that address, and an address of a screen
// the person's roles do not open — or the deployment has turned off — lands on the first screen they do open, saying why, as
// web_quvi's door and its feature-off page did.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: key => key.startsWith('shared.accessDenied.role.') };
const alerts = [];
globalThis.SemanticUtils = { showAlert: (text, type) => { alerts.push([type, text]); } };

// The frame's own session history: entries carry only state (a sandboxed document has no origin, so no URL), and back fires
// popstate with the entry it returns to.
const popListeners = [];
globalThis.addEventListener = (type, fn) => { if (type === 'popstate') popListeners.push(fn); };
const realHistory = {
    entries: [null], at: 0,
    pushState(state, title, url) {
        assert.equal(url, undefined, 'a sandboxed frame cannot rewrite its URL');
        this.entries = this.entries.slice(0, this.at + 1).concat([state]);
        this.at++;
    },
    replaceState(state, title, url) {
        assert.equal(url, undefined, 'a sandboxed frame cannot rewrite its URL');
        this.entries[this.at] = state;
    },
    async go(delta) {
        this.at += delta;
        await Promise.all(popListeners.map(fn => fn({ state: this.entries[this.at] })));
        await new Promise(r => setTimeout(r, 0));
    }
};
globalThis.history = realHistory;

const { frameLocation } = await import('../admin/core/frame-history.js');
const { Screens, navigate } = await import('../admin/core/screens.js');
const { AdminMenu, visibleRows, menuOpens } = await import('../admin/core/admin-menu.js');
const { MENU, GATES } = await import('../admin/registry.js');
const { useRoles, holdsAny } = await import('../admin/core/roles.js');

doc.body.innerHTML = `
  <button id="gnbToggle"></button>
  <nav id="gnbNav"></nav>
  <div id="history-content"></div>
  <div id="history-session-content" hidden></div>
  <div id="sl-content" hidden></div>
  <div id="analysis-evidence-content" hidden></div>
  <div id="evalRuns-content" hidden><a id="row" href="/admin/eval/runs/142?status=FAIL">row</a></div>
  <div id="evalRun-content" hidden><a id="back" href="/admin/eval/runs">back</a></div>
  <div id="versions-content" hidden></div>
  <div id="query-guard-pool-content" hidden></div>`;

const opened = [];
const popped = [];
function screen(root, gate, match, withPop) {
    return { root, gate, match, load: async () => ({
        open: () => { opened.push(root + ' ' + frameLocation.pathname + frameLocation.search); },
        pop: withPop ? () => { popped.push(root + ' ' + frameLocation.search); } : undefined
    }) };
}
const SCREENS = [
    screen('history-content', 'TRACE', p => p === '/admin/trace'),
    screen('history-session-content', 'TRACE', p => /^\/admin\/trace\/sessions\/[^/]+$/.test(p)),
    screen('sl-content', 'SEMANTIC_LAYER', p => p === '/admin/semantic-layer', true),
    screen('analysis-evidence-content', 'ANALYSIS_EVIDENCE', p => p === '/admin/analysis-evidence'),
    screen('evalRuns-content', 'EVAL', p => p === '/admin/eval' || p === '/admin/eval/runs'),
    screen('evalRun-content', 'EVAL', p => /^\/admin\/eval\/runs\/\d+$/.test(p)),
    screen('versions-content', 'VERSION', p => p === '/admin/versions'),
    screen('query-guard-pool-content', 'QUERY_GUARD', p => p === '/admin/query-guard')
];
const opens = gate => !!GATES[gate] && holdsAny(GATES[gate]);
const start = () => Screens.start({
    screens: SCREENS, opens, gateRoles: gate => GATES[gate] || [],
    landing: () => (visibleRows(MENU, opens)[0] || {}).path || null,
    onShow: AdminMenu.markActive
});

const lit = () => doc.querySelectorAll('#gnbNav .is-active').map(a => a.getAttribute('data-path') || a.getAttribute('data-group'));
const standing = () => SCREENS.map(s => s.root).filter(id => !doc.getElementById(id).hidden);

// web_quvi [Admin] 의 adminHome — 운영 목록의 열리는 첫 줄. 앞의 콘솔 대화 화면은 옮기지 않았고 Inbox 는 앱에 없어 Trace 다.
test('처음에는 열리는 첫 화면(Trace)이 서고 그 줄이 켜진다', async () => {
    useRoles(['AUDITOR']);
    AdminMenu.mount(MENU, opens);
    await start();
    assert.deepEqual(standing(), ['history-content']);
    assert.equal(frameLocation.pathname, '/admin/trace');
    assert.deepEqual(lit(), ['/admin/trace']);
});

test('Session 상세에서도 Trace 줄이 켜진다 — 주소가 그 줄 아래다', async () => {
    await navigate('/admin/trace/sessions/s-1?back=%2Fadmin%2Ftrace%3Fview%3Dsession');
    assert.deepEqual(standing(), ['history-session-content']);
    assert.deepEqual(lit(), ['/admin/trace']);
    await navigate('/admin/semantic-layer');
    assert.deepEqual(lit(), ['context', '/admin/semantic-layer']);
});

test('레일의 Eval → 행 → 돌아가기가 frame 안에서 옮겨 가고, Eval Run 하나에서도 Eval 가 켜진다', async () => {
    await doc.dispatch('click', doc.querySelector('#gnbNav [data-path="/admin/eval"]'));
    assert.deepEqual(standing(), ['evalRuns-content']);
    assert.deepEqual(lit(), ['context', '/admin/eval']);

    let prevented = false;
    await doc.dispatch('click', doc.getElementById('row'), { preventDefault() { prevented = true; } });
    assert.ok(prevented, 'the link does not leave the frame');
    assert.deepEqual(standing(), ['evalRun-content']);
    assert.deepEqual(lit(), ['context', '/admin/eval']);
    assert.equal(opened.at(-1), 'evalRun-content /admin/eval/runs/142?status=FAIL');

    await doc.dispatch('click', doc.getElementById('back'));
    assert.deepEqual(standing(), ['evalRuns-content']);
});

test('뒤로 가기는 앞의 앱 안 주소로 돌아가 그 화면을 다시 세우고, 앞으로 가기는 다시 나아간다', async () => {
    await realHistory.go(-1);
    assert.deepEqual(standing(), ['evalRun-content']);
    assert.equal(opened.at(-1), 'evalRun-content /admin/eval/runs/142?status=FAIL');
    await realHistory.go(-1);
    assert.deepEqual(standing(), ['evalRuns-content']);
    await realHistory.go(-1);
    assert.deepEqual(standing(), ['sl-content']);
    assert.deepEqual(lit(), ['context', '/admin/semantic-layer']);
    await realHistory.go(-1);
    assert.deepEqual(standing(), ['history-session-content']);
    await realHistory.go(1);
    await realHistory.go(1);
    assert.deepEqual(standing(), ['evalRuns-content']);
});

test('같은 화면 안의 뒤로 가기는 그 화면이 주소를 다시 읽게 한다(web_quvi 의 popstate)', async () => {
    await navigate('/admin/semantic-layer?table=orders');
    await navigate('/admin/semantic-layer?table=orders&column=region');
    await realHistory.go(-1);
    assert.deepEqual(standing(), ['sl-content']);
    assert.equal(popped.at(-1), 'sl-content ?table=orders');
});

test('Analysis Evidence 주소는 web_quvi 처럼 Semantic Layer 를 켠다', async () => {
    await navigate('/admin/analysis-evidence?table=orders');
    assert.deepEqual(standing(), ['analysis-evidence-content']);
    assert.deepEqual(lit(), ['context', '/admin/semantic-layer']);
});

test('모르는 주소는 말없이 첫 화면이다', async () => {
    alerts.length = 0;
    await navigate('/admin/nowhere');
    assert.deepEqual(standing(), ['history-content']);
    assert.equal(frameLocation.pathname, '/admin/trace');
    assert.deepEqual(alerts, []);
});

test('그 사람에게 닫힌 화면의 주소는 열리는 첫 화면으로 옮기고, 그 화면을 여는 역할을 이름 지어 알린다', async () => {
    const closed = GATES.EVAL;
    GATES.EVAL = ['SYSTEM_ADMIN'];
    try {
        alerts.length = 0;
        await navigate('/admin/eval/runs/142');
        assert.deepEqual(standing(), ['history-content']);
        assert.equal(frameLocation.pathname, '/admin/trace');
        assert.deepEqual(alerts, [['warning', 'shared.accessDenied.needsRole shared.accessDenied.role.SYSTEM_ADMIN']]);
    } finally {
        GATES.EVAL = closed;
    }
});

test('옮겨 온 화면의 주소만 앱에 있다 — 없는 화면(Trace)으로 가는 링크는 그리지 않을 수 있다', () => {
    assert.equal(Screens.has('/admin/eval/runs/142'), true);
    assert.equal(Screens.has('/admin/query-guard'), true);
    assert.equal(Screens.has('/admin/trace/workflows/wf-1'), false);
});

test('배포에서 꺼진 화면(Query Guard)의 주소는 열리는 첫 화면으로 옮기고, 역할이 아니라 꺼져 있다는 문장으로 알린다', async () => {
    useRoles(['UNIVERSE_ADMIN']);
    // app.js 와 같은 배선 — 줄의 조건(menuOpens)이 닫은 화면은 그 주소에서도 닫히고 그 조건의 문장으로 알린다.
    const shown = await menuOpens(MENU, opens, {
        queryGuardOn: { check: () => false, closesScreen: 'error.featureOff.queryGuard' }
    });
    AdminMenu.mount(MENU, shown);
    assert.equal(doc.querySelector('#gnbNav [data-path="/admin/query-guard"]'), null);
    // 묶음은 남는다 — 같은 묶음의 다른 줄(Universe·MCP Server·MCP Gateway·Resources Version)은 Query Guard 의 조건과 상관없다.
    assert.deepEqual(doc.querySelectorAll('#gnbFlyout-resources .gnb-item').map(a => a.getAttribute('data-path')),
        ['/admin/universes', '/admin/mcp-servers', '/admin/mcp-gateway', '/admin/resources-versions']);
    const openNow = gate => opens(gate) && !shown.closed.has(gate);
    alerts.length = 0;
    await Screens.start({
        screens: SCREENS, opens: openNow, gateRoles: gate => GATES[gate] || [],
        closedWords: gate => shown.closed.get(gate) || null,
        landing: () => (visibleRows(MENU, shown)[0] || {}).path || null,
        onShow: AdminMenu.markActive
    });
    await navigate('/admin/query-guard?tab=schedule');
    assert.deepEqual(standing(), ['history-content']);
    assert.equal(frameLocation.pathname, '/admin/trace');
    assert.deepEqual(alerts, [['warning', 'error.featureOff.queryGuard']]);
    // 켜진 배포의 같은 사람에게는 그 화면이 선다.
    await Screens.start({ screens: SCREENS, opens, gateRoles: gate => GATES[gate] || [], landing: () => '/admin/semantic-layer',
        onShow: AdminMenu.markActive });
    await navigate('/admin/query-guard?tab=schedule');
    assert.deepEqual(standing(), ['query-guard-pool-content']);
});
