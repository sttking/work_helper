// Purpose: invariant — Guardrail 화면은 Universe 층을 내부 번호가 아니라 Universe 이름으로 부른다(층 탭·규칙 고르기·이벤트 행·시험 결과).
// 번호는 title 로만 남고, 해체되어 이름이 없는 Universe 의 이벤트만 번호로 부른다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책과 이벤트는 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail·
// mcpGuardrailEvents view events·op test)가 답하고, 영역이 싣지 않는 선 Universe 의 번호는 ReadVersions main 의 것이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'FLAG', tools: [], fields: [] };
const event = (id, ruleUniverseId, ruleUniverseName) => ({
    id, occurredAt: '2026-01-01T00:00:00', ruleId: 'r1', ruleUniverseId, ruleUniverseName, direction: 'INBOUND',
    detector: 'PII', action: 'FLAG', enforced: false, tool: 'AskData', actor: 'user1', preview: '', falsePositive: false
});
gatewayTools({
    universeId: 7,
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: false, rules: [] },
            universe: { universeId: 7, universeName: 'Acme Sales', mode: 'MONITOR', editable: true,
                rules: [{ id: 'r1', rule, detections: 0, falsePositives: 0 }] },
            alwaysOn: [], countDays: 7
        }),
        mcpGatewayToolPolicies: () => ({ defaultAllow: true, tools: [] })
    },
    edits: {
        mcpGuardrail: {
            test: () => ({ verdict: 'PASS', effective: 'PASS', passed: 'x', rules: [
                { ruleId: 'r1', universeId: 7, enforced: false, detector: 'PII', action: 'FLAG', skipped: false, hits: [] }] })
        }
    },
    views: {
        'mcpGuardrailEvents.events': () => ({ rows: [event(1, 7, 'Acme Sales'), event(2, 9, null)], totalElements: 2, page: 0, size: 50, nextPage: null })
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail?view=events');
McpGateway.open();
await host.settle();

const named = 'resources.gateway.gr.layer.universeNamed Acme Sales';

test('층 탭은 Universe 를 이름으로 부르고 번호는 title 에만 둔다', () => {
    const tab = doc.querySelector('[data-glayer="universe"]');
    assert.ok(tab.textContent.includes(named), tab.textContent);
    assert.ok(!tab.textContent.includes('#'), tab.textContent);
    assert.equal(tab.getAttribute('title'), '#7');
});

test('규칙 고르기의 층 묶음도 Universe 이름이다', () => {
    const group = doc.getElementById('grEventRule').querySelector('optgroup');
    assert.equal(group.getAttribute('label'), named);
});

test('이벤트 행은 Universe 이름으로, 해체되어 이름이 없으면 번호로 부른다', () => {
    const rows = doc.getElementById('grEvents').querySelectorAll('tr');
    assert.ok(rows[0].textContent.includes(named), rows[0].textContent);
    assert.ok(rows[1].textContent.includes('resources.gateway.gr.layer.universe 9'), rows[1].textContent);
});

test('시험 결과의 규칙은 선 Universe 의 이름으로 부른다', async () => {
    doc.getElementById('grTestText').value = 'x';
    await doc.dispatch('click', doc.getElementById('grTestRun'));
    await host.settle();
    assert.ok(doc.getElementById('grTestResult').textContent.includes(named), doc.getElementById('grTestResult').textContent);
});
