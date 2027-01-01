// Purpose: incident — 2026-11-25: By node 탭에서 ORCHESTRATOR 를 고른 뒤 Decision Training 탭으로 옮기면 주소에 `#ORCHESTRATOR` 가
// 남아, 그 탭이 고른 Node(`?node=`, LABEL_REVIEW)와 다른 Node 를 가리켰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const NODES = ['LABEL_REVIEW', 'ORCHESTRATOR'];
serveAgent({ groups: [{ agentType: 'ASK', nodes: NODES.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }] });
const { frameLocation } = await import('../admin/core/frame-history.js');
await openAgent();

const tab = name => doc.dispatch('click', doc.getElementById('plTabs').querySelector(`[data-tab="${name}"]`));

test('node 탭에서 고른 node 는 다른 탭 주소에 남지 않고, node 탭으로 돌아오면 다시 적힌다', async () => {
    doc.dispatch('click', doc.getElementById('plNav').querySelector('[data-node="ORCHESTRATOR"]'));
    await settle();
    assert.equal(frameLocation.hash, '#ORCHESTRATOR');

    tab('prompts');
    await settle();
    assert.equal(frameLocation.hash, '');
    assert.equal(new URLSearchParams(frameLocation.search).get('tab'), 'prompts');

    tab('node');
    await settle();
    assert.equal(frameLocation.hash, '#ORCHESTRATOR');
});
