// Purpose: incident — 2026-12-01 코드 리뷰(#8591): Tool Policy 목록이 늦게 오는 동안 탭이 건수 '0' 과 빈 파란 기본값 띠를
// 그려, 정책이 하나도 없는 배포처럼 읽혔다. 2026-12-03 코드 리뷰(#8895): 띠를 숨겨 두자 목록이 올 때 띠가 끼어들어 표가 밀렸다.
// 응답 전에는 건수와 기본값이 '—' 이고 [바꾸기] 는 꺼진 채 띠가 자리를 지키며, 응답이 오면 건수와 기본값이 선다.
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

test('Tool Policy 목록이 오기 전에는 건수와 기본값이 — 이고 띠는 자리를 지키며, 목록이 오면 건수와 기본값이 선다', async () => {
    const banner = doc.getElementById('gwDefault');
    assert.equal(doc.getElementById('gwToolTotal').textContent, '—', 'no "0" before the list is read');
    assert.equal(banner.hidden, false, 'the banner keeps its place so the table does not move when the list arrives');
    assert.ok(banner.textContent.includes('—'), 'no default value before the list is read');
    assert.ok(!banner.textContent.includes('resources.gateway.default.allow'));
    assert.equal(doc.getElementById('gwDefaultToggle'), null, 'no toggle computed from a value never read');
    assert.equal(banner.querySelector('button').disabled, true);
    // 문장 길이는 읽어 와야 정해진다 — [바꾸기] 가 문장 뒤에 서면 목록이 올 때 옆으로 옮겨 간다.
    const message = banner.querySelector('.alert__message');
    assert.equal(message.children[0].tagName, 'BUTTON', 'the change button leads the banner while loading');
    assert.equal(doc.getElementById('gwToolsEmpty').hidden, false);
    assert.equal(doc.getElementById('gwToolsEmpty').textContent, 'common.loading');

    answerPolicies(policiesArea({ defaultAllow: true, tools: [{ name: 'AskData', known: true, exposable: false, policy: null }] }));
    await host.settle();
    assert.equal(doc.getElementById('gwToolTotal').textContent, '1');
    assert.equal(banner.hidden, false);
    assert.ok(banner.textContent.includes('resources.gateway.default.allow'));
    assert.equal(banner.querySelector('.alert__message').children[0].id, 'gwDefaultToggle', 'the change button keeps its place when the value arrives');
    assert.equal(doc.getElementById('gwToolsEmpty').hidden, true);
});
