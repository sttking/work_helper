// Purpose: invariant — Guardrail 를 처음 읽는 동안 건수는 0 이 아니라 '—' 와 작은 원이고, 모드 줄은 처음부터 서 있어 규칙 표가 내려앉지 않으며,
// 읽기 전에는 누를 수 없는 규칙 단추가 보이지 않는다. 못 읽었으면 표 자리에 오류 한 줄이 남는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책은 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'FLAG', tools: [], fields: [] };
let release;
const answer = new Promise(resolve => { release = resolve; });
gatewayTools({
    areas: { mcpGuardrail: () => answer },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
McpGateway.open();
await host.settle();

test('읽는 동안 건수는 0 이 아니라 — 와 작은 원이고 모드 줄이 서 있으며 규칙 단추는 숨어 있다', () => {
    assert.equal(doc.getElementById('grRuleTotal').textContent, '—');
    assert.ok(doc.getElementById('grAlwaysCount').innerHTML.includes('spinner'), doc.getElementById('grAlwaysCount').innerHTML);
    const bar = doc.getElementById('grBar').innerHTML;
    assert.ok(bar.includes('resources.gateway.gr.mode') && bar.includes('spinner'), bar);
    assert.equal(doc.getElementById('grAdd').hidden, true);
    assert.equal(doc.getElementById('grStarter').hidden, true);
});

test('읽고 나면 건수와 모드가 값으로 바뀌고 고칠 수 있는 층에서만 규칙 단추가 선다', async () => {
    release(guardrailArea({
        deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: true, rules: [{ id: 'r1', rule, detections: 0, falsePositives: 0 }] },
        universe: null, alwaysOn: [], countDays: 7
    }));
    await host.settle();
    assert.equal(doc.getElementById('grRuleTotal').textContent, '1');
    assert.ok(!doc.getElementById('grAlwaysCount').innerHTML.includes('spinner'));
    assert.ok(doc.getElementById('grBar').innerHTML.includes('resources.gateway.gr.monitorShort'));
    assert.equal(doc.getElementById('grAdd').hidden, false);
    assert.equal(doc.getElementById('grStarter').hidden, false);
});
