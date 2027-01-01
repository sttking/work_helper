// Purpose: incident — 2026-12-06 코드 리뷰(#9424): Tool Policy 를 고치는 창이 보는 사람에게 보이지 않는 Universe 의 id 를 저장에서 빠뜨려, 정책이 넓어지거나 Universe 제한이 모두 풀렸다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록은 fetch 대신 호스트의 도구(ReadResources area mcpGatewayToolPolicies,
// ReadUniverses view universes)가 답하고, 저장은 EditResources area mcpGatewayToolPolicies op update 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, host } from './mcp-gateway-page.mjs';

const POLICIES = { defaultAllow: true, tools: [
    { name: 'AskData', known: true, policy: { roles: [], universeIds: [1, 2, 3], users: [], denyMessage: 'no' } }] };
const writes = [];
gatewayTools({
    areas: { mcpGatewayToolPolicies: () => policiesArea(POLICIES) },
    universes: () => [{ universeId: 1, name: 'Acme' }],
    edits: { mcpGatewayToolPolicies: { update: (values, id) => { writes.push({ id, values }); return null; } } }
});
globalThis.ConfirmDialog = { discard: () => Promise.resolve(true) };

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
McpGateway.open();
await host.settle();

const modal = () => doc.body.children[doc.body.children.length - 1];
const isModal = node => node.querySelector && node.querySelector('[data-act="submit"]');

test('목록에 없는 Universe 의 id 는 저장에 그대로 실리고, 보이는 Universe 의 선택만 바뀐다', async () => {
    doc.getElementById('gwTools').querySelector('[data-act="edit"]').click();
    await host.settle();
    const overlay = modal();
    assert.ok(isModal(overlay), '창이 열린다');
    assert.ok(overlay.querySelector('[data-field="universeIds"]'), 'Universe 칸이 선다');
    assert.ok(overlay.innerHTML.includes('resources.gateway.universes.unlisted 2'), '못 보여 주는 개수를 알린다');

    overlay.querySelector('[data-field="universeIds"] input').checked = false;
    doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await host.settle();
    assert.equal(writes.length, 1);
    assert.equal(writes[0].id, 'AskData');
    assert.deepEqual(writes[0].values.universeIds, [2, 3], '보이는 Universe 1 만 풀리고 2·3 은 남는다');
});
