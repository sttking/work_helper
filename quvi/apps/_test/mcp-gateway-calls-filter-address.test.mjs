// Purpose: invariant — MCP Gateway 호출 기록의 조건(기간·Actor·tool·결과)은 주소에 살고 Audit Log 와 같은 조건으로 실린다.
// tool 이름은 한 일(`tool.<이름>`)의 앞부분이고, 비운 조건과 첫 page 는 주소에 적히지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 주소는 브라우저 주소 대신 frame-history 의 것이고, 호출 기록은 fetch 대신 호스트의
// 도구(ReadAuditLog — 도구 호출의 줄은 읽기 줄이라 view all, tool 이름은 actionPrefix)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, lastHash, host } from './mcp-gateway-page.mjs';

const callArgs = [];
gatewayTools({
    areas: { mcpGatewayToolPolicies: () => ({ defaultAllow: true, tools: [] }) },
    auditLog: args => {
        callArgs.push(args);
        return { lines: [], totalElements: 0, totalPages: 0 };
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#calls?actor=user1&tool=AskData&allowed=false&from=2026-11-01&to=2026-11-20');
McpGateway.open();
await host.settle();

const val = id => doc.getElementById(id).value;

test('주소의 조건이 칸에 서고 같은 조건이 Audit Log 조회에 실린다', () => {
    assert.equal(val('gwActor'), 'user1');
    assert.equal(val('gwCallTool'), 'AskData');
    assert.equal(val('gwAllowed'), 'false');
    assert.equal(val('gwFrom'), '2026-11-01');
    assert.equal(val('gwTo'), '2026-11-20');
    const a = callArgs[callArgs.length - 1];
    assert.equal(a.view, 'all', 'a tool call is a READ line, which the default view leaves out');
    assert.equal(a.actionPrefix, 'tool.AskData');
    assert.equal(a.actor, 'user1');
    assert.strictEqual(a.allowed, false);
    assert.equal(a.from, '2026-11-01');
    assert.equal(a.to, '2026-11-20');
    assert.equal(a.page, 0);
    assert.equal(lastHash(), '#calls?actor=user1&tool=AskData&allowed=false&from=2026-11-01&to=2026-11-20');
});

test('조건을 비우면 주소와 조회에서 빠지고 tool 호출만 남긴다', async () => {
    for (const id of ['gwActor', 'gwCallTool', 'gwFrom', 'gwTo']) doc.getElementById(id).value = '';
    doc.getElementById('gwAllowed').value = '';
    await doc.dispatch('change', doc.getElementById('gwAllowed'));
    await host.settle();
    const a = callArgs[callArgs.length - 1];
    assert.equal(a.actionPrefix, 'tool.');
    for (const name of ['actor', 'allowed', 'from', 'to']) assert.equal(name in a, false, name);
    assert.equal(lastHash(), '#calls');
});

test('막힌 호출만 고르면 바로 다시 읽고 주소에 남는다', async () => {
    doc.getElementById('gwAllowed').value = 'false';
    await doc.dispatch('change', doc.getElementById('gwAllowed'));
    await host.settle();
    assert.strictEqual(callArgs[callArgs.length - 1].allowed, false);
    assert.equal(lastHash(), '#calls?allowed=false');
});
