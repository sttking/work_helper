// Purpose: invariant — 옛 Decision Training 탭의 주소(`?tab=decision-training&node=…`)는 그 판정 Node 의 탭을 Decision Head 안쪽 탭으로
// 열고, 주소를 `#<node>/decision` 으로 옮기며 옛 탭 이름과 Node 는 query 에서 걷는다. 판의 조건(status 등)은 그대로 둔다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'], address: '/admin/agent?tab=decision-training&node=LABEL_REVIEW&status=USED' });
serveAgent({ groups: [{ agentType: 'UTILITY', nodes: ['ORCHESTRATOR', 'LABEL_REVIEW'].map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }] });
const { frameLocation } = await import('../admin/core/frame-history.js');
await openAgent();

test('옛 Decision Training 주소는 그 Node 탭의 Decision Head 안쪽 탭으로 열린다', () => {
    assert.equal(frameLocation.hash, '#LABEL_REVIEW/decision');
    const query = new URLSearchParams(frameLocation.search);
    assert.equal(query.get('tab'), null);
    assert.equal(query.get('node'), null);
    assert.equal(query.get('status'), 'USED');
    assert.ok(doc.getElementById('plNodeTabs').querySelector('[data-ntab="LABEL_REVIEW"].item-tab--active'));
});
