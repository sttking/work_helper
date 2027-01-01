// Purpose: refactor-safety — 배선 모달의 tool 칸과 "tool 붙이기" 모달이 같은 선택지 목록(정렬·묶음 머리·꼬리표·설명)을 쓴다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key, has: () => false };
const { toolChoiceOptions, nodeFields } = await import('../admin/agent/agent-wiring.js');

const tools = [
    { name: 'z_other', category: 'Other', description: 'z' },
    { name: 'b_query', category: 'Query', description: 'plain', hint: 'do this', tag: 'flag' },
    { name: 'a_query', category: 'Query', description: 'plain a' },
    { name: 'm_doc', category: 'Document', description: 'doc' }
];

test('묶음 순서로 서고 설명은 hint 가 먼저다', () => {
    const options = toolChoiceOptions(tools);
    assert.deepEqual(options.map(o => o.value), ['b_query', 'a_query', 'm_doc', 'z_other']);
    assert.deepEqual(options[0], { value: 'b_query', label: 'b_query', group: 'Query', note: 'flag', description: 'do this' });
    assert.equal(options[1].description, 'plain a');
});

test('상태를 말하는 꼬리표는 경고색이 아니다', () => {
    const [option] = toolChoiceOptions([{ name: 'd', category: 'Query', tag: 'off', hint: 'turn on', stateTag: true }]);
    assert.equal(option.noteTone, 'neutral');
    assert.equal(toolChoiceOptions(tools)[0].noteTone, undefined);
});

test('상태 꼬리표가 붙은 이름은 설명이 tool 의 설명이고 안내는 꼬리표의 툴팁이다', () => {
    const [option] = toolChoiceOptions([{ name: 'd', category: 'Query', description: 'reads a file', tag: 'off', hint: 'turn on',
        stateTag: true }]);
    assert.equal(option.description, 'reads a file');
    assert.equal(option.noteTitle, 'turn on');
    assert.equal(toolChoiceOptions(tools)[0].noteTitle, undefined);
});

test('상태 꼬리표는 quvi 의 문자열이 아니라 화면 언어로 단다', () => {
    const [option] = toolChoiceOptions([{ name: 'd', category: 'Query', tag: '[quvi tag]', stateTag: true }]);
    assert.equal(option.note, 'agent.tools.offDefault');
});

test('모든 줄이 같은 상태인 창에서는 상태 꼬리표와 그 툴팁을 걷고 설명은 남긴다', () => {
    const [option] = toolChoiceOptions([{ name: 'd', category: 'Query', description: 'reads a file', tag: 'off', hint: 'turn on',
        stateTag: true }], { sameState: true });
    assert.equal(option.note, '');
    assert.equal(option.noteTitle, undefined);
    assert.equal(option.description, 'reads a file');
});

test('exclude 에 든 이름은 빠지고 나머지 순서는 그대로다', () => {
    const options = toolChoiceOptions(tools, { exclude: new Set(['b_query', 'z_other']) });
    assert.deepEqual(options.map(o => o.value), ['a_query', 'm_doc']);
});

test('tool 이 없으면 빈 목록이다', () => {
    assert.deepEqual(toolChoiceOptions(undefined), []);
    assert.deepEqual(toolChoiceOptions([]), []);
});

test('배선 모달의 tool 칸은 같은 선택지를 쓴다', () => {
    const field = nodeFields({ toolCalling: true, tools }).find(f => f.key === 'toolNames');
    assert.deepEqual(field.options, toolChoiceOptions(tools));
});
