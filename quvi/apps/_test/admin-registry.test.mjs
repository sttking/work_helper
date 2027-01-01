// Purpose: invariant — the admin app has one place a screen bundle joins (registry.js), and the manifest the server reads agrees
// with it: the app is listed to exactly the roles that can open at least one of its screens, and it declares exactly the tools
// its bundles call. Each menu row leads to a screen registered there, behind the same door; the rows, their order, groups,
// wording, dividing line and lit addresses are web_quvi's admin rail; which rows a person sees follows web_quvi's role rules;
// and a bundle the deployment has turned off (Query Guard) is closed only for the people whose roles open it.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { BUNDLES, GATES, MENU, MENU_CONDITIONS, opensAt } from '../admin/registry.js';
import { visibleMenu, visibleRows, menuOpens } from '../admin/core/admin-menu.js';
import { expand, useRoles, holdsAny, rolesKnown } from '../admin/core/roles.js';

const manifest = JSON.parse(readFileSync(new URL('../admin/manifest.json', import.meta.url), 'utf8'));
const html = readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
const BUILT_IN = ['SYSTEM_ADMIN', 'ACCESS_ADMIN', 'UNIVERSE_ADMIN', 'SL_EDITOR', 'SL_APPROVER', 'SL_MAINTAINER', 'AUDITOR'];
const screens = BUNDLES.flatMap(b => b.screens);
const rows = MENU.filter(e => !e.divider).flatMap(e => e.rows || [e]);

function seenBy(roles) {
    useRoles(roles);
    return visibleRows(MENU, gate => holdsAny(GATES[gate])).map(r => r.label);
}

test('manifest 의 needs 는 앱의 화면 가운데 하나라도 여는 내장 역할의 합이다 — 역할 하나씩, 사다리를 펴서', () => {
    const opensAny = role => screens.some(s => expand([role]).some(r => GATES[s.gate].includes(r)));
    const expected = BUILT_IN.filter(opensAny);
    assert.deepEqual([...manifest.needs.anyRole].sort(), [...expected].sort());
    assert.deepEqual(Object.keys(manifest.needs), ['anyRole']);
});

test('manifest 의 tools 는 묶음들이 부르는 도구의 합 그대로이고, 한 이름은 한 번만 선다', () => {
    const declared = {};
    BUNDLES.forEach(b => Object.entries(b.tools).forEach(([server, names]) => {
        names.forEach(n => {
            assert.ok(!Object.values(declared).some(list => list.includes(n)), n + ' is declared by two bundles');
            (declared[server] = declared[server] || []).push(n);
        });
    }));
    assert.deepEqual(Object.keys(manifest.tools).sort(), Object.keys(declared).sort());
    for (const server of Object.keys(declared)) {
        assert.equal(new Set(manifest.tools[server]).size, manifest.tools[server].length, 'a tool named twice in the manifest');
        assert.deepEqual([...manifest.tools[server]].sort(), [...declared[server]].sort());
    }
});

test('메뉴의 줄마다 같은 문 뒤의 화면이 그 주소에 있고, 화면마다 문이 있고 index.html 에 뿌리가 있다', () => {
    for (const row of rows) {
        const s = screens.find(x => x.match(row.path));
        assert.ok(s, row.path + ' has no screen');
        assert.equal(s.gate, row.gate, row.path);
    }
    for (const s of screens) {
        assert.ok(GATES[s.gate], s.root + ' gate ' + s.gate);
        assert.ok(html.includes(`id="${s.root}"`), s.root + ' is not in index.html');
        assert.equal(typeof s.load, 'function');
    }
});

test('메뉴는 web_quvi 어드민 레일 가운데 옮긴 화면의 줄이다 — 묶지 않은 Trace 다음 Context 묶음, QuFeed 묶음, 가름선, Resources 묶음', () => {
    assert.deepEqual(MENU.map(e => e.divider ? '—' : e.rows ? [e.group, e.label] : [e.label, e.path, e.gate]),
        [['Trace', '/admin/trace', 'TRACE'], ['context', 'Context'], ['qufeed', 'QuFeed'], '—', ['resources', 'Resources']]);
    // Slow Log 는 따로 줄이 없다 — Trace 의 탭이고 주소가 Trace 아래라 Trace 가 켜진다. 실패 몰림 점은 Trace 줄의 것이다.
    assert.equal(MENU[0].alsoPath, undefined);
    assert.deepEqual([MENU[0].badge, MENU[0].badgeAlert], ['traceErrorBadge', true]);
    assert.deepEqual(MENU[1].rows.map(r => [r.label, r.path, r.gate]), [
        ['Agent', '/admin/agent', 'AGENT'],
        ['Semantic Layer', '/admin/semantic-layer', 'SEMANTIC_LAYER'],
        ['Eval', '/admin/eval', 'EVAL'],
        ['Version', '/admin/versions', 'VERSION'],
        ['Suggestions', '/admin/suggestions', 'SUGGESTIONS']
    ]);
    assert.deepEqual(MENU[1].rows[1].alsoPath, ['/semantic-layer', '/admin/analysis-evidence']);
    assert.deepEqual(MENU[2].rows.map(r => [r.label, r.path, r.gate, r.shownIf]), [['MCP Event', '/admin/mcp-events', 'MCP_EVENT', 'mcpEventOn']]);
    // Resources 는 web_quvi 의 줄 순서다 — API Key 줄 자리(MCP Gateway 다음)에 License 를 두고(옛 주소 /admin/api-keys 가 그 줄을 켠다).
    assert.deepEqual(MENU[4].rows.map(r => [r.label, r.path, r.gate, r.shownIf]), [
        ['Universe', '/admin/universes', 'UNIVERSE', undefined],
        ['DB Source', '/admin/db-sources', 'DB_SOURCE', undefined],
        ['MCP Server', '/admin/mcp-servers', 'MCP_SERVER', undefined],
        ['MCP Gateway', '/admin/mcp-gateway', 'MCP_GATEWAY', undefined],
        ['License', '/admin/license', 'LICENSE', undefined],
        ['Query Guard', '/admin/query-guard', 'QUERY_GUARD', 'queryGuardOn'],
        ['Pipelines', '/admin/pipelines', 'PIPELINE', undefined],
        ['Resources Version', '/admin/resources-versions', 'RESOURCES_VERSION', undefined]
    ]);
    assert.deepEqual(MENU[4].rows.find(r => r.gate === 'LICENSE').alsoPath, ['/admin/api-keys']);
});

// #10965 — 목록을 보고 폼으로 고치는 화면은 앱에 두지 않는다: 사람이 대화로 묻고 agent 가 같은 도구로 한다. 그 주소는 어느 화면도
// 집지 않아 첫 화면이고, 그 화면으로 가던 링크는 글로 선다(opensAt).
test('Inbox·Column Label·Code Mapping·Inquiry Purpose·Starter Question 의 주소는 앱에 없고, 메뉴에도 그 줄이 없다', () => {
    const gone = ['/admin/inbox', '/admin/inbox/7', '/admin/issues', '/admin/issues/7', '/admin/column-labels', '/admin/code-mappings',
        '/admin/code-mappings/11', '/admin/inquiry-purpose', '/admin/starter-questions'];
    for (const p of gone) {
        assert.equal(screens.some(x => x.match(p)), false, p);
        assert.equal(rows.some(r => r.path === p || (r.alsoPath || []).includes(p)), false, p);
    }
    useRoles(['SYSTEM_ADMIN', 'SL_EDITOR']);
    for (const p of gone) assert.equal(opensAt(p), false, p);
    useRoles(undefined);
});

// web_quvi ConsoleGate: TRACE 는 System Admin·Universe Admin·Semantic Layer Editor·Auditor, SLOW_LOG 는 System Admin 만(로그 ring 은
// Universe 로 좁히지 못한다). Trace 목록·Session 상세·발화 상세는 TRACE, Slow Log 는 SLOW_LOG 뒤에 있다.
test('Trace·Slow Log 의 문은 web_quvi ConsoleGate 의 그 줄이고, Trace 목록·Session 상세·발화 상세는 TRACE, Slow Log 는 SLOW_LOG 뒤에 있다', () => {
    assert.deepEqual(GATES.TRACE, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'SL_EDITOR', 'AUDITOR']);
    assert.deepEqual(GATES.SLOW_LOG, ['SYSTEM_ADMIN']);
    const trace = BUNDLES.find(b => b.id === 'trace');
    assert.deepEqual(trace.screens.map(s => [s.root, s.gate]),
        [['history-content', 'TRACE'], ['history-session-content', 'TRACE'], ['slow-log-content', 'SLOW_LOG'],
            ['history-workflow-content', 'TRACE']]);
    assert.ok(trace.screens[0].match('/admin/trace'));
    assert.ok(trace.screens[1].match('/admin/trace/sessions/s-1'));
    assert.ok(trace.screens[2].match('/admin/trace/slow-log'));
    assert.ok(trace.screens[3].match('/admin/trace/workflows/wf-1'));
    // 옛 주소(/admin/slow-log)는 web_quvi 처럼 돌려보내지 않는다 — 어느 화면도 집지 않아 첫 화면이다.
    for (const p of ['/admin/trace/sessions/s-1/x', '/admin/trace/workflows/wf-1/x', '/admin/slow-log', '/admin/trace/slow-log/x']) {
        assert.equal(screens.some(x => x.match(p)), false, p);
    }
});

test('Eval 의 주소 — 메뉴 줄의 주소와 목록은 Eval Runs(web_quvi 의 집), 번호가 붙으면 Eval Run 하나, Eval Cases 는 목록과 연 Eval Case 가 한 화면이다', () => {
    const rootOf = path => (screens.find(s => s.match(path)) || {}).root;
    assert.equal(rootOf('/admin/eval'), 'evalRuns-content');
    assert.equal(rootOf('/admin/eval/runs'), 'evalRuns-content');
    assert.equal(rootOf('/admin/eval/runs/142'), 'evalRun-content');
    assert.equal(rootOf('/admin/eval/runs/x'), undefined);
    assert.equal(rootOf('/admin/eval/cases'), 'eval-content');
    assert.equal(rootOf('/admin/eval/cases/7'), 'eval-content');
    // web_quvi 의 편집·새 Eval Case·업로드 화면은 앱에 없다 — 그 주소는 Eval Cases 가 받아 그 Eval Case·목록으로 옮긴다
    assert.equal(rootOf('/admin/eval/cases/7/edit'), 'eval-content');
    assert.equal(rootOf('/admin/eval/cases/new'), 'eval-content');
    assert.equal(rootOf('/admin/eval/cases/upload'), 'eval-content');
    assert.equal(rootOf('/admin/eval/cases/new/edit'), undefined);
});

// web_quvi ConsoleGate: Trace·Agent·Semantic Layer·Analysis Evidence·Eval·Version·Suggestions 는 System Admin·Universe Admin·Semantic Layer
// Editor(사다리 위의 Approver·Maintainer 포함)·Auditor 에게 열리고, Access Admin 에게는 닫혀 있다. MCP Event·Universe·MCP Server·
// MCP Gateway·Query Guard 는 System Admin·Universe Admin 에게만, DB Source·Pipelines 는 System Admin 에게만, License 는 API Key 처럼
// System Admin 에게만, Resources Version 은 System Admin·Universe Admin·Access Admin·Auditor 에게 열린다.
test('역할 하나만 가진 사람은 web_quvi 가 그 역할에 그리던 줄만 본다', () => {
    const context = ['Trace', 'Agent', 'Semantic Layer', 'Eval', 'Version', 'Suggestions'];
    assert.deepEqual(seenBy(['SYSTEM_ADMIN']), [...context, 'MCP Event', 'Universe', 'DB Source', 'MCP Server', 'MCP Gateway', 'License',
        'Query Guard', 'Pipelines', 'Resources Version']);
    assert.deepEqual(seenBy(['UNIVERSE_ADMIN']),
        [...context, 'MCP Event', 'Universe', 'MCP Server', 'MCP Gateway', 'Query Guard', 'Resources Version']);
    assert.deepEqual(seenBy(['AUDITOR']), [...context, 'Resources Version']);
    for (const role of ['SL_EDITOR', 'SL_APPROVER', 'SL_MAINTAINER']) {
        assert.deepEqual(seenBy([role]), context, role);
    }
    assert.deepEqual(seenBy(['ACCESS_ADMIN']), ['Resources Version']);
    assert.deepEqual(seenBy([]), []);
});

test('Context 아래의 선은 그 아래(Resources) 줄이 하나라도 설 때만 선다', () => {
    const shape = roles => {
        useRoles(roles);
        return visibleMenu(MENU, gate => holdsAny(GATES[gate])).map(e => e.divider ? 'divider' : e.group || e.label);
    };
    assert.deepEqual(shape(['UNIVERSE_ADMIN']), ['Trace', 'context', 'qufeed', 'divider', 'resources']);
    assert.deepEqual(shape(['AUDITOR']), ['Trace', 'context', 'divider', 'resources']);
    assert.deepEqual(shape(['ACCESS_ADMIN']), ['divider', 'resources']);
    assert.deepEqual(shape(['SL_EDITOR']), ['Trace', 'context']);
    const onlyBelow = [{ divider: true }, { group: 'resources', label: 'Resources', icon: '', rows: [{ gate: 'C', path: '/admin/c', label: 'C', icon: '' }] }];
    assert.deepEqual(visibleMenu(onlyBelow, () => true).map(e => e.divider ? 'divider' : e.group), ['divider', 'resources']);
    assert.deepEqual(visibleRows(onlyBelow, () => true).map(r => r.path), ['/admin/c']);
});

test('줄은 저마다 제 문으로 거른다 — 한 역할에만 열린 줄은 그 역할만 보고, 줄이 하나도 안 서는 묶음은 머리도 없다', () => {
    const menu = [
        { group: 'context', label: 'Context', icon: '', rows: [
            { gate: 'A', path: '/admin/a', label: 'A', icon: '' },
            { gate: 'B', path: '/admin/b', label: 'B', icon: '' }
        ] },
        { group: 'resources', label: 'Resources', icon: '', rows: [{ gate: 'C', path: '/admin/c', label: 'C', icon: '' }] },
        { gate: 'D', path: '/admin/d', label: 'D', icon: '' }
    ];
    const gates = { A: ['SYSTEM_ADMIN', 'AUDITOR'], B: ['SYSTEM_ADMIN'], C: ['SYSTEM_ADMIN'], D: ['AUDITOR'] };
    const shape = roles => {
        useRoles(roles);
        return visibleMenu(menu, g => holdsAny(gates[g])).map(e => e.rows ? e.label + ':' + e.rows.map(r => r.label).join(',') : e.label);
    };
    assert.deepEqual(shape(['AUDITOR']), ['Context:A', 'D']);
    assert.deepEqual(shape(['SYSTEM_ADMIN']), ['Context:A,B', 'Resources:C']);
    assert.deepEqual(shape(['ACCESS_ADMIN']), []);
});

test('Semantic Layer 사다리 — Maintainer 는 Approver·Editor 를, Approver 는 Editor 를 겸한다(web_quvi Roles.expand)', () => {
    assert.deepEqual(expand(['SL_MAINTAINER']).sort(), ['SL_APPROVER', 'SL_EDITOR', 'SL_MAINTAINER']);
    assert.deepEqual(expand(['SL_APPROVER', 'AUDITOR']).sort(), ['AUDITOR', 'SL_APPROVER', 'SL_EDITOR']);
    assert.deepEqual(expand(['SL_EDITOR']), ['SL_EDITOR']);
    assert.deepEqual(expand(['UNIVERSE_ADMIN']), ['UNIVERSE_ADMIN']);
});

test('호스트가 역할을 말하지 않으면 모르는 것이고, 아무 줄도 거르지 않는다', () => {
    useRoles(undefined);
    assert.equal(rolesKnown(), false);
    assert.deepEqual(seenBy(undefined), ['Trace', 'Agent', 'Semantic Layer', 'Eval', 'Version', 'Suggestions', 'MCP Event',
        'Universe', 'DB Source', 'MCP Server', 'MCP Gateway', 'License', 'Query Guard', 'Pipelines', 'Resources Version']);
    useRoles([]);
    assert.equal(rolesKnown(), true);
});

// web_quvi ConsoleGate UNIVERSE·UNIVERSE_LIFECYCLE·DB_SOURCE·RESOURCES_VERSION·RESOURCES_VERSION_RESTORE 의 줄 그대로 — 만들기·해체와
// 되돌리기는 주소가 없는 줄이라 화면 안의 손잡이만 가린다.
test('Universe·DB Source·Resources Version 의 문은 web_quvi ConsoleGate 의 그 줄이고, 화면이 그 주소에 있다', () => {
    assert.deepEqual(GATES.UNIVERSE, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN']);
    assert.deepEqual(GATES.UNIVERSE_LIFECYCLE, ['SYSTEM_ADMIN']);
    assert.deepEqual(GATES.DB_SOURCE, ['SYSTEM_ADMIN']);
    assert.deepEqual(GATES.RESOURCES_VERSION, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'ACCESS_ADMIN', 'AUDITOR']);
    assert.deepEqual(GATES.RESOURCES_VERSION_RESTORE, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'ACCESS_ADMIN']);
    const resources = BUNDLES.find(b => b.id === 'resources');
    assert.deepEqual(resources.screens.map(s => [s.root, s.gate]), [['universes-content', 'UNIVERSE'], ['db-sources-content', 'DB_SOURCE'],
        ['resources-versions-content', 'RESOURCES_VERSION']]);
    // 옛 /admin/api-keys 는 License 화면이 받는다(아래 License 의 test).
    for (const p of ['/admin/universes/1', '/admin/db-sources/3', '/admin/resources-versions/x']) {
        assert.equal(screens.some(x => x.match(p)), false, p);
    }
});

// web_quvi ConsoleGate: MCP_SERVER·MCP_GATEWAY 는 System Admin·Universe Admin, PIPELINE 은 System Admin 만. MCP Server 의 옛 주소
// /admin/mcp-servers/{id} 는 목록 화면이 받아 그 서버(#id)로 옮긴다.
test('MCP Server·MCP Gateway·Pipelines 의 문은 web_quvi ConsoleGate 의 그 줄이고, 화면이 그 뒤에 있다', () => {
    assert.deepEqual(GATES.MCP_SERVER, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN']);
    assert.deepEqual(GATES.MCP_GATEWAY, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN']);
    assert.deepEqual(GATES.PIPELINE, ['SYSTEM_ADMIN']);
    const rootOf = path => (screens.find(s => s.match(path)) || {}).root;
    assert.equal(rootOf('/admin/mcp-servers'), 'mcp-servers-content');
    assert.equal(rootOf('/admin/mcp-servers/7'), 'mcp-servers-content');
    assert.equal(rootOf('/admin/mcp-servers/7/x'), undefined);
    assert.equal(rootOf('/admin/mcp-gateway'), 'mcp-gateway-content');
    assert.equal(rootOf('/admin/pipelines'), 'pipelines-content');
});

// web_quvi ConsoleGate SUGGESTIONS: System Admin·Universe Admin·Semantic Layer Editor·Auditor. 반영·버림과 Gold SQL 실행 확인은 WORK
// (Auditor 빼고), 빈 큐 안내의 Prospector 켜짐은 PROSPECTOR_SUGGESTION(System Admin·Universe Admin) 뒤에 있다.
test('Suggestions 의 문은 web_quvi ConsoleGate SUGGESTIONS 이고, 판정 손잡이는 WORK, Prospector 켜짐은 PROSPECTOR_SUGGESTION 이다', () => {
    assert.deepEqual(GATES.SUGGESTIONS, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'SL_EDITOR', 'AUDITOR']);
    assert.deepEqual(GATES.WORK, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN', 'SL_EDITOR']);
    assert.deepEqual(GATES.PROSPECTOR_SUGGESTION, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN']);
    const bundle = BUNDLES.find(b => b.id === 'suggestions');
    assert.deepEqual(bundle.screens.map(s => [s.root, s.gate]), [['suggestions-content', 'SUGGESTIONS']]);
    assert.ok(bundle.screens[0].match('/admin/suggestions'));
    assert.equal(screens.some(x => x.match('/admin/suggestions/x')), false);
});

// web_quvi 는 Query Guard 를 끈 배포에서 줄을 감추고 그 주소에 꺼져 있다는 화면을 세운다(queryGuardEnabled · QueryGuardOffViewController).
// 앱은 그것을 줄의 조건(shownIf)으로 적는다 — 줄만 닫는 조건과 달리 그 화면도 닫고, 그 주소로 온 사람에게 꺼져 있다고 말한다.
test('Query Guard 의 줄은 배포가 켰을 때만 서고, 꺼졌으면 그 화면도 꺼짐 문장과 함께 닫힌다 — 묻는 것은 그 줄을 여는 역할일 때뿐이다', async () => {
    assert.equal(typeof MENU_CONDITIONS.queryGuardOn.check, 'function');
    assert.equal(MENU_CONDITIONS.queryGuardOn.closesScreen, 'error.featureOff.queryGuard');

    let asked = 0;
    const menu = [
        { gate: 'A', path: '/admin/a', label: 'A', icon: '', shownIf: 'featureOn' },
        { gate: 'B', path: '/admin/b', label: 'B', icon: '', shownIf: 'rowOnly' },
        { gate: 'C', path: '/admin/c', label: 'C', icon: '', shownIf: 'brokenRowOnly' }
    ];
    const conditions = {
        featureOn: { check: () => { asked++; return false; }, closesScreen: 'off.a' },
        rowOnly: () => { asked++; return false; },
        brokenRowOnly: () => { asked++; throw new Error('host refused'); }
    };
    const shown = await menuOpens(menu, () => true, conditions);
    assert.deepEqual(visibleRows(menu, shown).map(r => r.label), ['C']);
    assert.deepEqual([...shown.closed.entries()], [['A', 'off.a']]);
    assert.equal(shown('A'), false);
    assert.equal(shown('B'), true, 'a row-only condition leaves the screen to the roles');
    assert.equal(asked, 3);

    asked = 0;
    const roleClosed = await menuOpens(menu, gate => gate !== 'A', conditions);
    assert.equal(asked, 2, 'a row the person\'s roles do not open is not asked');
    assert.deepEqual([...roleClosed.closed.entries()], []);
    const on = await menuOpens(menu, () => true, { featureOn: { check: () => true, closesScreen: 'off.a' } });
    assert.deepEqual([...on.closed.entries()], []);
    assert.deepEqual(visibleRows(menu, on).map(r => r.label), ['A', 'B', 'C']);
});

// web_quvi ConsoleGate MCP_EVENT: System Admin·Universe Admin. 끈 배포(quvi.mcp-event.enabled=false)에는 줄도 라우트도 없다
// (mcpEventEnabled · McpEventViewController) — 앱은 그것을 줄의 조건(shownIf)으로 적고, Query Guard 처럼 그 화면도 닫는다.
test('MCP Event 의 문은 web_quvi ConsoleGate MCP_EVENT 이고, 화면은 그 뒤에 있으며, 꺼진 배포에서는 그 화면도 꺼짐 문장과 함께 닫힌다', () => {
    assert.deepEqual(GATES.MCP_EVENT, ['SYSTEM_ADMIN', 'UNIVERSE_ADMIN']);
    const bundle = BUNDLES.find(b => b.id === 'mcp-event');
    assert.deepEqual(bundle.screens.map(s => [s.root, s.gate]), [['mcp-events-content', 'MCP_EVENT']]);
    assert.ok(bundle.screens[0].match('/admin/mcp-events'));
    assert.equal(screens.some(x => x.match('/admin/mcp-events/x')), false);
    assert.equal(typeof MENU_CONDITIONS.mcpEventOn.check, 'function');
    assert.equal(MENU_CONDITIONS.mcpEventOn.closesScreen, 'error.featureOff.mcpEvent');
});

// web_quvi ConsoleGate API_KEY: System Admin. 그 화면은 옮기지 않고 그 자리에 License 를 읽기만 하는 화면이 선다(#10936) — 옛 주소
// /admin/api-keys 로 온 사람도 이 화면에 선다.
test('License 의 문은 web_quvi ConsoleGate API_KEY 와 같은 System Admin 이고, /admin/license 와 옛 /admin/api-keys 가 그 화면이다', () => {
    assert.deepEqual(GATES.LICENSE, ['SYSTEM_ADMIN']);
    const bundle = BUNDLES.find(b => b.id === 'license');
    assert.deepEqual(bundle.screens.map(s => [s.root, s.gate]), [['license-content', 'LICENSE']]);
    for (const p of ['/admin/license', '/admin/api-keys']) assert.ok(bundle.screens[0].match(p), p);
    for (const p of ['/admin/license/x', '/admin/api-keys/1']) assert.equal(screens.some(x => x.match(p)), false, p);
    // 그 읽기 ReadResources(area license)는 다른 묶음이 이미 든다 — 한 이름은 한 묶음에만 선다.
    assert.deepEqual(bundle.tools, {});
});
