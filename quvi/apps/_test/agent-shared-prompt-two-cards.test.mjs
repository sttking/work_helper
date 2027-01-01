// Purpose: incident — 2026-12-06 코드 리뷰(#9270): System·User prompt 가 같은 prompt 를 고르면 두 본문 칸의 자리가 같아, 편집기 둘이
// System prompt 칸 안에 겹쳐 서고 User prompt 칸은 비었으며, 저장은 숨은 편집기를 읽어 보이는 칸에서 고친 글이 저장되지 않았다.
// web_quvi agent-shared-prompt-two-cards 의 사본 — 앱의 본문 칸은 Monaco 가 아니라 textarea 이고(shared/code-field.js), 저장은 fake host 의
// EditContext(type prompt)로 간다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, editorView, contextView, host, settle } from './agent-page.mjs';

const { doc } = await agentPage({ roles: ['SL_EDITOR'] });

const PROMPT = { promptId: 7, name: 'quvi_bot', description: 'operator copy', content: 'shared body', productOwned: false, agentTypes: ['QUVI_BOT'] };
serveAgent({
    groups: [{ agentType: 'QUVI_BOT', nodes: [{ nodeType: 'QUVI_BOT', enabled: true, toolCalling: false }] }],
    prompts: [PROMPT],
    context: nodeType => contextView(nodeType, { contextName: 'quvi_bot',
        systemPrompt: { description: PROMPT.description, content: PROMPT.content },
        userPrompt: { description: PROMPT.description, content: PROMPT.content } }),
    editor: nodeType => editorView(nodeType, { userPromptSlot: true,
        systemPromptDescription: PROMPT.description, userPromptDescription: PROMPT.description,
        promptChoices: [{ description: PROMPT.description }], override: null }),
    branch: { versionId: 7, branchName: 'b1' }
});
const posts = [];
host.tools.EditContext = (args) => {
    posts.push(args);
    return { success: true, data: {} };
};
await openAgent();
doc.dispatch('click', doc.getElementById('plNav').querySelector('[data-node="QUVI_BOT"]'));
await settle();

const cardOf = key => doc.getElementById('plNode').querySelector(`[data-card="${key}"]`);
const liveEditorsIn = key => Array.from(cardOf(key).querySelectorAll('.code-field__fallback'))
    .filter(e => e.closest('[data-card]') === cardOf(key));

/** 그 카드의 편집기에 글을 치고 그 카드의 저장을 누른다 — 무엇이 저장으로 나갔는가를 돌려준다. */
async function editAndSave(key, text) {
    const [editor] = liveEditorsIn(key);
    editor.value = text;
    doc.dispatch('input', editor);
    posts.length = 0;
    doc.dispatch('click', cardOf(key).querySelector('[data-save-prompt]'));
    await settle();
    return posts.filter(p => p.type === 'prompt' && p.name === PROMPT.name && p.description === PROMPT.description).map(p => p.content);
}

test('같은 prompt 를 고른 System·User prompt 카드는 저마다 제 칸에 편집기 하나씩을 세운다', () => {
    assert.ok(cardOf('system') && cardOf('user'), '두 카드가 선다');
    assert.equal(liveEditorsIn('system').length, 1, 'System prompt 칸에 편집기 하나');
    assert.equal(liveEditorsIn('user').length, 1, 'User prompt 칸에 편집기 하나 — 비지 않는다');
    assert.equal(liveEditorsIn('user')[0].value, 'shared body');
});

test('저장은 누른 카드의 편집기에서 고친 글을 쓴다', async () => {
    assert.deepEqual(await editAndSave('user', 'edited in user card'), ['edited in user card']);
    assert.deepEqual(await editAndSave('system', 'edited in system card'), ['edited in system card']);
});
