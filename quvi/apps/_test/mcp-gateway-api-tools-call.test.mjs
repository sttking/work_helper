// Purpose: boundary — MCP Gateway 화면이 web_quvi `/api/admin` 주소로 부르던 읽기·쓰기가 앱에서 어느 operator tool 에 어떤 인자로 가고,
// 그 답이 web_quvi REST 의 data 모양으로 돌아오는가(core/mcp-gateway-api.js) — 호출 기록은 ReadAuditLog(actionPrefix·view all, 접힌
// 줄은 낱낱으로), 신원 연결은 ReadResources area mcpServers, Guardrail 시험은 EditResources area mcpGuardrail op test. 도구의 거절과
// 사람이 물린 카드는 그 말로 reject 하고, 답하는 도구가 없는 주소(로그인(OIDC) 카드·Probe Template 의 글)는 도구를 부르지 않고
// 거절하며 화면은 그 자리를 읽지 못한다고 그린다 — 빈 칸으로 그리면 설정이 없는 것으로 읽힌다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, refuse, host } from './mcp-gateway-page.mjs';

const POLICY = { roles: ['UNIVERSE_ADMIN'], universeIds: [1], users: [], denyMessage: null, hidden: false, keepOnShow: false };
const POLICY_ROWS = [
    { id: 'AskData', source: null, known: true, operation: false, exposable: false, unwired: false, policy: POLICY },
    { id: 'srv__search', source: 'srv', known: true, operation: false, exposable: false, unwired: false, policy: null },
    { id: 'gone__x', source: 'srv', known: false, operation: false, exposable: false, unwired: false, policy: null }
];
const GUARDRAIL = {
    deployment: { mode: 'MONITOR', editable: true, rules: [{ id: 'deployment:r1', direction: 'INBOUND', detector: 'PII', action: 'FLAG',
        enabled: true, tools: [], fields: [], limit: null, windowSeconds: null, patterns: [], label: null, kinds: ['RRN'],
        detections: 3, falsePositives: 1 }] },
    universe: { universeName: 'Acme', mode: 'ENFORCE', editable: true, rules: [] },
    alwaysOn: [{ id: 'read-only-sql' }],
    countDays: 7
};
const TEMPLATES = {
    counts: { NONE: 1, PII: 2 }, fills: 4,
    'Probe Templates': [
        { id: 't1', source: 'PRODUCT', labels: [], placeholders: [], createdBy: null },
        { id: 't2', source: 'PRODUCT', labels: ['PII'], placeholders: ['rrn'], createdBy: null },
        { id: 't3', source: 'DEPLOYMENT', labels: ['PII', 'INJECTION'], placeholders: ['phone'], createdBy: 'user1' }
    ]
};
const edits = [];
const record = (area, op, result) => (values, id) => { edits.push({ area, op, id, values }); return typeof result === 'function' ? result() : result; };
let policiesRefused = false;
const SERVERS = {
    approvalRequired: false,
    servers: [
        { id: '9', kind: 'webhook', alias: 'routine', enabled: true },
        { id: '5', kind: 'mcpServer', alias: 'docs', authMode: 'OAUTH', enabled: true, oauthIssuer: 'https://idp.example.com', grantCount: 3 },
        { id: '2', kind: 'mcpServer', alias: 'wiki', authMode: 'NONE', enabled: false }
    ]
};
const auditArgs = [];
const AUDIT = {
    totalElements: 4, totalPages: 1,
    lines: [
        { auditLogId: 4, loggedAt: '2026-12-01T10:03:00', actor: 'user1', action: 'tool.AskData', actionKind: 'READ', allowed: true,
            requestSummary: 'q=c', count: 3, firstAt: '2026-12-01T10:01:00', lastAt: '2026-12-01T10:03:00',
            repeats: [{ auditLogId: 3, loggedAt: '2026-12-01T10:02:00', requestSummary: 'q=b' },
                { auditLogId: 2, loggedAt: '2026-12-01T10:01:00', requestSummary: 'q=a' }] },
        { auditLogId: 1, loggedAt: '2026-12-01T09:00:00', actor: 'user2', action: 'tool.ExecuteSql', actionKind: 'READ', allowed: false,
            reason: 'blocked by policy' }
    ]
};
const sentences = [];

gatewayTools({
    universeId: 7,
    areas: {
        mcpGatewayToolPolicies: () => {
            if (policiesRefused) throw refuse('mcpGatewayToolPolicies is read by the people who open the MCP Gateway screen');
            return { defaultAllow: true, tools: POLICY_ROWS };
        },
        mcpGuardrail: () => GUARDRAIL,
        mcpServers: () => SERVERS,
        linearProbes: () => ({ probes: [{ model: 'm1', runId: 3 }], runs: [{ id: 3, modelName: 'm1', status: 'DONE' }], trainingSet: {} }),
        linearProbeTemplates: () => TEMPLATES
    },
    views: {
        'mcpGuardrailEvents.events': f => ({ totalElements: 120, page: f.page, size: f.size, rows: [{ id: 5, ruleId: 'r1' }], nextPage: 2 })
    },
    universes: () => [{ universeId: 1, name: 'Acme' }],
    auditLog: args => { auditArgs.push(args); return AUDIT; },
    edits: {
        mcpGatewayToolPolicies: {
            set: record('mcpGatewayToolPolicies', 'set', { defaultAllow: false }),
            update: record('mcpGatewayToolPolicies', 'update', POLICY_ROWS[0]),
            delete: record('mcpGatewayToolPolicies', 'delete', null)
        },
        mcpGuardrail: {
            set: record('mcpGuardrail', 'set', GUARDRAIL),
            add: record('mcpGuardrail', 'add', GUARDRAIL),
            update: record('mcpGuardrail', 'update', GUARDRAIL),
            delete: record('mcpGuardrail', 'delete', GUARDRAIL),
            test: values => { sentences.push(values); return { verdict: 'MASK', effective: 'PASS', passed: 'x', rules: [] }; }
        },
        mcpGuardrailEvents: { update: record('mcpGuardrailEvents', 'update', { id: 5, falsePositive: true }) },
        linearProbes: {
            run: record('linearProbes', 'run', { id: 4, status: 'RUNNING' }),
            approve: record('linearProbes', 'approve', { model: 'm1', runId: 3 }),
            delete: record('linearProbes', 'delete', [])
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
const { apiGet, apiPost, answers } = await import('../admin/core/mcp-gateway-api.js');

const callsOf = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const lastCall = name => callsOf(name).slice(-1)[0];

test('Tool Policy 는 ReadResources area mcpGatewayToolPolicies 로 읽고 줄의 id 를 name 으로 돌려준다 — source 는 그 서버가 등록한 줄만', async () => {
    const all = await apiGet('/mcp-gateway/tool-policies');
    assert.deepEqual(lastCall('ReadResources'), { area: 'mcpGatewayToolPolicies' });
    assert.equal(all.defaultAllow, true);
    assert.deepEqual(all.tools.map(t => t.name), ['AskData', 'srv__search', 'gone__x']);
    assert.equal(all.tools[0].id, undefined);
    assert.deepEqual(all.tools[0].policy, POLICY);

    const one = await apiGet('/mcp-gateway/tool-policies?source=srv');
    assert.deepEqual(one.tools.map(t => t.name), ['srv__search'], 'a name left only by a policy is not that server\'s row');
});

test('Universe 목록은 ReadUniverses view universes 다', async () => {
    assert.deepEqual(await apiGet('/universes'), [{ universeId: 1, name: 'Acme' }]);
    assert.deepEqual(lastCall('ReadUniverses'), { view: 'universes' });
});

test('Tool Policy 쓰기는 EditResources 의 set·update·delete 이고, 답은 다시 읽은 목록 전체다 — keepOnShow 는 싣지 않는다', async () => {
    edits.length = 0;
    const afterDefault = await apiPost('/mcp-gateway/tool-policies/default', { defaultAllow: false });
    assert.deepEqual(edits[0], { area: 'mcpGatewayToolPolicies', op: 'set', id: undefined, values: { defaultAllow: false } });
    assert.equal(afterDefault.tools.length, 3, 'the whole list, as web_quvi\'s REST answered');

    await apiPost('/mcp-gateway/tool-policies/' + encodeURIComponent('quvi-data:AskData'),
        { roles: ['AUDITOR'], universeIds: [2], users: ['user1'], denyMessage: 'no', hidden: true, keepOnShow: true });
    assert.deepEqual(lastCall('EditResources'), { area: 'mcpGatewayToolPolicies', op: 'update', id: 'quvi-data:AskData',
        values: { roles: ['AUDITOR'], universeIds: [2], users: ['user1'], denyMessage: 'no', hidden: true } });

    await apiPost('/mcp-gateway/tool-policies/AskData/delete', {});
    assert.deepEqual(lastCall('EditResources'), { area: 'mcpGatewayToolPolicies', op: 'delete', id: 'AskData' });
});

test('Guardrail 은 ReadResources area mcpGuardrail 로 읽고 web_quvi 의 층 모양으로 돌려준다 — 선 Universe 의 번호는 ReadVersions main 의 것', async () => {
    const o = await apiGet('/mcp-gateway/guardrail');
    assert.deepEqual(lastCall('ReadResources'), { area: 'mcpGuardrail' });
    assert.deepEqual(o.deployment, { universeId: null, universeName: null, mode: 'MONITOR', editable: true, rules: [{
        id: 'r1', detections: 3, falsePositives: 1,
        rule: { direction: 'INBOUND', detector: 'PII', action: 'FLAG', enabled: true, tools: [], fields: [], limit: null,
            windowSeconds: null, patterns: [], label: null, kinds: ['RRN'] } }] });
    assert.deepEqual(o.universe, { universeId: 7, universeName: 'Acme', mode: 'ENFORCE', editable: true, rules: [] });
    assert.deepEqual(o.alwaysOn, [{ id: 'read-only-sql' }]);
    assert.equal(o.countDays, 7);
});

test('Guardrail 쓰기 — 모드·첫 규칙은 층을 values 에, 있는 규칙은 `<층>:<id>` 로, 없는 규칙은 add 로', async () => {
    edits.length = 0;
    const after = await apiPost('/mcp-gateway/guardrail/mode?layer=universe', { mode: 'ENFORCE' });
    assert.equal(after.universe.universeId, 7, 'the answer is the overview again');
    await apiPost('/mcp-gateway/guardrail/starter-rules?layer=deployment', {});
    const rule = { direction: 'OUTBOUND', detector: 'SIZE', action: 'BLOCK', enabled: true, tools: ['AskData'], fields: [], limit: 4000,
        windowSeconds: null, patterns: [], label: null, kinds: [] };
    await apiPost('/mcp-gateway/guardrail/rules/r1?layer=deployment', rule);
    await apiPost('/mcp-gateway/guardrail/rules/r2?layer=universe', rule);
    await apiPost('/mcp-gateway/guardrail/rules/r1/delete?layer=deployment', {});
    assert.deepEqual(edits.map(e => [e.op, e.id, e.values]), [
        ['set', undefined, { layer: 'universe', mode: 'ENFORCE' }],
        ['add', undefined, { layer: 'deployment', starterRules: true }],
        ['update', 'deployment:r1', rule],
        ['add', undefined, { layer: 'universe', ruleId: 'r2', ...rule }],
        ['delete', 'deployment:r1', undefined]
    ]);
});

test('이벤트는 area mcpGuardrailEvents view events — 규칙은 `<층>:<id>` 하나로, page 수는 건수에서 센다', async () => {
    const page = await apiGet('/mcp-gateway/guardrail/events?page=1&size=50&layer=universe&ruleId=r1');
    assert.deepEqual(lastCall('ReadResources'), { area: 'mcpGuardrailEvents', view: 'events', filters: { page: 1, size: 50, rule: 'universe:r1' } });
    assert.deepEqual(page, { rows: [{ id: 5, ruleId: 'r1' }], totalElements: 120, totalPages: 3 });
    await apiGet('/mcp-gateway/guardrail/events?page=0&size=50');
    assert.deepEqual(lastCall('ReadResources').filters, { page: 0, size: 50 });

    await apiPost('/mcp-gateway/guardrail/events/5/false-positive', { falsePositive: true });
    assert.deepEqual(lastCall('EditResources'), { area: 'mcpGuardrailEvents', op: 'update', id: '5', values: { falsePositive: true } });
});

test('Linear Probe 는 area linearProbes(읽기·run·approve·delete), Training Set 은 area linearProbeTemplates 를 거르고 자른 것이다', async () => {
    assert.deepEqual(await apiGet('/mcp-gateway/guardrail/linear-probes'), [{ model: 'm1', runId: 3 }]);
    assert.deepEqual(lastCall('ReadResources'), { area: 'linearProbes' });
    assert.deepEqual(await apiGet('/mcp-gateway/guardrail/linear-probe/runs'), [{ id: 3, modelName: 'm1', status: 'DONE' }]);

    edits.length = 0;
    await apiPost('/mcp-gateway/guardrail/linear-probe/runs', { node: 'SQL_AGENT' });
    assert.deepEqual((await apiPost('/mcp-gateway/guardrail/linear-probe/runs/3/apply', {})).model, 'm1');
    await apiPost('/mcp-gateway/guardrail/linear-probes/delete?model=' + encodeURIComponent('m 1'), {});
    assert.deepEqual(edits.map(e => [e.area, e.op, e.id, e.values]), [
        ['linearProbes', 'run', undefined, { node: 'SQL_AGENT' }],
        ['linearProbes', 'approve', '3', undefined],
        ['linearProbes', 'delete', 'm 1', undefined]
    ]);

    const pii = await apiGet('/mcp-gateway/guardrail/linear-probe/examples?page=0&size=1&label=PII');
    assert.deepEqual(lastCall('ReadResources'), { area: 'linearProbeTemplates' });
    assert.equal(pii.total, 2);
    assert.deepEqual(pii.items.map(t => t.id), ['t2']);
    assert.equal(pii.items[0].preview, '', 'the area never carries a Probe Template\'s text');
    assert.deepEqual(pii.counts, TEMPLATES.counts);
    assert.equal(pii.fills, 4);
    const none = await apiGet('/mcp-gateway/guardrail/linear-probe/examples?page=0&size=50&label=NONE');
    assert.deepEqual(none.items.map(t => t.id), ['t1']);
});

test('도구의 거절과 사람이 물린 카드는 그 말로 reject 한다', async () => {
    policiesRefused = true;
    await assert.rejects(apiGet('/mcp-gateway/tool-policies'), /read by the people who open the MCP Gateway screen/);
    policiesRefused = false;

    const kept = host.tools.EditResources;
    host.tools.EditResources = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Nothing was written.' } });
    await assert.rejects(apiPost('/mcp-gateway/tool-policies/default', { defaultAllow: true }), /Nothing was written\./);
    host.tools.EditResources = kept;
});

test('호출 기록은 ReadAuditLog — tool 이름은 actionPrefix, view all, 접힌 줄은 낱낱의 줄로 펼쳐 web_quvi 의 표 모양으로', async () => {
    const page = await apiGet('/audit-log?actionPrefix=tool.AskData&actor=user1&allowed=false&from=2026-12-01&to=2026-12-02&page=2&size=50');
    assert.deepEqual(auditArgs[auditArgs.length - 1], { view: 'all', actionPrefix: 'tool.AskData', page: 2, limit: 50, actor: 'user1',
        allowed: false, from: '2026-12-01', to: '2026-12-02' });
    assert.equal(page.totalElements, 4);
    assert.equal(page.totalPages, 1);
    assert.deepEqual(page.rows.map(r => [r.loggedAt, r.actor, r.action, r.allowed, r.reason, r.requestSummary]), [
        ['2026-12-01T10:03:00', 'user1', 'tool.AskData', true, null, 'q=c'],
        ['2026-12-01T10:02:00', 'user1', 'tool.AskData', true, null, 'q=b'],
        ['2026-12-01T10:01:00', 'user1', 'tool.AskData', true, null, 'q=a'],
        ['2026-12-01T09:00:00', 'user2', 'tool.ExecuteSql', false, 'blocked by policy', null]],
        'four lines as the table counts them, newest first, each repeat carrying the folded line\'s actor, action and result');

    await apiGet('/audit-log?size=500');
    assert.deepEqual(auditArgs[auditArgs.length - 1], { view: 'all', actionPrefix: 'tool.', page: 0, limit: 200 },
        'no condition is sent as an empty one, and the page is cut to what the tool takes');
});

test('신원 연결의 서버 표는 ReadResources area mcpServers — Webhook 은 빼고, id 순으로, OAuth 서버의 사용자 수와 함께', async () => {
    const list = await apiGet('/mcp-gateway/identity');
    assert.deepEqual(lastCall('ReadResources'), { area: 'mcpServers' });
    assert.deepEqual(list, [
        { id: 2, alias: 'wiki', authMode: 'NONE', enabled: false, oauthIssuer: null, grantCount: 0 },
        { id: 5, alias: 'docs', authMode: 'OAUTH', enabled: true, oauthIssuer: 'https://idp.example.com', grantCount: 3 }]);
});

test('Guardrail 시험은 area mcpGuardrail 의 op test — 카드 없이, 문장은 testSentence 로, 빈 tool·칸은 싣지 않고, 결과는 그대로', async () => {
    const result = await apiPost('/mcp-gateway/guardrail/test', { direction: 'OUTBOUND', tool: '', field: 'rows', text: 'call 010-1234-5678' });
    assert.deepEqual(lastCall('EditResources'), { area: 'mcpGuardrail', op: 'test', test: 'sentence',
        values: { direction: 'OUTBOUND', testSentence: 'call 010-1234-5678', field: 'rows' } });
    assert.deepEqual(result, { verdict: 'MASK', effective: 'PASS', passed: 'x', rules: [] });
    assert.deepEqual(sentences, [{ direction: 'OUTBOUND', testSentence: 'call 010-1234-5678', field: 'rows' }]);
});

test('답하는 도구가 없는 읽기는 도구를 부르지 않고 거절하고, 로그인(OIDC) 카드만 그 자리를 읽지 못한다고 그린다', async () => {
    for (const path of ['/mcp-gateway/login', '/mcp-gateway/guardrail/linear-probe/examples/t1']) {
        assert.equal(answers(path), false, path);
    }
    for (const path of ['/audit-log', '/mcp-gateway/identity', '/mcp-gateway/guardrail/test', '/mcp-gateway/tool-policies?source=srv']) {
        assert.equal(answers(path), true, path);
    }
    const before = host.calls.length;
    await assert.rejects(apiGet('/mcp-gateway/login'), /^Error: resources\.gateway\.noTool$/);
    assert.equal(host.calls.length, before, 'no tool was called');

    McpGateway.open();
    await host.settle();
    await doc.dispatch('click', doc.querySelector('[data-tab="calls"]'));
    await host.settle();
    assert.equal(doc.getElementById('gwCallTotal').textContent, '4');
    assert.equal(doc.getElementById('gwCalls').querySelectorAll('tr').length, 4);
    assert.equal(doc.getElementById('gwCallsEmpty').hidden, true);

    await doc.dispatch('click', doc.querySelector('[data-tab="identity"]'));
    await host.settle();
    assert.equal(doc.getElementById('gwLogin').textContent, 'common.loadFailed: resources.gateway.noTool');
    assert.equal(doc.getElementById('gwServers').querySelectorAll('tr').length, 2);
    assert.equal(doc.getElementById('gwServersEmpty').hidden, true);
    assert.ok(doc.getElementById('gwServers').textContent.includes('3'), 'the OAuth server\'s connected people');
});
