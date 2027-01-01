// Purpose: invariant — 폴더를 읽지 못하면 목록은 폴더 없이 서고 그렇다고 알리며, 거절될 [새 폴더] 는 내밀지 않는다. 다시 읽히면
// [새 폴더] 가 돌아온다.
// Rule: LF-C3
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — web_quvi 는 API Key 화면으로 확인했고, 앱은 DB Sources 화면으로 확인한다. 폴더
// 읽기(ReadResources area dbSources, view folders)의 거절이 못 읽은 것이다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, dbSourcesPage, click } from './db-sources-page.mjs';

db.sources = [{ id: 1, label: 'Source one', dbType: 'POSTGRESQL', connectionType: 'JDBC', active: true }];
db.folders = [{ id: 'team', name: 'Team', itemIds: [] }];
db.foldersReadable = false;
const alerts = [];

const { doc } = await dbSourcesPage('', { showAlert: (message, type) => alerts.push([message, type]) });

const heads = () => doc.querySelectorAll('#dbBody [data-folder-head]').map(tr => tr.dataset.folderHead);

test('폴더를 읽지 못하면 목록은 폴더 없이 서고, 알리고, [새 폴더] 를 감춘다', () => {
    assert.deepEqual(heads(), []);
    assert.ok(doc.querySelector('#dbBody tr[data-id="1"]'), 'the list stands without folders');
    assert.deepEqual(alerts, [['ops.folder.loadFailed', 'warning']]);
    assert.equal(doc.getElementById('dbNewFolder').hidden, true);
});

test('다시 읽히면 폴더가 서고 [새 폴더] 가 돌아온다', async () => {
    db.foldersReadable = true;
    await click(doc, doc.getElementById('dbRefresh'));
    assert.deepEqual(heads(), ['team', '']);
    assert.equal(doc.getElementById('dbNewFolder').hidden, false);
});
