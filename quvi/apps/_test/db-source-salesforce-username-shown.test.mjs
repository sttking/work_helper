// Purpose: incident — 2026-12-06 (#9431): Salesforce 인증 방식은 저장되지 않는데 폼이 따로 고르는 칸을 두고 사용자 이름 칸을 숨겼다.
// 사용자 이름이 비면 폼이 Client Credentials 로 열려 칸이 숨고, 그 저장은 이름을 비워 보냈다.
// 사용자 이름 칸은 늘 보이고, 보이는 값이 곧 저장되는 값이다: 건드리지 않은 저장은 이름을 그대로 두고 비우면 비워 보낸다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 앱의 저장은 바뀐 칸만 EditResources(area dbSources, op update)로 보내고 도구는
// 보내지 않은 칸을 그대로 둔다. 그래서 「건드리지 않은 저장」 은 이름을 보내지 않고, 저장된 이름이 남는 것으로 본다.
// 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { db, editsOf, dbSourcesPage, click, dialog } from './db-sources-page.mjs';

const stored = { id: 7, dbType: 'SALESFORCE', connectionType: 'JDBC', host: 'example.my.salesforce.com',
    databaseName: 'integration@example.com', dbUserId: 'client-id', active: true };
Object.defineProperty(stored, 'label', { enumerable: true, get: () => stored.host });
db.sources = [stored];

const { doc } = await dbSourcesPage();

async function openEdit() {
    await click(doc, doc.querySelector('[data-act="edit"]'));
    const overlay = dialog(doc);
    assert.ok(overlay, 'edit dialog opened');
    return overlay;
}
const submit = overlay => click(doc, overlay.querySelector('[data-act="submit"]'));
const saves = () => editsOf('dbSources', 'update').map(e => e.values);

test('사용자 이름이 저장된 소스의 수정 폼은 칸을 보이고, 건드리지 않은 저장은 이름을 그대로 둔다', async () => {
    const overlay = await openEdit();
    assert.equal(overlay.querySelector('[data-group="databaseName"]').hidden, false);
    assert.equal(overlay.querySelector('[data-field="databaseName"]').value, 'integration@example.com');
    await submit(overlay);
    assert.equal(doc.contains(overlay), false, 'saved and closed');
    assert.ok(saves().every(v => !('databaseName' in v)), 'the name is not sent, so the tool keeps it');
    assert.equal(stored.databaseName, 'integration@example.com');
});

test('사용자 이름이 빈 소스의 수정 폼도 칸을 보이고, 채워 저장하면 값이 남는다', async () => {
    stored.databaseName = null;
    await click(doc, doc.querySelector('#dbRefresh'));
    const overlay = await openEdit();
    assert.equal(overlay.querySelector('[data-group="databaseName"]').hidden, false);
    overlay.querySelector('[data-field="databaseName"]').value = 'integration@example.com';
    await submit(overlay);
    assert.equal(saves().at(-1).databaseName, 'integration@example.com');
    assert.equal(stored.databaseName, 'integration@example.com');
});

test('칸을 비우고 저장하면 비워 보낸다 — 보이는 값이 곧 저장되는 값이다', async () => {
    await click(doc, doc.querySelector('#dbRefresh'));
    const overlay = await openEdit();
    overlay.querySelector('[data-field="databaseName"]').value = '';
    await submit(overlay);
    assert.equal(saves().at(-1).databaseName, null);
    assert.ok('databaseName' in saves().at(-1));
});
