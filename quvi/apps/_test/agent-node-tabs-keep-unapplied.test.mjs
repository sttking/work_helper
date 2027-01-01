// Purpose: refactor-safety — By node 의 Node 탭: 다른 Node 탭으로 옮겨도 Apply 하지 않은 배선이 남아 돌아오면 그대로 서고,
// 떠난 탭에는 고친 표시가 붙으며, 고친 탭을 닫을 때만 묻고 닫으면 버린다.
// web_quvi agent-node-tabs-keep-unapplied 의 사본 — 앱은 Universe 를 모른 채 서고 frame 의 저장소는 출처가 없어, 연 탭이 Universe 마다 남는 몫은 옮기지 않았다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView, settle } from './agent-page.mjs';

const { doc, confirms } = await agentPage({ roles: ['SL_EDITOR'] });
const NODES = ['ORCHESTRATOR', 'PROSPECTOR'];
serveAgent({
    groups: [{ agentType: 'ASK', nodes: NODES.map(nodeType => ({ nodeType, enabled: true, toolCalling: false })) }],
    editor: nodeType => editorView(nodeType, { promptChoices: [], override: { maxIterations: 11 } })
});
const asked = confirms;
await openAgent();

const host = () => doc.getElementById('plNode');
const strip = () => doc.getElementById('plNodeTabs');
const tabOf = nodeType => strip().querySelector(`[data-ntab="${nodeType}"]`);
const pick = async nodeType => { doc.dispatch('click', doc.getElementById('plNav').querySelector(`[data-node="${nodeType}"]`)); await settle(); };
const maxIterations = () => host().querySelector('[data-wire="ov_maxIterations"]');

test('다른 Node 탭으로 옮겨도 Apply 하지 않은 값이 남고, 떠난 탭에 고친 표시가 붙는다', async () => {
    await pick(NODES[0]);
    maxIterations().value = '33';
    doc.dispatch('input', maxIterations());
    assert.ok(host().querySelector('[data-apply="node"]'), '고친 카드에 Apply 가 선다');
    assert.ok(tabOf(NODES[0]).classList.contains('item-tab--dirty'), '지금 탭에 고친 표시');

    await pick(NODES[1]);
    assert.equal(maxIterations().value, '11');
    assert.equal(host().querySelector('[data-apply="node"]'), null);
    assert.ok(tabOf(NODES[0]).classList.contains('item-tab--dirty'), '떠난 탭에도 고친 표시가 남는다');
    assert.ok(!tabOf(NODES[1]).classList.contains('item-tab--dirty'));

    doc.dispatch('click', tabOf(NODES[0]).querySelector('[data-ntab-open]'));
    await settle();
    assert.equal(maxIterations().value, '33');
    assert.ok(host().querySelector('[data-apply="node"]'), '돌아오면 Apply 가 다시 선다');
});

test('고친 탭을 닫을 때만 묻고, 닫으면 고친 것을 버린다', async () => {
    asked.length = 0;
    doc.dispatch('click', tabOf(NODES[1]).querySelector('[data-ntab-close]'));
    await settle();
    assert.equal(asked.length, 0, '고친 것이 없는 탭은 묻지 않고 닫는다');
    assert.equal(tabOf(NODES[1]), null);

    doc.dispatch('click', tabOf(NODES[0]).querySelector('[data-ntab-close]'));
    await settle();
    assert.equal(asked.length, 1, '고친 탭은 닫기 전에 묻는다');
    assert.equal(tabOf(NODES[0]), null);

    await pick(NODES[0]);
    assert.equal(maxIterations().value, '11', '닫은 탭의 고친 값은 돌아오지 않는다');
    assert.equal(host().querySelector('[data-apply="node"]'), null);
});
