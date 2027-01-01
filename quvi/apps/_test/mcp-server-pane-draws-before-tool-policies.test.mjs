// Purpose: incident — 2026-11-29 코드 리뷰(#8469): MCP Server 상세와 MCP Server Version 은 곧바로 왔는데 Tool Policy 목록이
// 늦게 오면 판 전체가 '불러오는 중…' 에 머물렀다 — tool 칸에만 쓰이는 목록이 이름·상태·server.json 칸까지 붙잡았다.
// 판은 상세를 받으면 먼저 서고, tool 칸만 읽는 중으로 남았다가 목록이 오면 채워진다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 상세는 ReadResources area mcpServers 의 행, Tool Policy 목록은 area
// mcpGatewayToolPolicies 다. 영역의 행에는 server.json 의 title 이 없어 판 머리는 설명으로 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage();

let answerPolicies;
const policies = new Promise(resolve => { answerPolicies = resolve; });
mcpServersTools({
    catalog: () => ({ approvalRequired: false, servers: [] }),
    detail: () => ({ id: '7', kind: 'mcpServer', name: 'com.example/weather', alias: 'weather', description: 'Weather', state: 'ACTIVE',
        enabled: true, authMode: 'NONE', serverJson: '{}', tools: { registered: 1 } }),
    policies: () => policies
});

const { mcpServerPane } = await import('../admin/operations/mcp-server-pane.js');
const pane = doc.getElementById('pane');
mcpServerPane({ linkBase: '/admin/mcp-gateway' }).render(7, pane);
await host.settle();

test('Tool Policy 목록이 오기 전에 판이 서고, tool 칸만 읽는 중으로 남는다', () => {
    assert.ok(pane.querySelector('.mcp-pane'), 'the pane is drawn without waiting for the Tool Policy list');
    assert.ok(pane.innerHTML.includes('Weather'));
    assert.ok(pane.querySelector('[data-mcp-enabled]'), 'the state switch is drawn');
    const empty = pane.querySelector('[data-mcp-tools-empty]');
    assert.equal(empty.hidden, false);
    assert.equal(empty.textContent, 'common.loading');
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '—');
});

test('Tool Policy 목록이 오면 tool 칸만 채운다', async () => {
    answerPolicies({ defaultAllow: true, tools: [
        { id: 'weather__forecast_get', source: 'weather', known: true, operation: false, policy: null, exposable: false }
    ] });
    await host.settle();
    assert.ok(pane.querySelector('[data-mcp-tools]').innerHTML.includes('weather__forecast_get'));
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '1');
    assert.equal(pane.querySelector('[data-mcp-tools-empty]').hidden, true);
});
