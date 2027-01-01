// Purpose: incident — 2026-11 코드 리뷰(#2758): Guardrail 이벤트 읽기가 겹치면(다음 page 두 번, 규칙 조건을 빨리 바꿈) 늦게 온 옛
// 응답이 지금 page·규칙 조건과 다른 행·건수·page 표시를 그렸다. 화면은 마지막에 건 읽기의 응답만 그린다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 이벤트는 fetch 대신 호스트의 도구(ReadResources area mcpGuardrailEvents view
// events — 규칙은 `<층>:<규칙 id>` 하나로)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const rule = { enabled: true, direction: 'INBOUND', detector: 'PII', action: 'BLOCK', tools: [], fields: [] };
const eventRow = ruleId => ({ id: ruleId + '-e', occurredAt: '2026-11-01T00:00:00', ruleId, ruleUniverseId: null,
    direction: 'INBOUND', tool: 'run_sql', actor: 'user1', action: 'BLOCK', enforced: true, preview: 'x' });
const ruleIdOf = filters => (filters.rule ? filters.rule.slice(filters.rule.indexOf(':') + 1) : '');
// 응답의 행은 그 요청의 page·규칙 조건을 적어 돌려준다 — 표가 어느 요청의 응답인지 읽을 수 있게.
const reply = filters => ({
    rows: [eventRow('page' + filters.page + '-' + (ruleIdOf(filters) || 'all'))],
    totalElements: 200 + Number(filters.page) + (filters.rule ? 50 : 0),
    page: filters.page, size: filters.size, nextPage: null
});

// hold 를 켜면 이벤트 응답을 테스트가 원하는 순서로 풀어 준다.
let hold = false;
const pending = [];
gatewayTools({
    areas: {
        mcpGuardrail: () => guardrailArea({
            deployment: { universeId: null, mode: 'MONITOR', editable: true, rules: [
                { id: 'r1', rule, detections: 0, falsePositives: 0 },
                { id: 'r2', rule, detections: 0, falsePositives: 0 }] },
            universe: null, alwaysOn: [], countDays: 7
        })
    },
    views: {
        'mcpGuardrailEvents.events': filters => {
            if (!hold) return reply(filters);
            return new Promise(resolve => pending.push({ filters, release: () => resolve(reply(filters)) }));
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail?view=events');
McpGateway.open();
await host.settle();

const shown = () => ({
    rows: doc.getElementById('grEvents').innerHTML,
    total: doc.getElementById('grEventTotal').textContent,
    label: doc.getElementById('grPageLabel').textContent
});

test('다음 page 를 두 번 누르고 앞 page 의 응답이 늦게 와도 뒤 page 가 남는다', async () => {
    assert.match(shown().rows, /page0-all/);
    hold = true;
    await doc.dispatch('click', doc.getElementById('grNext'));
    await doc.dispatch('click', doc.getElementById('grNext'));
    await host.settle();
    assert.deepEqual(pending.map(p => p.filters.page), [1, 2]);
    pending[1].release();
    await host.settle();
    pending[0].release();
    await host.settle();
    pending.length = 0;
    hold = false;
    const now = shown();
    assert.match(now.rows, /page2-all/);
    assert.doesNotMatch(now.rows, /page1-all/);
    assert.equal(now.total, '202');
    assert.equal(now.label, '3 / 5');
});

test('규칙 조건을 빨리 바꾸고 앞 조건의 응답이 늦게 와도 지금 조건의 표가 남는다', async () => {
    hold = true;
    const select = doc.getElementById('grEventRule');
    select.value = 'deployment|r1';
    await doc.dispatch('change', select);
    select.value = 'deployment|r2';
    await doc.dispatch('change', select);
    await host.settle();
    assert.deepEqual(pending.map(p => p.filters.rule), ['deployment:r1', 'deployment:r2']);
    pending[1].release();
    await host.settle();
    pending[0].release();
    await host.settle();
    pending.length = 0;
    hold = false;
    const now = shown();
    assert.match(now.rows, /page0-r2/);
    assert.doesNotMatch(now.rows, /page0-r1/);
    assert.equal(now.total, '250');
    assert.equal(now.label, '1 / 5');
});
