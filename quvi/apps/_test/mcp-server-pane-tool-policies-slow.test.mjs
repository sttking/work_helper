// Purpose: incident — 2026-12-01 코드 리뷰(#8591, UX-1130-69): MCP Server 상세의 tool 칸이 Tool Policy 목록을 기다리며 25초 넘게
// '불러오는 중…' 에 남았다 — 응답 상한(분 단위)까지 돌아 기다릴지 떠날지 알 수 없었다.
// 일정 시간이 지나면 '아직 받지 못함' 과 [다시 시도] 로 바뀌고, 다시 물은 답이 오면 tool 칸을 채운다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 상세는 ReadResources area mcpServers 의 행, Tool Policy 목록은 area
// mcpGatewayToolPolicies 다. 판의 시계만 멈춘다(호스트와의 말은 port 로 오간다).
import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage();

// 첫 물음은 끝내 답하지 않는다. 다시 물은 것은 곧바로 답한다.
let policyAsks = 0;
mcpServersTools({
    catalog: () => ({ approvalRequired: false, servers: [] }),
    detail: () => ({ id: '7', kind: 'mcpServer', name: 'com.example/weather', alias: 'weather', description: 'Weather', state: 'ACTIVE',
        enabled: true, authMode: 'NONE', serverJson: '{}', tools: { registered: 1 } }),
    policies: () => {
        policyAsks++;
        if (policyAsks === 1) return new Promise(() => {});
        return { defaultAllow: true, tools: [
            { id: 'weather__forecast_get', source: 'weather', known: true, operation: false, policy: null, exposable: false }
        ] };
    }
});

mock.timers.enable({ apis: ['setTimeout'] });
const settle = async () => {
    for (let i = 0; i < 40; i++) await new Promise(r => setImmediate(r));
};

const { mcpServerPane } = await import('../admin/operations/mcp-server-pane.js');
const pane = doc.getElementById('pane');
mcpServerPane({ linkBase: '/admin/mcp-gateway' }).render(7, pane);
await settle();

test('Tool Policy 목록이 오지 않는 동안 처음에는 tool 칸이 읽는 중이다', () => {
    assert.equal(pane.querySelector('[data-mcp-tools-empty]').textContent, 'common.loading');
    assert.equal(pane.querySelector('[data-mcp-tools-retry]'), null);
});

test('일정 시간이 지나도 오지 않으면 읽는 중 대신 아직 받지 못함과 [다시 시도] 가 선다', () => {
    mock.timers.tick(60_000);
    const empty = pane.querySelector('[data-mcp-tools-empty]');
    assert.equal(empty.hidden, false);
    assert.ok(empty.textContent.includes('resources.mcp.tools.slow'));
    assert.ok(!empty.textContent.includes('common.loading'));
    assert.ok(pane.querySelector('[data-mcp-tools-retry]'), 'the retry button is drawn');
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '—');
});

test('[다시 시도] 를 누르면 다시 묻고, 답이 오면 tool 칸을 채운다', async () => {
    pane.querySelector('[data-mcp-tools-retry]').click();
    await settle();
    assert.equal(policyAsks, 2);
    assert.ok(pane.querySelector('[data-mcp-tools]').innerHTML.includes('weather__forecast_get'));
    assert.equal(pane.querySelector('[data-mcp-tool-count]').textContent, '1');
    assert.equal(pane.querySelector('[data-mcp-tools-empty]').hidden, true);
    mock.timers.reset();
});
