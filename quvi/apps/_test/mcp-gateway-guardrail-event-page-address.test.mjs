// Purpose: invariant — Guardrail 이벤트 보기에서 옮겨 간 page 는 안쪽 탭·규칙 조건과 함께 주소에 살아, 다시 읽거나 받은 링크로 열어도
// 같은 page 가 열린다. 첫 page 와 이벤트가 아닌 보기에서는 주소에 적히지 않고, 규칙 조건을 바꾸면 첫 page 로 돌아온다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 주소는 브라우저 주소 대신 frame-history 의 것이고, 이벤트는 fetch 대신 호스트의
// 도구(ReadResources area mcpGuardrailEvents view events — 규칙은 `<층>:<규칙 id>` 하나로)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, lastHash, host } from './mcp-gateway-page.mjs';

const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'BLOCK', tools: [], fields: [] };
const eventQueries = [];
gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, mode: 'MONITOR', editable: true, rules: [{ id: 'r1', rule, detections: 0, falsePositives: 0 }] },
            universe: null, alwaysOn: [], countDays: 7
        })
    },
    views: {
        'mcpGuardrailEvents.events': filters => {
            eventQueries.push(filters);
            return { rows: [], totalElements: 250, page: filters.page, size: filters.size, nextPage: null };
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail?view=events&page=2');
McpGateway.open();
await host.settle();

const lastPage = () => eventQueries[eventQueries.length - 1].page;

test('주소의 page 로 이벤트를 열고 주소에 그대로 남긴다', () => {
    assert.equal(lastPage(), 2);
    assert.equal(doc.getElementById('grPageLabel').textContent, '3 / 5');
    assert.equal(lastHash(), '#guardrail?view=events&page=2');
});

test('다음 page 로 옮기면 주소의 page 도 따라간다', async () => {
    await doc.dispatch('click', doc.getElementById('grNext'));
    await host.settle();
    assert.equal(lastPage(), 3);
    assert.equal(lastHash(), '#guardrail?view=events&page=3');
});

test('규칙 조건을 바꾸면 첫 page 로 돌아와 주소에서 page 가 빠진다', async () => {
    doc.getElementById('grEventRule').value = 'deployment|r1';
    await doc.dispatch('change', doc.getElementById('grEventRule'));
    await host.settle();
    assert.equal(lastPage(), 0);
    assert.equal(eventQueries[eventQueries.length - 1].rule, 'deployment:r1');
    assert.equal(lastHash(), '#guardrail?view=events&rule=deployment|r1');
});

test('이벤트가 아닌 보기로 가면 page 는 주소에 적히지 않는다', async () => {
    await doc.dispatch('click', doc.getElementById('grNext'));
    await host.settle();
    assert.equal(lastHash(), '#guardrail?view=events&rule=deployment|r1&page=1');
    await doc.dispatch('click', doc.querySelector('[data-gview="policies"]'));
    await host.settle();
    assert.equal(lastHash(), '#guardrail');
});
