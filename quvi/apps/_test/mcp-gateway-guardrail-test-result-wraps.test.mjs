// Purpose: incident — 2026-12 Guardrail Test 결과의 '찾은 자리'·'실제로 넘어갈 내용' 이 표 밖의 <pre class="cell-wrap"> 라
// white-space: pre 그대로 한 줄로 늘어서, 판 오른쪽에서 잘린 문장 뒷부분과 거기 칠한 찾은 자리를 볼 수 없었다(#8591, UX-1130-73).
// 두 칸은 판 폭 안에서 줄을 넘긴다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 시험은 fetch 대신 호스트의 도구(EditResources area mcpGuardrail op test)가 답하고,
// 꾸밈은 앱의 css/components.css(index.html 이 싣는다)에서 읽는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const text = 'a'.repeat(120) + ' user1@example.com';
const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'MASK', tools: [], fields: [] };
const sent = [];
gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, universeName: null, mode: 'ENFORCE', editable: true,
                rules: [{ id: 'r1', rule, detections: 0, falsePositives: 0 }] },
            universe: null, alwaysOn: [], countDays: 7
        }),
        mcpGatewayToolPolicies: () => ({ defaultAllow: true, tools: [] })
    },
    edits: {
        mcpGuardrail: {
            test: values => {
                sent.push(values);
                return { verdict: 'MASK', effective: 'MASK', passed: 'a'.repeat(120) + ' [EMAIL]', rules: [
                    { ruleId: 'r1', universeId: null, enforced: true, detector: 'PII', action: 'MASK', skipped: false,
                        hits: [{ kind: 'EMAIL', start: 121, end: 138 }] }] };
            }
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail?view=test');
McpGateway.open();
await host.settle();

const css = fs.readFileSync(new URL('../admin/css/components.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

test('찾은 자리와 넘어갈 내용은 줄을 넘기는 상자에 그린다 — 문장 뒤쪽에 칠한 자리까지 판 안에 보인다', async () => {
    doc.getElementById('grTestText').value = text;
    await doc.dispatch('click', doc.getElementById('grTestRun'));
    await host.settle();
    const boxes = doc.getElementById('grTestResult').querySelectorAll('pre');
    assert.equal(boxes.length, 2);
    for (const pre of boxes) {
        // td 밖의 cell-wrap 은 .admin-table td.cell-wrap 규칙을 받지 못해 <pre> 기본값(white-space: pre)으로 남는다.
        assert.ok(pre.classList.contains('code-preview'), pre.className);
    }
    assert.ok(boxes[0].innerHTML.includes('<mark'), boxes[0].innerHTML);
    const rule = /(?:^|\n)\.code-preview \{([^}]*)\}/.exec(css);
    assert.ok(rule, '.code-preview');
    assert.match(rule[1], /white-space: pre-wrap;/);
    assert.match(rule[1], /word-break: break-all;/);
});

test('시험 문장은 도구의 testSentence 로 가고 방향·tool·칸은 비면 싣지 않는다', () => {
    assert.deepEqual(sent, [{ direction: 'INBOUND', testSentence: text }]);
});
