// Purpose: boundary — the app↔host seam that replaces web_quvi's `/api/admin/db-sources…` and `/api/list-folders/db-source…` REST. The
// DB Sources screen still calls apiGet/apiPost (and its folders createApi) with web_quvi's paths and bodies; each call goes out as the
// operator tool that reads or does the same thing (ReadResources areas dbSources·dbSourceExecuteAs·dbSourceWrites·dbSourceStatementRules·
// dbSourceResultRowCap and view folders, EditResources ops on them) and comes back as the `data` web_quvi's REST returned — ids as
// numbers, the Universes using a DB Source on its row, the saved row out of the person's decision with the catalog warning as its code,
// folders as `{ folders, assign }`. A save sends only what differs from the stored row and never a password value — the person types it
// on the card; a save with nothing to change puts up no card. A connection test runs at once and only for a stored DB Source.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
await host.connect();
const { apiGet, apiPost } = await import('../admin/core/db-sources-api.js');
const { createApi } = await import('../admin/core/list-folders-api.js');

const value = rows => ({ success: true, data: { body: { value: rows } } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'Applied', result } } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);

const STORED = { id: '7', label: 'sales · pg.example:5432', dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'pg.example', port: 5432,
    databaseName: 'sales', schemaName: 'public', sid: null, dbUserId: 'reader', dbUserPwSet: true, active: true, usedByUniverseIds: [3, 4] };
const AREAS = {
    dbSources: [STORED],
    dbSourceExecuteAs: [{ id: '7', label: STORED.label, enabled: true, roleTemplate: 'r_{{userId}}', lowercase: false }],
    dbSourceWrites: [{ id: '7', label: STORED.label, enabled: true }],
    dbSourceStatementRules: [{ id: '7', label: STORED.label, rules: ['select-star'] }],
    dbSourceResultRowCap: [{ id: '7', label: STORED.label, cap: 5000 }]
};

beforeEach(() => {
    host.calls.length = 0;
    host.tools = {
        ReadResources: a => value(AREAS[a.area]),
        EditResources: a => decided({ id: a.id || '8', ...a.values })
    };
});

test('목록은 ReadResources area dbSources 한 번 — id 는 수로, 쓰는 Universe 는 같은 행에서', async () => {
    const list = await apiGet('/db-sources?includeInactive=true');
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'dbSources' }]);
    assert.equal(list[0].id, 7);
    assert.deepEqual(list[0].universeIds, [3, 4]);
    assert.equal(list[0].label, STORED.label);

    // 몸이 길면 글 조각으로 잘려 오고, 끝까지 이어 읽는다.
    const text = JSON.stringify({ value: [{ ...STORED, usedByUniverseIds: undefined }] });
    host.tools.ReadResources = a => ({ success: true, data: a.offset ? { bodyText: text.slice(10), nextOffset: null }
        : { bodyText: text.slice(0, 10), nextOffset: 10 } });
    const cut = await apiGet('/db-sources?includeInactive=true');
    assert.equal(cut[0].universeIds, null, 'no usage on the row is unread, not none');
});

test('편집 창이 읽는 네 설정은 각 영역의 그 DB Source 행 — 못 읽은 Execute as subject 는 그 말로 거절한다', async () => {
    assert.deepEqual(await apiGet('/db-sources/7/execute-as'), { enabled: true, roleTemplate: 'r_{{userId}}', lowercase: false });
    assert.deepEqual(await apiGet('/db-sources/7/writes'), { enabled: true });
    assert.deepEqual(await apiGet('/db-sources/7/statement-rules'), { rules: ['select-star'] });
    assert.deepEqual(await apiGet('/db-sources/7/result-row-cap'), { cap: 5000 });
    assert.deepEqual(callsTo('ReadResources').map(a => a.area),
        ['dbSourceExecuteAs', 'dbSourceWrites', 'dbSourceStatementRules', 'dbSourceResultRowCap']);

    host.tools.ReadResources = () => value([{ id: '7', unreadable: 'stored setting is unreadable' }]);
    await assert.rejects(apiGet('/db-sources/7/execute-as'), /stored setting is unreadable/);
    await assert.rejects(apiGet('/db-sources/9/writes'), /no row for DB Source 9/);
});

test('만들기는 op add — 빈 칸은 싣지 않고, 비밀번호는 값 대신 카드에서 치라는 표식이다. 저장의 경고는 web_quvi 의 코드로', async () => {
    host.tools.EditResources = a => decided({ id: '8', ...a.values, warning: 'Saved, but databaseName (the catalog) is empty' });
    const saved = await apiPost('/db-sources', { dbType: 'POSTGRESQL', connectionType: 'PROXY', host: 'https://gw.example.com', port: null,
        databaseName: null, schemaName: '', sid: null, dbUserId: 'svc', dbUserPw: true });
    assert.deepEqual(callsTo('EditResources'), [{ area: 'dbSources', op: 'add',
        values: { dbType: 'POSTGRESQL', connectionType: 'PROXY', host: 'https://gw.example.com', dbUserId: 'svc', dbUserPw: { secret: true } } }]);
    assert.equal(saved.id, 8);
    assert.deepEqual(saved.warnings, ['CATALOG_UNQUALIFIED']);
    assert.equal('warning' in saved, false);

    host.calls.length = 0;
    await apiPost('/db-sources', { dbType: 'DUCKDB', databaseName: '/data/x.duckdb', dbUserPw: false });
    assert.deepEqual(callsTo('EditResources')[0].values, { dbType: 'DUCKDB', databaseName: '/data/x.duckdb' });
});

test('연결 저장은 지금 저장된 행과 다른 칸만 op update 로 — 비운 칸은 null, 바뀐 것이 없으면 카드를 세우지 않는다', async () => {
    const form = { dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'pg2.example', port: 5432, databaseName: 'sales', schemaName: null,
        sid: null, dbUserId: 'reader', dbUserPw: false, executeAsEnabled: true };
    await apiPost('/db-sources/7', form);
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'dbSources' }]);
    assert.deepEqual(callsTo('EditResources'), [{ area: 'dbSources', op: 'update', id: '7', values: { host: 'pg2.example', schemaName: null } }]);

    host.calls.length = 0;
    const same = { ...form, host: 'pg.example', schemaName: 'public', port: '5432' };
    assert.equal(await apiPost('/db-sources/7', same), null);
    assert.deepEqual(callsTo('EditResources'), []);

    // 비밀번호만 새로 치는 저장도 카드다 — 칸은 바뀌지 않았다.
    await apiPost('/db-sources/7', { ...same, dbUserPw: true });
    assert.deepEqual(callsTo('EditResources'), [{ area: 'dbSources', op: 'update', id: '7', values: { dbUserPw: { secret: true } } }]);
});

test('Execute as subject 는 바뀐 칸만 — 끄면 enabled 하나, 켜 둔 채면 바뀐 틀·소문자만, 그대로면 카드 없이', async () => {
    const post = body => apiPost('/db-sources/7/execute-as', body);
    const edits = () => callsTo('EditResources');
    await post({ enabled: false, roleTemplate: 'r_{{userId}}', lowercase: false });
    await post({ enabled: true, roleTemplate: 'x_{{userId}}', lowercase: true });
    assert.equal(await post({ enabled: true, roleTemplate: 'r_{{userId}}', lowercase: false }), null);
    assert.deepEqual(edits(), [
        { area: 'dbSourceExecuteAs', op: 'update', id: '7', values: { enabled: false } },
        { area: 'dbSourceExecuteAs', op: 'update', id: '7', values: { roleTemplate: 'x_{{userId}}', lowercase: true } }
    ]);

    host.calls.length = 0;
    host.tools.ReadResources = () => value([{ id: '7', enabled: false, roleTemplate: null, lowercase: false }]);
    assert.equal(await post({ enabled: false, roleTemplate: '{{userId}}', lowercase: false }), null, 'off stays off: nothing to send');
    await post({ enabled: true, roleTemplate: '{{userId}}', lowercase: false });
    assert.deepEqual(edits(), [{ area: 'dbSourceExecuteAs', op: 'update', id: '7',
        values: { enabled: true, roleTemplate: '{{userId}}', lowercase: false } }]);
});

test('쓰기·statement rule·결과 행 상한·활성 토글은 각 영역의 op 하나', async () => {
    await apiPost('/db-sources/7/writes', { enabled: false });
    await apiPost('/db-sources/7/statement-rules', { rules: [] });
    await apiPost('/db-sources/7/result-row-cap', { cap: null });
    await apiPost('/db-sources/7/deactivate', {});
    const activated = await apiPost('/db-sources/7/activate', {});
    assert.deepEqual(callsTo('EditResources'), [
        { area: 'dbSourceWrites', op: 'update', id: '7', values: { enabled: false } },
        { area: 'dbSourceStatementRules', op: 'update', id: '7', values: { rules: [] } },
        { area: 'dbSourceResultRowCap', op: 'update', id: '7', values: { cap: null } },
        { area: 'dbSources', op: 'disable', id: '7' },
        { area: 'dbSources', op: 'enable', id: '7' }
    ]);
    assert.equal(activated.id, 7);
});

test('사람이 카드를 물리면 그 말로 거절한다', async () => {
    host.tools.EditResources = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Cancelled on the card.' } });
    await assert.rejects(apiPost('/db-sources/7/writes', { enabled: false }), /Cancelled on the card\./);
});

test('연결 시험은 저장된 DB Source 에 op test — 바꾼 칸만 싣고 비밀번호는 싣지 않으며, 결과를 web_quvi 의 시험 결과로', async () => {
    host.tools.EditResources = a => ({ success: true, data: { area: a.area, test: a.test,
        result: { dbSource: STORED.label, connected: false, elapsedMs: 2103, failure: 'ORA-12541: TNS:no listener' } } });
    const form = { dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'pg.example', port: 5433, databaseName: 'sales',
        schemaName: 'public', sid: null, dbUserId: 'reader', dbUserPw: true, writesEnabled: true, resultRowCap: 10 };
    const failed = await apiPost('/db-sources/test?id=7', form);
    assert.deepEqual(callsTo('EditResources'), [{ area: 'dbSources', op: 'test', test: 'connection', id: '7', values: { port: 5433 } }]);
    assert.deepEqual(failed, { ok: false, latencyMs: 2103, message: 'ORA-12541: TNS:no listener', warning: undefined });

    host.tools.EditResources = () => ({ success: true, data: { area: 'dbSources', test: 'connection',
        result: { connected: true, elapsedMs: 12, note: 'select 1', warning: 'no catalog' } } });
    assert.deepEqual(await apiPost('/db-sources/test?id=7', { ...form, port: 5432 }),
        { ok: true, latencyMs: 12, message: 'select 1', warning: 'no catalog' });
    assert.equal('values' in callsTo('EditResources')[1], false, 'nothing changed: the stored row as it is');

    host.calls.length = 0;
    await assert.rejects(apiPost('/db-sources/test', form));
    assert.deepEqual(callsTo('EditResources'), []);
});

test('폴더는 ReadResources view folders 와 EditResources 의 폴더 op — 도구의 itemIds 를 web_quvi 의 assign 으로', async () => {
    const folders = { folders: [{ id: 'f1', name: 'Team', itemCount: 2, itemIds: ['7', '9'] }, { id: 'f2', name: 'Ops', itemCount: 0, itemIds: [] }] };
    host.tools.ReadResources = a => ({ success: true, data: { view: a.view, body: folders } });
    host.tools.EditResources = () => decided(folders);
    const api = createApi('/api/list-folders/db-source');
    const shaped = { folders: [{ id: 'f1', name: 'Team' }, { id: 'f2', name: 'Ops' }], assign: { 7: 'f1', 9: 'f1' } };
    assert.deepEqual(await api.get(''), shaped);
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'dbSources', view: 'folders' }]);

    assert.deepEqual(await api.post('', { name: 'New' }), shaped);
    await api.post('/f1', { name: 'Renamed' });
    await api.post('/f1/delete', {});
    await api.post('/assign', { itemId: '7', folderId: 'f2' });
    await api.post('/assign', { itemId: '7', folderId: null });
    assert.deepEqual(callsTo('EditResources'), [
        { area: 'dbSources', op: 'createFolder', values: { name: 'New' } },
        { area: 'dbSources', op: 'renameFolder', id: 'f1', values: { name: 'Renamed' } },
        { area: 'dbSources', op: 'deleteFolder', id: 'f1' },
        { area: 'dbSources', op: 'placeInFolder', values: { itemIds: ['7'], folderId: 'f2' } },
        { area: 'dbSources', op: 'placeInFolder', values: { itemIds: ['7'] } }
    ]);

    await assert.rejects(createApi('/api/list-folders/user').get(''), /No tool answers/);
});
