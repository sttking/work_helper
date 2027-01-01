// Purpose: invariant — Guardrail 의 윗줄은 지금 모드와 못 고치는 이유만 눈에 두고, 모드의 뜻·층의 범위는 i 로 접는다. 건수와 규칙 버튼은
// Policies 일 때만 보인다(Test·Events 에는 그 건수가 없다).
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책과 이벤트는 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail, area
// mcpGuardrailEvents view events)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'FLAG', tools: [], fields: [] };
gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: false, rules: [{ id: 'r1', rule, detections: 0, falsePositives: 0 }] },
            universe: null, alwaysOn: [{ id: 'read-only-sql' }], countDays: 7
        })
    },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
McpGateway.open();
await host.settle();

test('모드의 뜻과 층의 범위는 i 안에 있고, 눈에는 짧은 문장과 못 고치는 이유가 남는다', () => {
    const bar = doc.getElementById('grBar').innerHTML;
    assert.ok(bar.includes('<span class="info-tip">resources.gateway.gr.monitorHint</span>'), bar);
    assert.ok(bar.includes('resources.gateway.gr.monitorShort'), bar);
    assert.ok(bar.includes('resources.gateway.gr.layer.readOnly'), 'a layer the person cannot edit says why in plain sight');
    assert.ok(!doc.getElementById('grBar').querySelector('#grModeToggle'), 'no switch for a read-only layer');
    assert.equal(doc.getElementById('grLayerTip').innerHTML, '<span class="info-tip">resources.gateway.gr.layer.deploymentHint</span>');
});

test('규칙 건수 옆에 상시 규칙 수가 붙는다', () => {
    assert.equal(doc.getElementById('grRuleTotal').textContent, '1');
    assert.equal(doc.getElementById('grAlwaysCount').textContent, ' · resources.gateway.gr.alwaysCount 1');
});

test('층 탭의 건수는 직접 만든 규칙만 세고 상시 규칙은 건수 칸에서만 말한다', () => {
    const tabs = doc.getElementById('grLayers').innerHTML;
    assert.ok(tabs.includes('<span class="tabs__count">1</span>'), tabs);
});

test('건수와 규칙 버튼은 Policies 에서만 보인다', async () => {
    assert.equal(doc.getElementById('grPolicyBar').hidden, false);
    await doc.dispatch('click', doc.querySelector('[data-gview="events"]'));
    await host.settle();
    assert.equal(doc.getElementById('grPolicyBar').hidden, true);
    await doc.dispatch('click', doc.querySelector('[data-gview="policies"]'));
    await host.settle();
    assert.equal(doc.getElementById('grPolicyBar').hidden, false);
});
