// Purpose: incident — 2026-12-06 코드 리뷰(#9424): Universe 목록을 못 읽었는데 Tool Policy 를 고치는 창이 빈 목록으로 열려, 저장이 걸려 있던 Universe 제한을 모두 지웠다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록은 fetch 대신 호스트의 도구(ReadResources area mcpGatewayToolPolicies,
// ReadUniverses view universes)가 답하고, 못 읽은 Universe 목록은 도구의 거절이다. 저장은 EditResources 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, refuse, toasts, host } from './mcp-gateway-page.mjs';

const POLICIES = { defaultAllow: true, tools: [
    { name: 'AskData', known: true, policy: { roles: [], universeIds: [1, 2, 3], users: [], denyMessage: 'no' } }] };
const writes = [];
gatewayTools({
    areas: { mcpGatewayToolPolicies: () => policiesArea(POLICIES) },
    universes: () => { throw refuse('boom'); },
    edits: { mcpGatewayToolPolicies: { update: (values, id) => { writes.push({ id, values }); return null; } } }
});
globalThis.ConfirmDialog = { discard: () => Promise.resolve(true) };

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
McpGateway.open();
await host.settle();

test('Universe 목록을 못 읽었으면 Tool Policy 를 고치는 창은 열리지 않고 아무것도 저장하지 않는다', async () => {
    const before = doc.body.children.length;
    doc.getElementById('gwTools').querySelector('[data-act="edit"]').click();
    await host.settle();
    assert.equal(doc.body.children.length, before, '창이 늘지 않는다');
    assert.ok(toasts.some(t => t.type === 'error' && t.message === 'resources.gateway.universes.unread'));
    assert.equal(writes.length, 0);
    assert.equal(host.calls.filter(c => c.name === 'EditResources').length, 0);
});
