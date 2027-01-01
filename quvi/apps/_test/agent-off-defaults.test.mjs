// Purpose: invariant — 꺼진 제품 기본 tool 알림은 고르는 중인 배선에 없는 제품 기본 tool 만 센다. 방금 더한 것은 빠지고, 다른 꼬리표의 tool 은 세지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key, has: () => false };
const { offDefaults } = await import('../admin/agent/agent-wiring.js');

const tools = [
    { name: 'z_other', category: 'Other', stateTag: true },
    { name: 'b_query', category: 'Query', stateTag: true },
    { name: 'a_doc', category: 'Document', stateTag: true },
    { name: 'c_query', category: 'Query', stateTag: true },
    { name: 'missing', category: 'Query', tag: '[MISSING]' },
    { name: 'plain', category: 'Query' }
];

test('묶음 순서로 서고 묶음 안은 받은 순서다', () => {
    assert.deepEqual(offDefaults(tools, []), [
        { category: 'Query', names: ['b_query', 'c_query'] },
        { category: 'Document', names: ['a_doc'] },
        { category: 'Other', names: ['z_other'] }
    ]);
});

test('배선에 더한 이름은 빠지고 다 더하면 빈 목록이다', () => {
    assert.deepEqual(offDefaults(tools, ['b_query', 'a_doc']), [
        { category: 'Query', names: ['c_query'] },
        { category: 'Other', names: ['z_other'] }
    ]);
    assert.deepEqual(offDefaults(tools, ['z_other', 'b_query', 'a_doc', 'c_query']), []);
});

test('읽은 것이 없으면 빈 목록이다', () => {
    assert.deepEqual(offDefaults(undefined, undefined), []);
});
