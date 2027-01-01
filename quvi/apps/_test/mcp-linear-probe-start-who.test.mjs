// Purpose: invariant — Linear Probe 탭에서 Training Run 을 시작할 수 없는 사람에게는 시작 단추가 말없이 빠지지 않고, 그 자리에 누가 시작하는지가
// 선다. 시작할 수 있는 System Admin 에게는 단추만 선다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책과 probe 는 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail·
// linearProbes)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: false, rules: [] },
            universe: null, alwaysOn: [], countDays: 7
        }),
        linearProbes: () => ({ probes: [], runs: [], trainingSet: { templatesByLabel: {} } })
    },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
const { loadLinearProbe } = await import('../admin/operations/mcp-linear-probe.js');
McpGateway.open();
await host.settle();

test('System Admin 이 아니면 시작 단추 자리에 누가 Training Run 을 시작하는지 선다', async () => {
    await doc.dispatch('click', doc.querySelector('[data-gview="probes"]'));
    await host.settle();
    assert.equal(doc.querySelector('[data-gpanel="probes"]').hidden, false);
    assert.equal(doc.getElementById('lpStart').hidden, true, 'no start button for someone who cannot start a run');
    assert.equal(doc.getElementById('lpStartWho').hidden, false, 'who starts a run is said in its place');
});

test('System Admin 에게는 시작 단추만 선다', async () => {
    await loadLinearProbe('probes', true);
    assert.equal(doc.getElementById('lpStart').hidden, false);
    assert.equal(doc.getElementById('lpStartWho').hidden, true);
});
