// Purpose: incident — 2026-12-06 코드 리뷰(#9424, UX-1206-57): Tool Policy 목록을 읽는 동안 tool 이름 칸에 글을 치면 읽는 중 줄이
// 다시 그려져 CSS 의 300ms 지연이 매번 다시 걸렸고, 치는 동안 기다림 표시가 사라져 건수 '—' 인 빈 표만 남았다.
// 읽는 중에 거르기 칸을 쳐도 선 읽는 중 줄은 그대로이고, 목록이 오면 친 글로 걸러서 보인다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록은 fetch 대신 호스트의 도구(ReadResources area mcpGatewayToolPolicies)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, host } from './mcp-gateway-page.mjs';

let answerPolicies;
const policies = new Promise(resolve => { answerPolicies = resolve; });
gatewayTools({ areas: { mcpGatewayToolPolicies: () => policies } });

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
McpGateway.open();
await host.settle();

const tool = name => ({ name, known: true, exposable: false, policy: null });

test('읽는 동안 거르기 칸을 쳐도 선 읽는 중 줄은 그대로이고, 목록이 오면 친 글로 걸러서 보인다', async () => {
    const empty = doc.getElementById('gwToolsEmpty');
    const standing = empty.querySelector('.loading-status');
    assert.ok(standing, 'the loading line stands while the list is read');

    const search = doc.getElementById('gwToolSearch');
    for (const typed of ['A', 'As', 'Ask']) {
        search.value = typed;
        search.dispatchEvent({ type: 'input' });
        assert.equal(empty.querySelector('.loading-status'), standing, 'the standing loading line is not redrawn');
        assert.equal(empty.hidden, false);
    }
    assert.equal(doc.getElementById('gwToolTotal').textContent, '—');

    answerPolicies(policiesArea({ defaultAllow: true, tools: [tool('AskData'), tool('Other')] }));
    await host.settle();
    assert.equal(doc.getElementById('gwToolTotal').textContent, '1');
    assert.ok(doc.querySelector('tr[data-tool="AskData"]'));
    assert.equal(doc.querySelector('tr[data-tool="Other"]'), null);
});
