// Purpose: refactor-safety — tool 의 parameters(JSON Schema)를 인자 표의 줄로 푸는 규칙: 안쪽 객체는 a.b, 배열 원소는 a[].b,
// 필수는 그 객체의 required 로 가르고, 읽을 수 없는 글은 null 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { schemaRows } from '../admin/agent/agent-tool-params.js';

test('최상위·배열 원소·안쪽 객체를 위에서 아래로 풀고 필수는 칸이 속한 객체의 required 로 가른다', () => {
    const rows = schemaRows(JSON.stringify({ type: 'object', required: ['a'], properties: {
        a: { type: 'array', description: 'list', items: { type: 'object', required: ['b'], properties: { b: { type: 'string' }, c: { type: 'number' } } } },
        d: { type: 'object', properties: { e: { type: 'boolean', description: 'flag' } } } } }));
    assert.deepEqual(rows.map(r => [r.name, r.type, r.required]), [
        ['a', 'array', true], ['a[].b', 'string', true], ['a[].c', 'number', false], ['d', 'object', false], ['d.e', 'boolean', false]]);
    assert.equal(rows[0].description, 'list');
});

test('enum 값은 따로 싣고, type 이 배열이거나 anyOf 이면 | 로 잇는다', () => {
    const rows = schemaRows(JSON.stringify({ properties: {
        mode: { type: 'string', enum: ['x', 'y'] }, n: { type: ['integer', 'null'] }, u: { anyOf: [{ type: 'string' }, { type: 'number' }] } } }));
    assert.deepEqual(rows.map(r => r.type), ['string', 'integer | null', 'string | number']);
    assert.deepEqual(rows[0].choices, ['x', 'y']);
});

test('인자가 없으면 빈 배열, JSON 이 아니면 null 이다', () => {
    assert.deepEqual(schemaRows('{"type":"object","properties":{}}'), []);
    assert.equal(schemaRows('not json'), null);
    assert.equal(schemaRows(''), null);
    assert.equal(schemaRows(null), null);
});

test('자기를 되가리키는 깊은 schema 에서도 멈춘다', () => {
    let s = { type: 'string' };
    for (let i = 0; i < 20; i++) s = { type: 'object', properties: { x: s } };
    assert.ok(schemaRows(JSON.stringify(s)).length <= 6);
});
