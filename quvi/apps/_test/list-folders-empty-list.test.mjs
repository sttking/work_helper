// Purpose: invariant — 필터 없이 목록에 항목이 하나도 없어도 만들어 둔 폴더는 머리·놓을 자리·⋯ 메뉴와 함께 서고, 빈 목록 안내도 함께
// 보인다(마지막 항목이 지워지면 폴더 이름을 바꾸고 지울 자리가 사라지던 일). 필터를 걸면 빈 폴더는 서지 않는다.
// Rule: LF-C3
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — web_quvi 는 API Key 화면으로 확인했고, 앱에 선 폴더 목록은 DB Sources 화면이라
// 그것으로 확인한다(필터는 검색어). 읽기는 호스트의 tools/call 이다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, dbSourcesPage } from './db-sources-page.mjs';

db.sources = [];
db.folders = [{ id: 'team', name: 'Team', itemIds: [] }];

const { doc } = await dbSourcesPage();

const heads = () => doc.querySelectorAll('#dbBody [data-folder-head]').map(tr => tr.dataset.folderHead);

async function search(value) {
    const input = doc.getElementById('dbSearch');
    input.value = value;
    await doc.dispatch('input', input);
}

test('DB Source 가 하나도 없어도 필터가 없으면 폴더가 놓을 자리와 이름 바꾸기·삭제 메뉴를 들고 서고, 빈 목록 안내도 보인다', () => {
    assert.deepEqual(heads(), ['team', '']);
    assert.ok(doc.querySelector('#dbBody .list-folder__placeholder[data-folder-group="team"]'), 'empty folder has a drop hint');
    assert.ok(doc.querySelector('#dbBody [data-lf-rename="team"]'), 'empty folder can be renamed');
    assert.ok(doc.querySelector('#dbBody [data-lf-delete="team"]'), 'empty folder can be deleted');
    const empty = doc.getElementById('dbEmpty');
    assert.equal(empty.hidden, false);
    assert.equal(empty.textContent, 'resources.db.empty');
});

test('필터를 걸면 빈 폴더는 서지 않고, 풀면 다시 선다', async () => {
    await search('warehouse');
    assert.deepEqual(heads(), []);
    assert.equal(doc.getElementById('dbEmpty').hidden, false);
    await search('');
    assert.deepEqual(heads(), ['team', '']);
});
