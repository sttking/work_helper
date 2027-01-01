// Purpose: invariant — Agent 목록 탭(All prompts …)에서 고친 본문은 셸이 보는 저장하지 않은 변경이다. 판의 본문이 저장값과 다른
// 동안, 다른 탭으로 옮겨 맡겨 둔 동안에도 Branch 전환·로그아웃·새로고침이 그 이름을 대고 묻는다. 저장값으로 되돌려 치면 묻지 않는다.
// web_quvi agent-list-body-unsaved-guard 의 사본 — 앱의 본문 칸은 Monaco 가 아니라 textarea 다(shared/code-field.js).
// Rule: UX-I24
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });
const owners = new Map();
globalThis.UnsavedGuard = { register: (owner, isDirty, label) => owners.set(owner, { isDirty, label }), confirmLeave: async () => true };

const PROMPTS = [
    { promptId: 1, name: 'sql_agent', description: 'standard', content: 'body one', productOwned: false, agentTypes: ['ASK'] },
    { promptId: 2, name: 'sql_agent', description: 'short', content: 'body two', productOwned: false, agentTypes: ['ASK'] }
];
serveAgent({ groups: [{ agentType: 'ASK', nodes: [] }], prompts: PROMPTS });
await openAgent();
doc.dispatch('click', doc.querySelector('[data-tab="prompts"]'));
await settle();

// 셸이 묻는 것 — 등록된 화면 가운데 고친 것이 있는 것의 이름
const unsaved = () => Array.from(owners.values()).filter(o => o.isDirty())
    .map(o => (typeof o.label === 'function' ? o.label() : o.label));
const pick = async id => { doc.dispatch('click', doc.getElementById('plPromptsNav').querySelector(`[data-item="${id}"]`)); await settle(); };
// 지금 판의 본문 칸
const body = () => doc.getElementById('plPromptsPane').querySelector('.code-field__fallback');
const type = text => { body().value = text; doc.dispatch('input', body()); };

test('판의 본문을 고치면 그 prompt 의 이름으로 묻고, 저장값으로 되돌려 치면 묻지 않는다', async () => {
    await pick('1');
    assert.deepEqual(unsaved(), [], '고치기 전에는 묻지 않는다');
    type('body one edited');
    assert.deepEqual(unsaved(), ['sql_agent · standard']);
    type('body one');
    assert.deepEqual(unsaved(), [], '저장된 것과 같으면 손댔어도 묻지 않는다');
});

test('다른 탭으로 옮겨 맡겨 둔 본문도 묻는다', async () => {
    await pick('1');
    type('body one edited');
    await pick('2');
    assert.equal(body().value, 'body two', '지금 판은 다른 prompt');
    assert.deepEqual(unsaved(), ['sql_agent · standard'], '떠난 탭의 고친 본문');
    type('body two edited');
    assert.deepEqual(unsaved().flatMap(label => label.split(', ')).sort(), ['sql_agent · short', 'sql_agent · standard'], '두 탭 모두');
});
