// Purpose: incident — #2758 (2026-11-03): 규칙 추가 모달에서 규칙 id 를 비운 채 저장하면 `/guardrail/rules/` 라는 없는 경로로
// 요청이 가고 "id 를 입력하라"가 아닌 404/405 사유가 떴다. 비운 id 는 서버에 가지 않고 모달 안에서 알린다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책은 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail)가 답하고, 새
// 규칙은 EditResources area mcpGuardrail op add(values 의 layer·ruleId)로 저장된다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const writes = [];
const guardrail = guardrailArea({
    deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: true, rules: [] },
    universe: null, alwaysOn: [], countDays: 7
});
gatewayTools({
    areas: { mcpGuardrail: () => guardrail },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) },
    edits: { mcpGuardrail: { add: (values, id) => { writes.push({ op: 'add', values, id }); return guardrail; } } }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
McpGateway.open();
await host.settle();

test('비운 규칙 id 는 서버에 가지 않고 모달 안에서 알리며, id 를 채우면 그 id 로 저장한다', async () => {
    // 기다리지 않는다 — 추가 단추의 처리는 모달이 닫혀야 끝난다.
    const adding = doc.dispatch('click', doc.getElementById('grAdd'));
    await host.settle();
    const overlay = doc.body.children[doc.body.children.length - 1];
    const idInput = overlay.querySelector('[data-field="id"]');
    assert.ok(idInput, 'add-rule modal asks for an id');

    idInput.value = '   ';
    await doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await host.settle();
    assert.deepEqual(writes, [], 'blank id never reaches the server');
    assert.equal(host.calls.filter(c => c.name === 'EditResources').length, 0);
    assert.ok(doc.contains(overlay), 'modal stays open');
    const message = overlay.querySelector('[data-test-result]');
    assert.ok(!message.hidden);
    assert.ok(message.textContent.includes('resources.gateway.gr.f.id.required'), message.textContent);

    idInput.value = 'pii-inbound';
    await doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await host.settle();
    assert.equal(writes.length, 1);
    assert.equal(writes[0].values.ruleId, 'pii-inbound');
    assert.equal(writes[0].values.layer, 'deployment');
    await adding;
    assert.ok(!doc.contains(overlay), 'saved — modal closed');
});
