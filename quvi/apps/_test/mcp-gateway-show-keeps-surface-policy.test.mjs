// Purpose: invariant — 숨겼다 다시 낸 tool 은 숨기기 전의 표면 정책으로 돌아온다. 조건 없는 표면 정책("누구나")이 있던 tool 을
// 다시 내도 그 정책은 남고, 숨기느라 생긴 정책만 걷힌다 — 걷으면 tool 이름의 정책이나 기본 거절로 닫힌다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 목록과 저장은 fetch 대신 호스트의 도구(ReadResources·EditResources area
// mcpGatewayToolPolicies)가 답한다. 도구는 keepOnShow 를 받지 않고 서버가 화면과 같은 규칙으로 정하므로, 가짜 서버도 그 규칙으로 쓴다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, policiesArea, host } from './mcp-gateway-page.mjs';

const EXPLICIT = 'quvi-data:ExecuteSql';
const UNSET = 'quvi-data:RetrieveCodeMapping';
const empty = extra => ({ roles: [], universeIds: [], users: [], denyMessage: null, hidden: false, keepOnShow: false, ...extra });
const stored = { [EXPLICIT]: empty() };
const writes = [];
const list = () => policiesArea({ defaultAllow: false, tools: [EXPLICIT, UNSET].map(name => ({
    name, source: 'MCP quvi-data', known: true, operation: false, exposable: true, policy: stored[name] || null })) });

// quvi-data 의 영역이 하는 대로 — 숨길 때 정책이 있었는지를 keepOnShow 로 남기고, 다시 낼 때 숨기느라 생긴 정책이 조건 없이 남으면 걷는다.
function update(values, tool) {
    writes.push({ tool, values });
    const current = stored[tool] || null;
    const hiddenNow = !!(current && current.hidden);
    const hidden = values.hidden !== undefined ? values.hidden : hiddenNow;
    let keepOnShow = !!(current && current.keepOnShow);
    if (hidden && !hiddenNow) keepOnShow = current != null;
    const conditions = values.roles.length || values.universeIds.length || values.users.length || (values.denyMessage || '').trim();
    if (!hidden && hiddenNow && !conditions && !keepOnShow) delete stored[tool];
    else stored[tool] = empty({ ...values, hidden, keepOnShow: hidden && keepOnShow });
    return null;
}

gatewayTools({
    areas: { mcpGatewayToolPolicies: () => list() },
    edits: { mcpGatewayToolPolicies: {
        update,
        delete: (values, tool) => { writes.push({ tool, deleted: true }); delete stored[tool]; return null; }
    } }
});
globalThis.ConfirmDialog = { show: async () => true };

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway');
McpGateway.open();
await host.settle();

async function toggle(tool, shown) {
    const box = doc.querySelectorAll('[data-exposure]').find(b => b.getAttribute('data-exposure') === tool);
    box.checked = shown;
    await doc.dispatch('change', box);
    await host.settle();
}

test('조건 없는 표면 정책이 있던 tool 은 숨겼다 다시 내도 그 정책이 남고, 숨기느라 생긴 정책은 걷힌다', async () => {
    await toggle(EXPLICIT, false);
    await toggle(EXPLICIT, true);
    assert.ok(stored[EXPLICIT], 'the "anyone" surface policy is back, not dropped to the tool-name policy or the default');
    assert.equal(stored[EXPLICIT].hidden, false);
    assert.equal(writes.filter(w => w.tool === EXPLICIT && w.deleted).length, 0);

    await toggle(UNSET, false);
    assert.equal(stored[UNSET].hidden, true);
    await toggle(UNSET, true);
    assert.equal(stored[UNSET], undefined, 'a policy the hide made is taken away again');
});
