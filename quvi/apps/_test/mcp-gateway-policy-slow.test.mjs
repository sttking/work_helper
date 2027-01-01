// Purpose: incident — 2026-12-02 코드 리뷰(#8770, UX-1202-01): MCP Gateway 의 Tool Policy 목록이 40초 넘게 '불러오는 중' 에 머물러
// 기다릴지 떠날지 알 수 없었고, 첫 select 는 이름 없이 비어 서 있었다. 그 고침이 10초 뒤 원을 걷고 '아직 받지 못함 · 다시 시도' 를
// 세우자(#8895) 기다림이 끝난 실패로 읽혀, 다시 시도가 거의 다 온 읽기를 버리고 처음부터 다시 기다리게 했다. 느려도 읽는 중 원은 남고
// 기다린 초가 붙으며, [다시 시도] 는 서지 않고, 늦게 온 답은 그대로 표를 채운다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록은 fetch 대신 호스트의 도구(ReadResources area mcpGatewayToolPolicies)가 답한다.
// setTimeout 은 가짜 시계라 host.settle() 대신 setImmediate 로 돈다.
import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, host } from './mcp-gateway-page.mjs';

// 물음은 한 번이고 한참 뒤에야 답한다.
let policyAsks = 0;
let answerPolicies;
const policyList = name => policiesArea({ defaultAllow: true, tools: [{ name, known: true, exposable: false, policy: null }] });
gatewayTools({
    areas: {
        mcpGatewayToolPolicies: () => {
            policyAsks++;
            return new Promise(resolve => { answerPolicies = resolve; });
        }
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');

mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
const settle = async () => {
    let quiet = 0;
    let last = -1;
    for (let i = 0; i < 200 && quiet < 3; i++) {
        await new Promise(r => setImmediate(r));
        quiet = host.inFlight === 0 && host.seen === last ? quiet + 1 : 0;
        last = host.seen;
    }
};

McpGateway.open();
await settle();

test('읽는 중에는 첫 select 에 이름 있는 항목이 서고 표 자리는 읽는 중이다', () => {
    assert.ok(doc.getElementById('gwSource').innerHTML.includes('resources.gateway.filter.sourceAll'));
    assert.equal(doc.getElementById('gwToolsEmpty').textContent, 'common.loading');
    assert.equal(doc.querySelector('[data-gw-tools-retry]'), null);
});

test('일정 시간이 지나도 오지 않으면 읽는 중 원은 남은 채 기다린 초가 붙고 [다시 시도] 는 서지 않으며 건수는 — 이다', () => {
    mock.timers.tick(10_000);
    const empty = doc.getElementById('gwToolsEmpty');
    assert.equal(empty.hidden, false);
    assert.ok(empty.querySelector('.spinner'), 'the loading spinner stays');
    assert.equal(empty.textContent, 'resources.gateway.slow 10');
    assert.equal(doc.querySelector('[data-gw-tools-retry]'), null, 'no retry while the read is still running');
    assert.equal(doc.getElementById('gwToolTotal').textContent, '—');
    assert.ok(!doc.getElementById('gwDefault').textContent.includes('resources.gateway.default.allow'));
});

test('기다린 초는 기다리는 동안 자란다', () => {
    mock.timers.tick(15_000);
    const empty = doc.getElementById('gwToolsEmpty');
    assert.ok(empty.querySelector('.spinner'));
    assert.equal(empty.textContent, 'resources.gateway.slow 25');
    assert.equal(doc.querySelector('[data-gw-tools-retry]'), null);
});

test('늦게 온 답은 다시 묻지 않고 그대로 표를 채우고, 그 뒤로 기다린 초가 표 자리를 덮지 않는다', async () => {
    answerPolicies(policyList('First'));
    await settle();
    assert.equal(policyAsks, 1);
    assert.ok(doc.querySelector('tr[data-tool="First"]'));
    assert.equal(doc.getElementById('gwToolTotal').textContent, '1');
    assert.equal(doc.getElementById('gwToolsEmpty').hidden, true);

    mock.timers.tick(5_000);
    assert.equal(doc.getElementById('gwToolsEmpty').hidden, true);
    assert.ok(!doc.getElementById('gwToolsEmpty').textContent.includes('resources.gateway.slow'));
    mock.timers.reset();
});
