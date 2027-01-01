// Purpose: incident — 2026-12-03 코드 리뷰(#8895): 다른 MCP Server 를 누르면 탭은 새 서버인데 응답이 올 때까지 판에 앞 서버의
// 켬 스위치·[시험 발송] 이 남아, 그 사이 누르면 앞 화면을 보고 새 서버를 켜고 껐다. 처음 열 때는 '고르세요' 가 남았다.
// 서버를 바꾸면 응답 전까지 판은 불러오는 중이고, 같은 서버를 다시 읽을 때는 내용을 지우지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 상세는 REST 대신 ReadResources area mcpServers 의 행이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage('<div id="pane"><div class="empty-state">resources.mcp.pick</div></div>');

const webhook = (id, name) => ({ id: String(id), kind: 'webhook', name, alias: name.toLowerCase(), state: 'ACTIVE', enabled: id === 1,
    url: 'https://hooks.example.com/' + id, headers: [], bodyTemplate: '{}', secretHeadersStored: [] });

// 서버마다 상세 응답을 손으로 놓는다 — 놓기 전까지는 오지 않는다.
const held = new Map();
function hold(id) {
    let answer;
    held.set(String(id), new Promise(resolve => { answer = resolve; }));
    return () => answer({ ...webhook(id, id === 1 ? 'Alerts' : 'Billing'), usages: [] });
}
mcpServersTools({ catalog: () => ({ approvalRequired: false, servers: [] }), detail: id => held.get(String(id)) });

const { mcpServerPane } = await import('../admin/operations/mcp-server-pane.js');
const pane = doc.getElementById('pane');
const settle = () => host.settle();
const view = mcpServerPane({ linkBase: '/admin/mcp-gateway' });

test('처음 서버를 열면 응답 전까지 고르라는 문장 대신 불러오는 중이 선다', async () => {
    const answer = hold(1);
    const drawn = view.render(1, pane);
    await settle();
    assert.ok(!pane.innerHTML.includes('resources.mcp.pick'), 'the "pick a server" line is gone once a server is picked');
    assert.ok(pane.querySelector('.loading-status'));
    answer();
    await drawn;
    assert.ok(pane.innerHTML.includes('https://hooks.example.com/1'));
    assert.ok(pane.querySelector('[data-mcp-enabled]'));
});

test('다른 서버를 누르면 응답 전까지 앞 서버의 스위치·단추·URL 을 걷는다', async () => {
    const answer = hold(2);
    const drawn = view.render(2, pane);
    await settle();
    assert.equal(pane.querySelector('[data-mcp-enabled]'), null, 'the previous server\'s switch is not left to press');
    assert.equal(pane.querySelector('[data-mcp-act]'), null, 'the previous server\'s buttons are not left to press');
    assert.ok(!pane.innerHTML.includes('https://hooks.example.com/1'));
    assert.ok(pane.querySelector('.loading-status'));
    answer();
    await drawn;
    assert.ok(pane.innerHTML.includes('https://hooks.example.com/2'));
    assert.equal(pane.querySelector('[data-mcp-enabled]').checked, false);
});

test('같은 서버를 다시 읽을 때는 응답 전에도 내용을 지우지 않는다', async () => {
    const answer = hold(2);
    const drawn = view.reload();
    await settle();
    assert.ok(pane.innerHTML.includes('https://hooks.example.com/2'));
    assert.equal(pane.querySelector('.loading-status'), null);
    answer();
    await drawn;
    assert.ok(pane.innerHTML.includes('https://hooks.example.com/2'));
});
