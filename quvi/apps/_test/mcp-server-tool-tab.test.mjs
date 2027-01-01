// Purpose: invariant — MCP Server 판의 tool 칸은 Tool Policy 목록 중 출처가 그 서버의 Alias 인 줄만 그리고, Tool Policy 를
// 못 읽으면 "기본값 — 모두" 를 지어 그리지 않고 읽기 실패로 그린다(못 읽은 보안 설정을 사실처럼 읽게 하지 않는다).
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 상세는 ReadResources area mcpServers 의 행, Tool Policy 목록은 area
// mcpGatewayToolPolicies(줄의 id 가 tool 이름)이고, [tool 다시 찾기] 는 EditResources op run 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, refuse, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage();
globalThis.console = { ...console, error() {} };

let policyFails = true;
let policyAsks = 0;
mcpServersTools({
    catalog: () => ({ approvalRequired: false, servers: [] }),
    detail: () => ({ id: '7', kind: 'mcpServer', name: 'com.example/weather', alias: 'weather', state: 'ACTIVE', enabled: true,
        authMode: 'NONE', serverJson: '{}', tools: { registered: 2 } }),
    policies: () => {
        policyAsks++;
        if (policyFails) throw refuse('503');
        return { defaultAllow: true, tools: [
            { id: 'weather__forecast_get', source: 'weather', known: true, operation: false, policy: null, exposable: false },
            { id: 'weather__station_register', source: 'weather', known: true, operation: true,
              policy: { roles: ['SYSTEM_ADMIN'] }, exposable: false },
            { id: 'other__forecast_get', source: 'other', known: true, operation: false, policy: null, exposable: false },
            { id: 'AskData', source: null, known: true, operation: false, policy: null, exposable: false }
        ] };
    },
    ops: { run: (values, id) => ({ id, alias: 'weather', refreshed: true, tools: { registered: 2 } }) }
});

const { mcpServerPane } = await import('../admin/operations/mcp-server-pane.js');
const pane = doc.getElementById('pane');
await mcpServerPane({ linkBase: '/admin/mcp-gateway' }).render(7, pane);
await host.settle();

test('Tool Policy 를 못 읽으면 기본값을 지어 그리지 않고 읽기 실패를 그린다', () => {
    assert.equal(pane.querySelector('[data-mcp-tools]').innerHTML.trim(), '');
    assert.ok(!pane.querySelector('[data-mcp-tools]').innerHTML.includes('resources.gateway.who.defaultAll'));
    const empty = pane.querySelector('[data-mcp-tools-empty]');
    assert.equal(empty.hidden, false);
    assert.equal(empty.textContent, 'common.loadFailed');
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '—');
});

test('[tool 다시 찾기] 뒤에는 이 서버의 tool 만, 각각 부를 수 있는 사람과 함께 그린다', async () => {
    policyFails = false;
    await doc.dispatch('click', pane.querySelector('[data-mcp-act="refresh"]'));
    await host.settle();
    assert.deepEqual(host.calls.filter(c => c.name === 'EditResources').at(-1).arguments, { area: 'mcpServers', op: 'run', id: '7' });
    const body = pane.querySelector('[data-mcp-tools]').innerHTML;
    assert.ok(body.includes('weather__forecast_get'));
    assert.ok(body.includes('weather__station_register'));
    assert.ok(!body.includes('other__forecast_get'), "another server's tool is not this server's");
    assert.ok(!body.includes('AskData'), "quvi's own tool is not this server's");
    assert.ok(body.includes('resources.gateway.who.defaultAll'), 'a tool without a Tool Policy follows the default');
    assert.ok(body.includes('pill--red'), 'a Tool Policy draws its roles');
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '2');
    assert.equal(pane.querySelector('[data-mcp-tools-empty]').hidden, true);
    assert.equal(pane.querySelector('[data-mcp-policy]').getAttribute('href'), '/admin/mcp-gateway#policy?source=weather');
    assert.ok(policyAsks > 1);
});
