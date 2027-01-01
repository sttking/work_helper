// Purpose: invariant — 시점 보기는 항목을 종류별로 묶어 정해진 종류 순서로 세우고, 항목 없는 종류는 세우지 않는다.
// web_quvi src/test/js/point-view-groups.test.mjs 에서 옮김 — 같은 모듈의 사본(operations/point-view-groups.js)을 잰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { groupByKind, isWide } from '../admin/operations/point-view-groups.js';

const ORDER = ['universe', 'dbSource', 'apiKey'];

test('묶음은 종류 순서로 서고 항목은 받은 순서를 지키며 비는 종류는 서지 않는다', () => {
    const items = [
        { group: 'apiKey', key: 'k1' },
        { group: 'dbSource', key: 'a' },
        { group: 'apiKey', key: 'k2' },
        { group: 'dbSource', key: 'b' }
    ];
    const groups = groupByKind(items, ORDER);
    assert.deepEqual(groups.map(g => g.group), ['dbSource', 'apiKey']);
    assert.deepEqual(groups[0].items.map(p => p.key), ['a', 'b']);
    assert.deepEqual(groups[1].items.map(p => p.key), ['k1', 'k2']);
});

test('모르는 종류도 버리지 않고 끝에 붙인다', () => {
    const groups = groupByKind([{ group: 'future', key: 'x' }, { group: 'universe', key: 'u' }], ORDER);
    assert.deepEqual(groups.map(g => g.group), ['universe', 'future']);
});

test('항목이 없으면 묶음도 없다', () => {
    assert.deepEqual(groupByKind([], ORDER), []);
});

test('긴 값만 줄 전체 폭을 쓴다', () => {
    assert.equal(isWide('POSTGRESQL'), false);
    assert.equal(isWide("dept IN ('SALES','MKT') AND region = 'APAC' AND x = 1"), true);
});
