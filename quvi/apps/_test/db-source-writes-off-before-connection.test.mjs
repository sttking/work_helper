// Purpose: invariant — 쓰기 허용은 위임(PROXY) 연결에서 켜진 채 남지 않는다: 켜진 DB Source 를 PROXY 로 바꾸는 편집은 쓰기 허용을 먼저
// 끄고 연결을 저장한다 — 거꾸로 보내면 quvi-data 가 켜진 설정을 남기는 연결 저장을 거절한다. 켤 수 없는 모습이면 켜는 칸도 서지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 걸음마다 EditResources 카드 한 장(area dbSourceWrites → dbSources)이고, 바꿀 것이
// 없는 Execute as subject 는 카드를 세우지 않는다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
// Rule: DB-C10
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, dbSourcesPage, click, dialog } from './db-sources-page.mjs';

db.sources = [{ id: 7, label: 'postgresql://pg.example:5432/sales', dbType: 'POSTGRESQL', connectionType: 'JDBC',
    host: 'pg.example', port: 5432, databaseName: 'sales', schemaName: 'public', dbUserId: 'reader', active: true }];
db.writes = { 7: true };

const { doc } = await dbSourcesPage();

test('쓰기 허용이 켜진 DB Source 를 PROXY 로 바꾸면 쓰기 허용을 먼저 끄고 연결을 저장한다', async () => {
    await click(doc, doc.querySelector('[data-act="edit"]'));
    const overlay = dialog(doc);
    assert.ok(overlay, 'edit dialog opened');
    const toggle = overlay.querySelector('[data-field="writesEnabled"]');
    assert.equal(toggle.checked, true, 'the stored setting is shown on');

    const transport = overlay.querySelector('[data-field="connectionType"]');
    transport.value = 'PROXY';
    doc.dispatch('change', transport);
    assert.equal(toggle.closest('.form__group').hidden, true, 'no switch where writes cannot be on');

    await click(doc, overlay.querySelector('[data-act="submit"]'));
    const order = db.edits.map(e => e.area + ' ' + e.op);
    assert.deepEqual(order, ['dbSourceWrites update', 'dbSources update']);
    assert.deepEqual(db.edits[0].values, { enabled: false });
    assert.deepEqual(db.edits[1].values, { connectionType: 'PROXY' });
});
