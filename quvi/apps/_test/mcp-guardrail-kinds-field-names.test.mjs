// Purpose: incident — 2026-12-11 (#9993): Guardrail 규칙 창에서 Prefill Judge 의 고르는 칸이 개인정보 탐지기와 같은 '개인정보 종류'
// 라는 이름이라, 그 안의 프롬프트 인젝션을 막으려는 사람이 칸을 지나치거나 뜻을 다시 확인했다. 개인정보 탐지기의 선택지는
// RRN·PHONE·CARD 코드 이름 그대로 섰다. 두 칸은 서로 다른 이름이고, 선택지는 코드가 아니라 화면 문자열로 선다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책은 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: true, rules: [] },
            universe: null, alwaysOn: [], countDays: 7
        })
    },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
McpGateway.open();
await host.settle();

doc.dispatch('click', doc.getElementById('grAdd'));
await host.settle();
const overlay = doc.body.children[doc.body.children.length - 1];
const labelOf = key => overlay.querySelector(`label[for="f_${key}"]`).textContent.trim();
const optionsOf = key => overlay.querySelector(`[data-field="${key}"]`).querySelectorAll('.form__checklist-item span')
    .map(s => s.textContent.trim());

test('Prefill Judge 의 고르는 칸은 개인정보 탐지기의 칸과 다른 이름이다', () => {
    assert.equal(labelOf('kinds'), 'resources.gateway.gr.f.kinds');
    assert.equal(labelOf('judgeKinds'), 'resources.gateway.gr.f.judgeKinds');
});

test('개인정보 탐지기의 선택지는 코드 이름이 아니라 화면 문자열로 선다', () => {
    assert.deepEqual(optionsOf('kinds'),
        ['resources.gateway.gr.pii.kind.RRN', 'resources.gateway.gr.pii.kind.PHONE', 'resources.gateway.gr.pii.kind.CARD']);
});
