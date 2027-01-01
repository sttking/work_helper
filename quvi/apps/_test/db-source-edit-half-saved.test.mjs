// Purpose: incident — 2026-10-29 (#2569): DB Source 편집에서 연결은 저장되고 Execute as subject 저장만 실패한 뒤 창을
// 취소하면 목록을 다시 읽지 않아, 서버에는 새 host 가 있는데 표는 옛 host 를 그렸다. 실패 문구도 연결이 이미
// 저장됐다는 것을 말하지 않았다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — REST 대신 호스트의 tools/call(EditResources 의 영역 dbSources·dbSourceExecuteAs)로
// 흉내 낸다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, dbSourcesPage, click, dialog } from './db-sources-page.mjs';

const stored = { id: 7, dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'old.example', port: 5432,
    databaseName: 'sales', schemaName: 'public', dbUserId: 'reader', active: true };
// 서버처럼 라벨을 좌표에서 매번 조합한다 — 목록은 Host 를 이 라벨로만 보인다.
Object.defineProperty(stored, 'label', { enumerable: true, get: () => `postgresql://${stored.host}:${stored.port}/${stored.databaseName}` });
db.sources = [stored];
db.refuse = a => (a.area === 'dbSourceExecuteAs' ? 'rejected' : null);

const { doc } = await dbSourcesPage();

test('연결만 저장되고 Execute as subject 저장이 실패한 뒤 취소하면, 문구가 그렇게 말하고 목록은 새 연결을 그린다', async () => {
    assert.ok(doc.querySelector('#dbBody').innerHTML.includes('old.example'));
    await click(doc, doc.querySelector('[data-act="edit"]'));
    const overlay = dialog(doc);
    assert.ok(overlay, 'edit dialog opened');

    overlay.querySelector('[data-field="host"]').value = 'new.example';
    // Execute as subject 를 켜야 그 걸음이 카드를 세운다 — 꺼진 채 두면 바꿀 것이 없어 보내지 않는다.
    overlay.querySelector('[data-field="executeAsEnabled"]').checked = true;
    await click(doc, overlay.querySelector('[data-act="submit"]'));
    assert.equal(stored.host, 'new.example', 'connection reached the server');
    assert.ok(doc.contains(overlay), 'stays open after the Execute as failure');
    assert.ok(overlay.querySelector('[data-test-result]').textContent.startsWith('resources.db.executeAs.saveFailed'));

    await click(doc, overlay.querySelector('[data-act="cancel"]'));
    assert.equal(doc.contains(overlay), false, 'closed');
    const body = doc.querySelector('#dbBody').innerHTML;
    assert.ok(body.includes('new.example'), 'list shows the saved connection');
    assert.equal(body.includes('old.example'), false);
});
