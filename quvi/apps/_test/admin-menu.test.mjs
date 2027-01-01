// Purpose: incident — web_quvi's rail tests, moved with the rail. 2026-11 the narrowed Semantic Layer screen (`/semantic-layer`)
// lit no row anywhere (#5730): an address with no row of its own lights the row that names it (`data-also-path`). 2026-11-18 a
// rail panel opened on a phone swallowed the press on a dialog above it as an outside press: a press outside the panel folds it
// and stops there, a press inside a dialog above it reaches the dialog. Also, the rail draws only the rows the person's roles open,
// and the line between the screens the agent reads and those it does not only when a row stands below it.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: key => key, has: () => false };
globalThis.addEventListener = () => {};
let phone = false;
globalThis.matchMedia = () => ({ get matches() { return phone; }, addEventListener() {} });

const { AdminMenu, markActive } = await import('../admin/core/admin-menu.js');
const { MENU, GATES } = await import('../admin/registry.js');
const { useRoles, holdsAny } = await import('../admin/core/roles.js');

function page(roles) {
    doc.documentElement.setAttribute('class', '');
    doc.listeners = {};
    doc.body.innerHTML = '<aside class="gnb"><button id="gnbToggle"></button><nav id="gnbNav"></nav></aside>'
        + '<main class="admin-main"><button id="under">under</button></main>'
        + '<div class="confirm-dialog"><button id="inDialog">ok</button></div>';
    useRoles(roles);
    AdminMenu.mount(MENU, gate => holdsAny(GATES[gate]));
}

const item = path => doc.querySelector(`#gnbNav .gnb-item[data-path="${path}"]`);
const collapsed = () => doc.documentElement.classList.contains('gnb-collapsed');

test('따로 항목이 없는 주소에서는 data-also-path 로 그 주소를 든 항목이 켜지고, 묶음 머리도 켜진다', () => {
    page(['AUDITOR']);
    markActive('/semantic-layer');
    assert.equal(item('/admin/semantic-layer').classList.contains('is-active'), true);
    assert.equal(item('/admin/semantic-layer').getAttribute('aria-current'), 'page');
    assert.equal(item('/admin/eval').classList.contains('is-active'), false);
    assert.equal(doc.querySelector('.gnb-group__head').classList.contains('is-active'), true);
});

test('data-path 의 주소와 그 아래 주소에서 그 항목이 켜진다', () => {
    markActive('/admin/suggestions/11');
    assert.equal(item('/admin/suggestions').classList.contains('is-active'), true);
    assert.equal(item('/admin/semantic-layer').classList.contains('is-active'), false);
});

test('data-also-path 는 앞부분이 같은 다른 주소를 집지 않는다', () => {
    markActive('/semantic-layer-other');
    assert.equal(item('/admin/semantic-layer').classList.contains('is-active'), false);
    assert.equal(doc.querySelector('.gnb-group__head').classList.contains('is-active'), false);
});

test('data-also-path 는 공백으로 나눈 주소 여럿을 든다 — 분석 근거 화면에서도 Semantic Layer 항목이 켜진다', () => {
    markActive('/admin/analysis-evidence');
    assert.equal(item('/admin/semantic-layer').classList.contains('is-active'), true);
    assert.equal(item('/admin/versions').classList.contains('is-active'), false);
});

test('Eval Run 하나의 주소에서도 Eval 줄이 켜진다 — 메뉴 줄의 주소 아래다', () => {
    page(['AUDITOR']);
    markActive('/admin/eval/runs/7');
    assert.equal(item('/admin/eval').classList.contains('is-active'), true);
    assert.equal(item('/admin/versions').classList.contains('is-active'), false);
    assert.equal(doc.querySelector('.gnb-group__head').classList.contains('is-active'), true);
});

test('레일은 그 사람의 역할이 여는 줄만 그리고, 줄이 하나도 없으면 묶음도 그리지 않는다', () => {
    page(['UNIVERSE_ADMIN']);
    assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-item').map(a => a.getAttribute('data-path')),
        ['/admin/trace', '/admin/agent', '/admin/semantic-layer', '/admin/eval', '/admin/versions', '/admin/suggestions',
            '/admin/mcp-events', '/admin/universes', '/admin/mcp-servers', '/admin/mcp-gateway', '/admin/query-guard',
            '/admin/resources-versions']);
    // Access Admin 에게는 Resources Version 하나만 열린다 — 그 줄의 묶음만 선다.
    page(['ACCESS_ADMIN']);
    assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-group__head').map(h => h.getAttribute('data-group')), ['resources']);
    assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-item').map(a => a.getAttribute('data-path')), ['/admin/resources-versions']);
    assert.equal(doc.getElementById('traceErrorBadge'), null);
    page([]);
    assert.equal(doc.querySelectorAll('#gnbNav .gnb-group').length, 0);
    assert.equal(doc.querySelectorAll('#gnbNav .gnb-item').length, 0);
});

test('Trace 줄은 묶지 않고 맨 앞·묶음 앞에 서며, 아이콘 우상단에 빈 신호 점을 단다 — Slow Log·Session 주소에서도 켜진다', () => {
    page(['AUDITOR']);
    const trace = item('/admin/trace');
    assert.equal(trace.parentNode.getAttribute('id'), 'gnbNav');
    assert.equal(doc.querySelector('#gnbNav').firstElementChild, trace);
    const badge = trace.querySelector('.gnb-item-icon > .gnb-signals > .gnb-badge.gnb-badge--alert');
    assert.equal(badge.getAttribute('id'), 'traceErrorBadge');
    assert.equal(badge.textContent, '');
    for (const p of ['/admin/trace/slow-log', '/admin/trace/sessions/s-1']) {
        markActive(p);
        assert.equal(trace.classList.contains('is-active'), true, p);
    }
    markActive('/admin/trace-other');
    assert.equal(trace.classList.contains('is-active'), false);
});

test('가름선은 그 아래 줄이 설 때만 선다 — 선 아래 줄을 하나도 못 여는 사람(Semantic Layer Editor)의 레일에는 선이 없다', () => {
    page(['AUDITOR']);
    const nav = doc.getElementById('gnbNav');
    assert.equal(nav.querySelectorAll('.gnb-divider').length, 1);
    assert.equal(nav.childNodes.filter(n => n.nodeType === 1).map(n => n.className).join(' | '),
        'gnb-item | gnb-group | gnb-divider | gnb-group');
    page(['SL_EDITOR']);
    assert.equal(doc.querySelectorAll('#gnbNav .gnb-divider').length, 0);
});

test('Resources 묶음은 선 아래에 서고 — Query Guard 에서는 Resources 머리가 켜진다', () => {
    page(['SYSTEM_ADMIN']);
    const nav = doc.getElementById('gnbNav');
    assert.deepEqual(nav.children.map(c => c.classList.contains('gnb-divider') ? 'divider'
        : c.classList.contains('gnb-group') ? c.querySelector('.gnb-group__head').getAttribute('data-group') : c.getAttribute('data-path')),
        ['/admin/trace', 'context', 'qufeed', 'divider', 'resources']);
    // 묶음 안은 web_quvi 순서 — Universe · DB Source · MCP Server · MCP Gateway · Query Guard · Pipelines · Resources Version.
    assert.deepEqual(doc.querySelectorAll('#gnbFlyout-resources .gnb-item').map(a => a.getAttribute('data-path')),
        ['/admin/universes', '/admin/db-sources', '/admin/mcp-servers', '/admin/mcp-gateway', '/admin/license', '/admin/query-guard',
            '/admin/pipelines', '/admin/resources-versions']);
    for (const p of ['/admin/query-guard', '/admin/universes', '/admin/db-sources', '/admin/mcp-servers', '/admin/mcp-gateway',
        '/admin/license', '/admin/pipelines', '/admin/resources-versions']) {
        markActive(p);
        assert.equal(item(p).classList.contains('is-active'), true, p);
        assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-group__head.is-active').map(h => h.getAttribute('data-group')), ['resources']);
    }
    // 옛 /admin/mcp-servers/{id} 에서도 MCP Server 가 켜진다.
    markActive('/admin/mcp-servers/7');
    assert.equal(item('/admin/mcp-servers').classList.contains('is-active'), true);
    assert.equal(item('/admin/query-guard').classList.contains('is-active'), false);
});

test('Resources 의 License 줄은 web_quvi API Key 줄 자리(Query Guard 앞)에 열쇠 아이콘으로 서고, 옛 /admin/api-keys 에서도 켜진다 — System Admin 만', () => {
    page(['SYSTEM_ADMIN']);
    const panel = doc.getElementById(doc.querySelector('#gnbNav .gnb-group__head[data-group="resources"]').getAttribute('aria-controls'));
    assert.deepEqual(panel.querySelectorAll('.gnb-item').map(a => a.getAttribute('data-path')),
        ['/admin/universes', '/admin/db-sources', '/admin/mcp-servers', '/admin/mcp-gateway', '/admin/license', '/admin/query-guard',
            '/admin/pipelines', '/admin/resources-versions']);
    assert.ok(item('/admin/license').querySelector('path').getAttribute('d').startsWith('M21 2l-2 2m-7.61 7.61'), 'key');
    assert.ok(item('/admin/license').textContent.includes('License'));
    markActive('/admin/api-keys');
    assert.equal(item('/admin/license').classList.contains('is-active'), true);
    assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-group__head.is-active').map(h => h.getAttribute('data-group')), ['resources']);
    page(['UNIVERSE_ADMIN']);
    assert.equal(item('/admin/license'), null);
});

test('QuFeed 묶음은 Context 다음·선 위에 서고(눈 아이콘) MCP Event 줄은 종 아이콘이다 — MCP Event 에서는 QuFeed 머리가 켜진다', () => {
    page(['UNIVERSE_ADMIN']);
    const head = doc.querySelector('#gnbNav .gnb-group__head[data-group="qufeed"]');
    assert.equal(head.querySelector('path').getAttribute('d'), 'M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z', 'eye');
    assert.equal(item('/admin/mcp-events').querySelectorAll('path')[1].getAttribute('d'), 'M13.7 21a2 2 0 0 1-3.4 0', 'bell');
    assert.ok(item('/admin/mcp-events').textContent.includes('MCP Event'));
    markActive('/admin/mcp-events');
    assert.equal(item('/admin/mcp-events').classList.contains('is-active'), true);
    assert.deepEqual(doc.querySelectorAll('#gnbNav .gnb-group__head.is-active').map(h => h.getAttribute('data-group')), ['qufeed']);
    page(['AUDITOR']);
    assert.equal(doc.querySelector('#gnbNav .gnb-group__head[data-group="qufeed"]'), null, 'no row of QuFeed opens to an Auditor');
});

test('묶음 머리는 갈 곳이 아니라 여는 손잡이다 — 누르면 패널이 펴지고 다시 누르면 접힌다', async () => {
    page(['AUDITOR']);
    const head = doc.querySelector('.gnb-group__head');
    const panel = doc.getElementById(head.getAttribute('aria-controls'));
    head.getBoundingClientRect = () => ({ top: 10, right: 200 });
    panel.style = {};
    globalThis.innerWidth = 1200;
    globalThis.innerHeight = 800;
    assert.equal(head.getAttribute('data-path'), null);
    assert.equal(panel.hidden, true);
    await doc.dispatch('click', head);
    assert.equal(panel.hidden, false);
    assert.equal(head.getAttribute('aria-expanded'), 'true');
    await doc.dispatch('click', head);
    assert.equal(panel.hidden, true);
});

test('폰 폭에서는 레일이 접힌 채 시작한다', () => {
    phone = true;
    page(['AUDITOR']);
    assert.equal(collapsed(), true);
    phone = false;
});

test('폰에서 패널 바깥(어두운 막 너머의 화면)을 누르면 접히고, 그 누름은 밑의 화면에 닿지 않는다', async () => {
    phone = true;
    page(['AUDITOR']);
    await doc.dispatch('click', doc.getElementById('gnbToggle'));
    assert.equal(collapsed(), false);
    let stopped = false;
    await doc.dispatch('click', doc.getElementById('under'), { stopPropagation() { stopped = true; } });
    assert.deepEqual({ stopped, collapsed: collapsed() }, { stopped: true, collapsed: true });
    phone = false;
});

test('폰에서 패널 위에 뜬 창(확인창) 안의 누름은 그 창에 닿고 패널은 그대로다', async () => {
    phone = true;
    page(['AUDITOR']);
    await doc.dispatch('click', doc.getElementById('gnbToggle'));
    let stopped = false;
    await doc.dispatch('click', doc.getElementById('inDialog'), { stopPropagation() { stopped = true; } });
    assert.deepEqual({ stopped, collapsed: collapsed() }, { stopped: false, collapsed: false });
    phone = false;
});

test('접기 단추의 라벨은 누르면 할 일을 말한다', async () => {
    page(['AUDITOR']);
    const btn = doc.getElementById('gnbToggle');
    assert.equal(btn.getAttribute('aria-label'), 'sidebar.collapse');
    await doc.dispatch('click', btn);
    assert.equal(collapsed(), true);
    assert.equal(btn.getAttribute('aria-label'), 'sidebar.expand');
});
