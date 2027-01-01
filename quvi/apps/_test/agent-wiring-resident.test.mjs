// Purpose: invariant — node override 는 통째로 교체되므로, tool-calling node 의 어느 카드 Apply 도 저장된 Resident 목록을 실어 보내고
// (빼면 지워진다) null("기본값을 따름")과 빈 목록("전부 Deferred")을 뭉개지 않는다. 카드 하나의 Apply 는 늘 함께 실리는 prompt 와 tool 목록도
// 그 카드의 칸만 고친 값으로, 나머지는 저장된 값으로 보낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key, has: () => false };
const { nodeFields, nodeValues, wiringPatch } = await import('../admin/agent/agent-wiring.js');

const view = (override, toolCalling = true) => ({
    nodeType: 'SQL_AGENT', toolCalling, userPromptSlot: false, promptChoices: [], tools: [],
    override, switchDefaults: {}, numberDefaults: {}, modelTypeChoices: [], verbosityChoices: [],
    effortChoices: []
});

test('저장된 Resident 목록은 null 과 빈 목록을 구별해 읽는다', () => {
    assert.equal(nodeValues(view(null)).residentTools, null);
    assert.equal(nodeValues(view({})).residentTools, null);
    assert.deepEqual(nodeValues(view({ residentTools: [] })).residentTools, []);
    assert.deepEqual(nodeValues(view({ residentTools: ['ExecuteSql'] })).residentTools, ['ExecuteSql']);
});

test('다른 카드의 Apply 도 저장된 Resident 목록을 그대로 싣는다', () => {
    const v = view({ residentTools: ['ExecuteSql'] });
    const saved = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(saved));
    draft.systemPromptDescription = 'edited';
    const patch = wiringPatch(v, saved, draft, ['systemPromptDescription']);
    assert.deepEqual(patch.override.residentTools, ['ExecuteSql']);
});

test('tools 카드 Apply 는 draft 의 Resident 목록을 싣고, 기본값으로 되돌리면 null 을 싣는다', () => {
    const v = view({ residentTools: ['ExecuteSql'] });
    const saved = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(saved));
    draft.residentTools = [];
    assert.deepEqual(wiringPatch(v, saved, draft, ['toolNames', 'residentTools']).override.residentTools, []);
    draft.residentTools = null;
    assert.equal(wiringPatch(v, saved, draft, ['toolNames', 'residentTools']).override.residentTools, null);
});

test('tool-calling 이 아닌 node 는 Resident 칸을 싣지 않는다', () => {
    const v = view(null, false);
    const saved = nodeValues(v);
    assert.equal('residentTools' in wiringPatch(v, saved, saved, []).override, false);
});

test('카드 하나의 Apply 는 그 카드의 prompt·tool 목록만 고친 값으로 싣고, 나머지는 저장된 값을 싣는다', () => {
    const v = {
        ...view(null), userPromptSlot: true, systemPromptDescription: 'saved-system', userPromptDescription: 'saved-user',
        tools: [{ name: 'ExecuteSql', on: true }, { name: 'AskData', on: false }]
    };
    const saved = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(saved));
    draft.systemPromptDescription = 'draft-system';
    draft.userPromptDescription = 'draft-user';
    draft.toolNames = ['AskData'];
    const keys = {
        system: ['systemPromptDescription'],
        user: ['userPromptDescription'],
        tools: ['toolNames', 'residentTools'],
        node: nodeFields(v).filter(f => f.key.startsWith('ov_')).map(f => f.key)
    };
    const sent = card => {
        const { systemPromptDescription, userPromptDescription, toolNames } = wiringPatch(v, saved, draft, keys[card]);
        return { systemPromptDescription, userPromptDescription, toolNames };
    };
    assert.deepEqual(sent('system'),
        { systemPromptDescription: 'draft-system', userPromptDescription: 'saved-user', toolNames: ['ExecuteSql'] });
    assert.deepEqual(sent('user'),
        { systemPromptDescription: 'saved-system', userPromptDescription: 'draft-user', toolNames: ['ExecuteSql'] });
    assert.deepEqual(sent('tools'),
        { systemPromptDescription: 'saved-system', userPromptDescription: 'saved-user', toolNames: ['AskData'] });
    assert.deepEqual(sent('node'),
        { systemPromptDescription: 'saved-system', userPromptDescription: 'saved-user', toolNames: ['ExecuteSql'] });
});
