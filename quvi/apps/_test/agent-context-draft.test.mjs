// Purpose: invariant — node 카드는 고르던 배선(저장 전)을 quvi-data 의 "이 node 가 받는 것" 읽기에 실어 그 답으로 본문·적재를 그린다.
// 안 바뀐 칸은 싣지 않고(저장값으로 풀린다), Resident 의 null(seed 기본값)과 빈 목록(전부 Deferred)을 뭉개지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key };
const { nodeValues, contextDraftQuery } = await import('../admin/agent/agent-wiring.js');

const view = (override, toolCalling = true) => ({
    nodeType: 'SQL_AGENT', toolCalling, userPromptSlot: false, promptChoices: [],
    systemPromptDescription: 'standard', tools: [{ name: 'ExecuteSql', on: true }, { name: 'Skill', on: true }],
    override
});

const query = (v, edit) => {
    const saved = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(saved));
    edit(draft);
    return Object.fromEntries(new URLSearchParams(contextDraftQuery(v, saved, draft)));
};

test('고친 칸이 없으면 아무것도 싣지 않는다', () => {
    assert.deepEqual(query(view(null), () => {}), {});
});

test('고른 prompt 와 비운 prompt 를 싣는다', () => {
    assert.deepEqual(query(view(null), d => { d.systemPromptDescription = 'operator copy'; }),
        { systemPromptDescription: 'operator copy' });
    assert.deepEqual(query(view(null), d => { d.systemPromptDescription = ''; }), { systemPromptDescription: '' });
});

test('tool 목록은 고친 것만, 다 빼면 빈 값으로 싣는다', () => {
    assert.deepEqual(query(view(null), d => { d.toolNames = ['ExecuteSql']; }), { toolNames: 'ExecuteSql' });
    assert.deepEqual(query(view(null), d => { d.toolNames = []; }), { toolNames: '' });
});

test('Resident 를 빈 목록으로 고치면 빈 목록을, 기본값으로 되돌리면 기본값 표시를 싣는다', () => {
    assert.deepEqual(query(view(null), d => { d.residentTools = []; }), { residentTools: '' });
    assert.deepEqual(query(view(null), d => { d.residentTools = ['ExecuteSql', 'Skill']; }),
        { residentTools: 'ExecuteSql,Skill' });
    assert.deepEqual(query(view({ residentTools: ['ExecuteSql'] }), d => { d.residentTools = null; }),
        { residentToolsDefault: 'true' });
});

test('tool-calling 이 아닌 node 는 tool 칸을 싣지 않는다', () => {
    assert.deepEqual(query(view(null, false), d => { d.toolNames = []; d.residentTools = []; }), {});
});
