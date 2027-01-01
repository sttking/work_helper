// Purpose: invariant — 쪽으로 나뉜 목록은 쪽을 자르기 전에 폴더 순서로 늘어서고(한 폴더가 여러 쪽에 흩어지지 않는다), 폴더 머리의 건수는
// 쪽 밖까지 센다. 없는 폴더를 가리키는 배치의 항목은 "폴더 없음" 에 선다. 저장소를 못 여는 frame 에서도 접은 폴더는 접힌 채 남는다.
// Rule: LF-C3
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것(앱의 shared/list-folder-core.js) — 끝의 하나는 앱의 것이다: sandbox 된 frame 은
// localStorage 를 열지 못한다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.localStorage = { getItem: () => null, setItem() {} };
const { createFolderState, NO_FOLDER } = await import('../admin/shared/list-folder-core.js');

const idOf = x => x.id;
const people = ['a', 'b', 'c', 'd', 'e'].map(id => ({ id }));

function stateWith(assign) {
    const fs = createFolderState('test');
    fs.adopt({ folders: [{ id: 'f1', name: 'One' }, { id: 'f2', name: 'Two' }], assign });
    return fs;
}

test('쪽을 자르기 전에 폴더 순서로 늘어서고, 폴더 안은 받은 순서를 지킨다', () => {
    const fs = stateWith({ d: 'f1', b: 'f2', a: 'f1' });
    assert.deepEqual(fs.arrange(people, idOf).map(idOf), ['a', 'd', 'b', 'c', 'e']);
});

test('한 쪽의 묶음 건수는 목록 전체로 센다', () => {
    const fs = stateWith({ d: 'f1', b: 'f2', a: 'f1' });
    const all = fs.arrange(people, idOf);
    const page = all.slice(0, 2);
    const groups = fs.groups(page, idOf, true, 'No folder', fs.countAll(all, idOf));
    assert.deepEqual(groups.map(g => [g.id, g.rows.length, g.count]), [['f1', 2, 2], [NO_FOLDER, 0, 2]]);
});

test('없는 폴더를 가리키는 배치는 폴더 밖이다', () => {
    const fs = stateWith({ a: 'gone' });
    assert.equal(fs.placeOf('a'), NO_FOLDER);
    const none = fs.groups(people, idOf, false, 'No folder').at(-1);
    assert.ok(none.rows.some(x => x.id === 'a'));
});

test('폴더가 없으면 늘어세우지 않는다', () => {
    const fs = createFolderState('test');
    assert.equal(fs.arrange(people, idOf), people);
});

test('저장소를 못 여는 frame 에서도 접은 폴더는 이 문서가 사는 동안 접힌 채다', () => {
    const denied = () => { throw new Error('SecurityError'); };
    globalThis.localStorage = { getItem: denied, setItem: denied };
    try {
        const fs = stateWith({});
        fs.setCollapsed('f1', true);
        assert.deepEqual([...fs.collapsed()], ['f1']);
        fs.setCollapsed('f1', false);
        assert.deepEqual([...fs.collapsed()], []);
    } finally {
        globalThis.localStorage = { getItem: () => null, setItem() {} };
    }
});
