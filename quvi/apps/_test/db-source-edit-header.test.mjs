// Purpose: invariant — 연결 편집 창은 칸은 슬롯마다 하나씩 두되, 머리말에 편집 중인 DB Source 의 한 줄 요약(카탈로그가 계산한 label)을
// 싣는다. 요약은 읽기 전용이라 저장에 실리지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 저장은 EditResources(area dbSources, op update)의 values 로 본다. 바꾼 칸이 있어야
// 카드가 서므로 Host 를 고쳐 저장한다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
// Rule: DB-A4
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, editsOf, dbSourcesPage, click, dialog } from './db-sources-page.mjs';

const LABEL = 'sales · pg.example:5432';
db.sources = [{ id: 7, label: LABEL, dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'pg.example', port: 5432,
    databaseName: 'sales', schemaName: 'public', dbUserId: 'reader', active: true }];

const { doc } = await dbSourcesPage();

test('편집 창의 머리말에 카탈로그의 한 줄 요약이 실리고, 그 요약은 저장에 실리지 않는다', async () => {
    await click(doc, doc.querySelector('[data-act="edit"]'));
    const overlay = dialog(doc);
    assert.ok(overlay, 'edit dialog opened');
    assert.equal(overlay.querySelector('.modal__title').textContent, 'resources.db.edit.title · ' + LABEL);
    assert.equal(overlay.querySelector('[data-field="label"]'), null);

    overlay.querySelector('[data-field="host"]').value = 'pg2.example';
    await click(doc, overlay.querySelector('[data-act="submit"]'));
    const saved = editsOf('dbSources', 'update').at(-1);
    assert.ok(saved, 'connection saved');
    assert.equal(saved.id, '7');
    assert.equal('label' in saved.values, false);
});
