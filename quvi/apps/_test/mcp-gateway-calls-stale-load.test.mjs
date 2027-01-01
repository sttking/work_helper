// Purpose: incident — 2026-11-03 코드 리뷰(#2758): MCP Gateway 호출 기록에서 Next 를 연타하면 늦게 온 앞 page 의 응답이 표를
// 덮어, 주소와 page 표시는 뒤 page 인데 줄은 앞 page 의 것이었다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 호출 기록은 fetch 대신 호스트의 도구(ReadAuditLog)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, host } from './mcp-gateway-page.mjs';

/** 테스트가 푸는 호출 기록 읽기들 — 물은 page 와 함께 쌓인다. */
const pending = [];
gatewayTools({
    areas: { mcpGatewayToolPolicies: () => ({ defaultAllow: true, tools: [] }) },
    auditLog: args => new Promise(resolve => pending.push({ page: String(args.page), resolve }))
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#calls');
McpGateway.open();
await host.settle();

const pageOf = (...actors) => ({
    lines: actors.map(actor => ({ loggedAt: '2026-11-03T10:00:00', actor, action: 'tool.AskData', allowed: true })),
    totalElements: 150, totalPages: 3
});
const shownActors = () => doc.getElementById('gwCalls').querySelectorAll('tr').map(tr => tr.querySelectorAll('td')[1].textContent);

test('Next 를 연타하면 늦게 온 앞 page 의 응답은 지금 page 의 줄을 덮지 않는다', async () => {
    pending.splice(0).forEach(p => p.resolve(pageOf('user0')));
    await host.settle();

    doc.getElementById('gwNext').click();
    doc.getElementById('gwNext').click();
    await host.settle();
    assert.deepEqual(pending.map(p => p.page), ['1', '2']);

    pending[1].resolve(pageOf('user2'));
    await host.settle();
    pending[0].resolve(pageOf('user1'));
    await host.settle();

    assert.deepEqual(shownActors(), ['user2']);
    assert.equal(doc.getElementById('gwPageLabel').textContent, '3 / 3');
});
