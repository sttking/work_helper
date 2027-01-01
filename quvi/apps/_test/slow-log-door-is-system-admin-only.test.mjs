// Purpose: invariant — web_quvi SlowLogDoorIsSystemAdminOnlyTest 와 TraceOldAddressNotKeptTest 의 Slow Log 몫을 앱으로: 로그 ring 은
// JVM 전체의 줄이라 Universe 로 좁히지 못한다. 그래서 Slow Log 화면과 Trace 탭 줄의 그 탭은 System Admin 에게만 열리고, 같은
// Trace 의 다른 탭은 그대로다. 화면은 `/admin/trace/slow-log` 에서만 서고, 옛 주소 `/admin/slow-log` 는 어느 화면도 집지 않아
// 돌려보내지 않는다. 열리지 않는 사람이 그 주소를 열면 열리는 첫 화면(Trace)으로 가며 왜 왔는지 듣는다.
// Rule: WI-C14
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: key => key.startsWith('shared.accessDenied.role.') };
const alerts = [];
globalThis.SemanticUtils = { showAlert: (text, type) => { alerts.push([type, text]); } };
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');

const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');
const { Screens } = await import('../admin/core/screens.js');
const { BUNDLES, GATES, MENU } = await import('../admin/registry.js');
const { visibleRows } = await import('../admin/core/admin-menu.js');
const { useRoles, holdsAny } = await import('../admin/core/roles.js');
const { traceTabs } = await import('../admin/trace/trace-cells.js');

const trace = BUNDLES.find(b => b.id === 'trace');
doc.body.innerHTML = trace.screens.map(s => `<div id="${s.root}" hidden></div>`).join('');

// 화면 모듈 대신 연 주소만 적는 손잡이 — 여기서 보는 것은 어느 화면이 서는가다.
const opened = [];
const screens = trace.screens.map(s => ({ root: s.root, gate: s.gate, match: s.match,
    load: async () => ({ open: () => { opened.push(s.root + ' ' + frameLocation.pathname); } }) }));
const opens = gate => !!GATES[gate] && holdsAny(GATES[gate]);
// 첫 화면은 이 시험이 세운 화면(Trace 묶음) 가운데 열리는 첫 메뉴 줄이다 — 다른 묶음의 줄은 이 시험에 화면이 없다.
const start = () => Screens.start({ screens, opens, gateRoles: gate => GATES[gate] || [],
    landing: () => (visibleRows(MENU, opens).find(r => screens.some(s => s.match(r.path))) || {}).path || null });

test('System Admin 만 Slow Log 을 열고, 다른 역할은 Trace 를 그대로 연다', () => {
    useRoles(['SYSTEM_ADMIN']);
    assert.equal(holdsAny(GATES.SLOW_LOG), true);
    for (const role of ['UNIVERSE_ADMIN', 'AUDITOR', 'SL_EDITOR', 'SL_MAINTAINER']) {
        useRoles([role]);
        assert.equal(holdsAny(GATES.SLOW_LOG), false, role);
        assert.equal(holdsAny(GATES.TRACE), true, 'trace ' + role);
    }
});

test('Slow Log 화면은 Trace 아래 주소에서만 SLOW_LOG 뒤에 서고, 옛 주소는 어느 화면도 집지 않는다', () => {
    const at = path => trace.screens.filter(s => s.match(path));
    assert.deepEqual(at('/admin/trace/slow-log').map(s => [s.root, s.gate]), [['slow-log-content', 'SLOW_LOG']]);
    for (const p of ['/admin/slow-log', '/admin/trace/slow-log/x']) {
        assert.equal(BUNDLES.flatMap(b => b.screens).some(s => s.match(p)), false, p);
    }
});

test('Trace 의 탭 줄은 System Admin 에게만 Slow Log 탭을 단다', () => {
    const tabs = slowLog => traceTabs({ active: 'workflow', tabHref: v => '/admin/trace?view=' + v, count: null, slowLog })
        .includes('/admin/trace/slow-log');
    useRoles(['SYSTEM_ADMIN']);
    assert.equal(tabs(opens('SLOW_LOG')), true);
    useRoles(['AUDITOR']);
    assert.equal(tabs(opens('SLOW_LOG')), false);
});

test('열리지 않는 사람이 그 주소를 열면 Trace 로 가며 System Admin 이 여는 화면이라고 듣고, System Admin 은 그 화면이 선다', async () => {
    useRoles(['AUDITOR']);
    frameHistory.replaceState(null, '', '/admin/trace/slow-log');
    await start();
    assert.equal(frameLocation.pathname, '/admin/trace');
    assert.deepEqual(opened, ['history-content /admin/trace']);
    assert.deepEqual(alerts, [['warning', 'shared.accessDenied.needsRole shared.accessDenied.role.SYSTEM_ADMIN']]);
    assert.equal(doc.getElementById('slow-log-content').hidden, true);

    useRoles(['SYSTEM_ADMIN']);
    opened.length = 0;
    alerts.length = 0;
    frameHistory.replaceState(null, '', '/admin/trace/slow-log');
    await start();
    assert.deepEqual(opened, ['slow-log-content /admin/trace/slow-log']);
    assert.deepEqual(alerts, []);
    assert.equal(doc.getElementById('slow-log-content').hidden, false);
});
