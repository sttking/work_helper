// Purpose: incident — 2026-10-29 Tool Policy 를 못 읽어도 탭이 지어 둔 "정책 없는 tool: 모두 허용" 과 "tool 이 없습니다" 를 그리고
// 바꾸기 단추도 그 값에서 다음 값을 셈했다 — 기본이 거절인 배포에서 운영자가 사실이 아닌 보안 설정을 읽는다(#2569). 못 읽은 정책은
// 읽기 실패로 그리고, 탭에 다시 서거나 그 자리의 [다시 시도] 를 누르면 다시 읽는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록은 fetch 대신 호스트의 도구(ReadResources area mcpGatewayToolPolicies)가
// 답하고, 못 읽은 것은 도구의 거절이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, refuse, host } from './mcp-gateway-page.mjs';

let policyFails = true;
let policyAsks = 0;
gatewayTools({
    areas: {
        mcpGatewayToolPolicies: () => {
            policyAsks++;
            if (policyFails) throw refuse('503');
            return policiesArea({ defaultAllow: false, tools: [{ name: 'AskData', known: true, exposable: false, policy: null }] });
        },
        mcpGuardrail: () => ({ deployment: { mode: 'MONITOR', editable: false, rules: [] }, alwaysOn: [], countDays: 7 })
    }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
McpGateway.open();
await host.settle();

const tab = name => doc.querySelector(`[data-tab="${name}"]`);

test('Tool Policy 를 못 읽으면 기본 정책을 지어 그리지 않고 바꾸기 단추도 없으며, 탭에 다시 서면 다시 읽는다', async () => {
    const banner = doc.getElementById('gwDefault');
    assert.ok(!banner.textContent.includes('resources.gateway.default.allow'), 'no made-up "allow"');
    assert.ok(banner.textContent.includes('resources.gateway.default.unread'));
    assert.equal(doc.getElementById('gwDefaultToggle'), null, 'no toggle computed from a value never read');
    const empty = doc.getElementById('gwToolsEmpty');
    assert.equal(empty.hidden, false);
    assert.ok(empty.textContent.startsWith('common.loadFailed'));
    assert.equal(doc.getElementById('gwToolTotal').textContent, '—');

    // 실패한 뒤에만 [다시 시도] 가 서고, 누르면 다시 묻는다.
    const asked = policyAsks;
    doc.querySelector('[data-gw-tools-retry]').click();
    await host.settle();
    assert.equal(policyAsks, asked + 1);
    assert.ok(doc.getElementById('gwToolsEmpty').textContent.startsWith('common.loadFailed'));
    assert.ok(doc.querySelector('[data-gw-tools-retry]'), 'still failing, so the retry stays');

    policyFails = false;
    await doc.dispatch('click', tab('calls'));
    await doc.dispatch('click', tab('policy'));
    await host.settle();
    assert.ok(banner.textContent.includes('resources.gateway.default.deny'), 'the real default is drawn after a retry');
    assert.ok(doc.getElementById('gwDefaultToggle'), 'the toggle is back once the policy is read');
    assert.ok(doc.querySelector('tr[data-tool="AskData"]'));
    assert.equal(doc.getElementById('gwToolsEmpty').hidden, true);
});
