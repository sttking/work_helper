// Purpose: invariant — 목록 폴더의 이름 창(새 폴더·이름 바꾸기)은 쓰기가 끝나야 닫힌다: 서버가 이름을 거절하면 친 이름과 사유를 든 채
// 열려 있고, 다시 저장해 받아들여져야 닫히며 그때 목록이 새 폴더로 다시 그려진다.
// Rule: UX-I25
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — web_quvi 는 API Key 화면으로 확인했고, 앱은 DB Sources 화면으로 확인한다. 쓰기는
// EditResources(area dbSources, op createFolder·renameFolder)이고, 거절은 도구의 거절(사람이 카드를 물린 것도 같다)이다.
// 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, editsOf, dbSourcesPage, click } from './db-sources-page.mjs';

db.sources = [];
db.folders = [{ id: 'team', name: 'Team', itemIds: [] }];
let refuse = null;
db.refuse = a => (/Folder$/.test(a.op) ? refuse : null);

const { doc } = await dbSourcesPage();

const heads = () => doc.querySelectorAll('#dbBody [data-folder-head]').map(tr => tr.dataset.folderHead);
const writes = () => db.edits.filter(e => /Folder$/.test(e.op));

function dialog() {
    const overlay = doc.body.children[doc.body.children.length - 1];
    return {
        overlay,
        input: overlay.querySelector('[data-field="name"]'),
        message: overlay.querySelector('[data-test-result]'),
        submit: () => click(doc, overlay.querySelector('[data-act="submit"]')),
        isOpen: () => doc.contains(overlay)
    };
}

test('새 폴더 이름이 거절되면 창은 친 이름과 사유를 든 채 열려 있고, 받아들여져야 닫히고 폴더가 선다', async () => {
    db.edits.length = 0;
    // 기다리지 않는다 — [새 폴더] 의 click 은 창이 닫혀야 끝난다.
    await click(doc, doc.getElementById('dbNewFolder'));
    const d = dialog();
    d.input.value = 'Team';
    refuse = 'name taken';
    await d.submit();
    assert.equal(writes().length, 1, 'the write runs inside the dialog');
    assert.ok(d.isOpen(), 'refused name — still open');
    assert.equal(d.input.value, 'Team');
    assert.ok(!d.message.hidden);
    assert.match(d.message.textContent, /name taken/);

    refuse = null;
    d.input.value = 'Ops';
    await d.submit();
    assert.ok(!d.isOpen(), 'accepted — closed');
    assert.deepEqual(writes().map(w => w.values.name), ['Team', 'Ops']);
    assert.deepEqual(editsOf('dbSources', 'createFolder').at(-1), { area: 'dbSources', op: 'createFolder', values: { name: 'Ops' } });
    assert.ok(heads().includes('f1'), 'the new folder is drawn');
});

test('이름 바꾸기가 거절되면 창은 친 이름과 사유를 든 채 열려 있다', async () => {
    db.edits.length = 0;
    await click(doc, doc.querySelector('#dbBody [data-lf-rename="team"]'));
    const d = dialog();
    assert.equal(d.input.value, 'Team');
    d.input.value = 'Ops2';
    refuse = 'name taken';
    await d.submit();
    assert.deepEqual(writes().map(w => [w.op, w.id]), [['renameFolder', 'team']]);
    assert.ok(d.isOpen(), 'refused rename — still open');
    assert.equal(d.input.value, 'Ops2');
    assert.match(d.message.textContent, /name taken/);
    refuse = null;
    await click(doc, d.overlay.querySelector('[data-act="cancel"]'));
    assert.ok(!d.isOpen());
    assert.equal(writes().length, 1, 'cancel writes nothing');
});
