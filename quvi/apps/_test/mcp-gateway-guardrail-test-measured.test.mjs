// Purpose: invariant — Guardrail Test 결과의 잰 값은 quvi-data 가 보낸 값이다. 화면은 시험 문장을 다시 세지 않는다 — 입력 크기 규칙은
// 앞 Enforce 층의 Mask 를 거친 글을 재므로, 화면이 센 길이는 실제 판정과 어긋날 수 있다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 시험은 fetch 대신 호스트의 도구(EditResources area mcpGuardrail op test, 카드 없이)가
// 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const row = (ruleId, detector, extra) => ({ ruleId, universeId: null, enforced: false, detector, action: 'FLAG',
    skipped: false, note: null, hits: [], measured: null, limit: null, windowSeconds: null, kinds: [], ...extra });
gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: false, rules: [] },
            universe: null, alwaysOn: [], countDays: 7
        }),
        mcpGatewayToolPolicies: () => ({ defaultAllow: true, tools: [] })
    },
    edits: {
        mcpGuardrail: {
            test: () => ({ verdict: 'PASS', effective: 'PASS', passed: 'x', rules: [
                row('size', 'SIZE', { measured: 82, limit: 4000 }),
                row('rate', 'RATE', { skipped: true, note: 'rate', limit: 60, windowSeconds: 60 }),
                row('rrn', 'PII', { kinds: ['RRN'] })] })
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail?view=test');
McpGateway.open();
await host.settle();

doc.getElementById('grTestText').value = 'x';
await doc.dispatch('click', doc.getElementById('grTestRun'));
await host.settle();
const rows = doc.getElementById('grTestResult').querySelectorAll('tbody tr');
const cell = i => rows[i].querySelectorAll('td')[3].textContent;

test('입력 크기 줄은 quvi 가 잰 글자 수를 상한과 함께 보인다 — 시험 문장의 길이가 아니다', () => {
    assert.ok(cell(0).includes('resources.gateway.gr.measured.chars 82'), cell(0));
    assert.ok(cell(0).includes('resources.gateway.gr.set.size 4,000'), cell(0));
    assert.ok(!cell(0).includes('resources.gateway.gr.measured.chars 1'), cell(0));
});

test('호출 빈도 줄은 상한만 보이고 시험으로는 잴 수 없다고 말한다', () => {
    assert.ok(cell(1).includes('resources.gateway.gr.set.rate 60 60'), cell(1));
    assert.ok(cell(1).includes('resources.gateway.gr.measured.rateUntestable'), cell(1));
});

test('개인정보 줄은 규칙이 보는 종류의 건수와 보지 않는 종류를 보인다', () => {
    assert.ok(cell(2).includes('resources.gateway.gr.measured.count RRN 0'), cell(2));
    assert.ok(cell(2).includes('resources.gateway.gr.measured.kindsOnly RRN PHONE·CARD'), cell(2));
});
