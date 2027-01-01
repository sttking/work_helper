// Purpose: incident — 2026-11 새 DB Source 창이 PostgreSQL·JDBC 연결을 고른 채로도 Host 옆 i 에 Snowflake 전용 안내를 보였다(#7747).
// Host 의 i 는 고른 연결 방식·DB 종류에 맞는 안내만 싣는다: PROXY 면 gateway 주소, 직결 Snowflake 면 account 식별자, 그 밖의 직결은 없다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 앱의 비밀번호 칸은 「확인 카드에서 입력」 켬/끔이라 그 i 는 칸의 뜻 뒤에 그 말을
// 잇는다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { dbSourcesPage, click, dialog } from './db-sources-page.mjs';

const { doc } = await dbSourcesPage();

// 창은 닫힐 때까지 끝나지 않는다 — 기다리지 않고 연 채로 둔다.
await click(doc, doc.querySelector('#dbCreate'));
const overlay = dialog(doc);

function choose(key, value) {
    const select = overlay.querySelector(`[data-field="${key}"]`);
    select.value = value;
    doc.dispatch('change', select);
}

function hostTip() {
    const tip = overlay.querySelector('[data-group="host"] .info-tip');
    return tip ? tip.textContent : null;
}

const ON_CARD = ' resources.db.password.onCard';

test('새 창의 기본 조합(PostgreSQL · JDBC 연결)에서는 Host 에 다른 종류 전용 안내가 없다', () => {
    assert.ok(overlay, 'create dialog opened');
    assert.equal(hostTip(), null);
});

test('직결 Snowflake 면 account 식별자를, PROXY 로 바꾸면 gateway 주소를 안내한다', () => {
    choose('dbType', 'SNOWFLAKE');
    assert.equal(hostTip(), 'resources.db.snowflake.host.hint');
    choose('connectionType', 'PROXY');
    assert.equal(hostTip(), 'resources.db.proxy.host.hint');
});

test('PROXY 는 종류와 무관하게 gateway 주소이고, 직결로 돌리면 그 종류의 안내로 돌아간다', () => {
    choose('dbType', 'BIGQUERY');
    assert.equal(hostTip(), 'resources.db.proxy.host.hint');
    choose('connectionType', 'JDBC');
    assert.equal(hostTip(), 'resources.db.bigquery.host.hint');
    choose('dbType', 'MYSQL');
    assert.equal(hostTip(), null);
});

test('직결 Salesforce 면 Host 는 instance 주소이고 쓰지 않는 Port·Schema 칸은 숨고 사용자 이름 칸은 선다', () => {
    const hidden = key => overlay.querySelector(`[data-group="${key}"]`).hidden;
    choose('dbType', 'SALESFORCE');
    assert.equal(hostTip(), 'resources.db.salesforce.instance.hint');
    assert.deepEqual(['port', 'databaseName', 'schemaName'].map(hidden), [true, false, true]);
    choose('connectionType', 'PROXY');
    assert.equal(hostTip(), 'resources.db.proxy.host.hint');
    assert.deepEqual(['port', 'databaseName', 'schemaName'].map(hidden), [false, false, false]);
    choose('connectionType', 'JDBC');
});

test('Salesforce 의 사용자 이름 칸은 늘 서고, 채우면 비밀번호 칸이 개인 키 파일이 된다', () => {
    const hidden = key => overlay.querySelector(`[data-group="${key}"]`).hidden;
    const tipOf = key => overlay.querySelector(`[data-group="${key}"] .info-tip`)?.textContent ?? null;
    choose('dbType', 'SALESFORCE');
    assert.equal(overlay.querySelector('[data-group="salesforceAuth"]'), null);
    assert.equal(hidden('databaseName'), false);
    assert.equal(tipOf('dbUserPw'), 'resources.db.salesforce.clientSecret.hint' + ON_CARD);
    const name = overlay.querySelector('[data-field="databaseName"]');
    name.value = 'integration@example.com';
    doc.dispatch('change', name);
    assert.equal(tipOf('dbUserPw'), 'resources.db.salesforce.keyFile.hint' + ON_CARD);
    name.value = '';
    doc.dispatch('change', name);
    assert.equal(tipOf('dbUserPw'), 'resources.db.salesforce.clientSecret.hint' + ON_CARD);
    choose('dbType', 'POSTGRESQL');
});
