// Purpose: boundary — the app↔host seam that replaces web_quvi's `/api/query-guard/*` REST. The Query Guard screens still call
// fetchJson with web_quvi's address, method and body; each call goes out as the operator tool that reads or does the same thing
// (ReadResources area queryGuard views, EditResources area queryGuard ops, ReadUniverses/ReadVersions for the DB
// Sources) and comes back as the `data` web_quvi's REST returned — a windowed body read to its end, the button's controller data
// taken out of the person's decision, the tool's different shapes put back into the screen's. A refused or declined call rejects
// with the server's words; a file is read in the frame, first column only, with the sheet's row numbers kept. What left the app for
// chat (trial runs, the Bench, starting and stopping the cycle's measurement, Guard Rule editing) is answered by no tool here.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
await host.connect();
const { fetchJson, postForm } = await import('../admin/query-guard/core/query-guard-helpers.js');

const read = (view, body) => ({ success: true, data: { view, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const post = body => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

beforeEach(() => {
    host.calls.length = 0;
    host.tools = {};
});

test('DB Source — 기본은 Universe 의 첫 소스, 목록은 그 Universe 의 소스, 이름 카탈로그는 ReadUniverses view dbSources 한 번', async () => {
    const sources = [{ universeSourceId: 1, dbConnectionId: 7, label: 'warehouse' }, { universeSourceId: 2, dbConnectionId: 9, label: 'ops' }];
    host.tools.ReadVersions = () => read('main', { universeId: 42 });
    host.tools.ReadUniverses = (a) => a.view === 'sources' ? read('sources', sources)
        : read('dbSources', [{ dbSourceId: 7, label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'JDBC' }]);
    assert.deepEqual(await fetchJson('/api/query-guard/current-connection'), { id: 7 });
    assert.deepEqual(await fetchJson('/api/query-guard/connections'), sources);
    assert.deepEqual(await fetchJson('/api/db-connections?page=0&size=100'),
        { content: [{ id: 7, label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'JDBC' }], last: true, totalElements: 1 });
    assert.deepEqual(callsTo('ReadUniverses'), [{ view: 'sources', universeId: 42 }, { view: 'sources', universeId: 42 }, { view: 'dbSources' }]);

    host.tools.ReadUniverses = () => read('sources', []);
    assert.deepEqual(await fetchJson('/api/query-guard/current-connection'), {});
});

test('읽기는 ReadResources area queryGuard 의 view 로 — 주소의 조건이 filters 가 되고 빈 조건은 싣지 않는다', async () => {
    host.tools.ReadResources = (a) => read(a.view, { view: a.view, filters: a.filters || null });
    const cases = [
        ['/api/query-guard/pool/summary?dbConnectionId=7', 'poolSummary', { dbConnectionId: 7 }],
        ['/api/query-guard/sql?state=SAFE&page=0&size=20&dbConnectionId=7&sort=changed,desc', 'sqls',
            { state: 'SAFE', dbConnectionId: 7, sort: 'changed,desc', page: 0, size: 20 }],
        ['/api/query-guard/sql?state=BLOCKED&page=2&size=20', 'sqls', { state: 'BLOCKED', page: 2, size: 20 }],
        ['/api/query-guard/sql/15', 'sql', { sqlId: 15 }],
        ['/api/query-guard/schedule', 'schedule', null],
        ['/api/query-guard/schedule/cycles?page=0&size=30', 'cycles', { page: 0, size: 30 }],
        ['/api/query-guard/schedule/runs/31/detail', 'step', { stepId: 31 }],
        ['/api/query-guard/gate/logs?page=1&size=20&verdict=BLOCK&dbConnectionId=7&sort=time,asc', 'gateLogs',
            { dbConnectionId: 7, verdict: 'BLOCK', sort: 'time,asc', page: 1, size: 20 }],
        ['/api/query-guard/gate/logs?page=0&size=20', 'gateLogs', { page: 0, size: 20 }]
    ];
    for (const [url, view, filters] of cases) {
        assert.deepEqual(await fetchJson(url), { view, filters }, url);
    }
    for (const [path, body, view, filters] of [
        ['/api/query-guard/similarity/search', { dbConnectionId: 7, sql: 'select 1', k: 10, threshold: 0.4 }, 'similarity',
            { dbConnectionId: 7, sql: 'select 1', k: 10, threshold: 0.4 }],
        ['/api/query-guard/similarity/search', { dbConnectionId: 7, sql: 'select 1', k: 10 }, 'similarity', { dbConnectionId: 7, sql: 'select 1', k: 10 }]
    ]) {
        assert.deepEqual(await fetchJson(path, post(body)), { view, filters }, path);
    }
    assert.ok(callsTo('ReadResources').every(a => a.area === 'queryGuard'));
});

test('사이클의 요약과 단계는 view cycle 한 번의 두 칸이다 — web_quvi 의 두 주소가 각자 제 칸을 받는다', async () => {
    host.tools.ReadResources = (a) => read('cycle', { summary: { runId: a.filters.runId, status: 'DONE' }, steps: [{ id: 1 }, { id: 2 }] });
    assert.deepEqual(await fetchJson('/api/query-guard/schedule/cycles/' + encodeURIComponent('run 1')), { runId: 'run 1', status: 'DONE' });
    assert.deepEqual(await fetchJson('/api/query-guard/schedule/runs/' + encodeURIComponent('run 1')), [{ id: 1 }, { id: 2 }]);
    assert.deepEqual(callsTo('ReadResources').map(a => a.filters), [{ runId: 'run 1' }, { runId: 'run 1' }]);
});

test('창으로 잘린 몸은 nextOffset 을 따라 끝까지 읽어 한 덩어리로 준다', async () => {
    const whole = JSON.stringify({ content: [{ id: 1, sql: 'x'.repeat(40) }], totalElements: 1, totalPages: 1 });
    host.tools.ReadResources = (a) => {
        const from = a.offset || 0;
        const to = Math.min(whole.length, from + 25);
        return { success: true, data: { view: 'sqls', bodyText: whole.slice(from, to), nextOffset: to < whole.length ? to : null } };
    };
    assert.deepEqual(await fetchJson('/api/query-guard/sql?state=SAFE&page=0&size=20'), JSON.parse(whole));
    const calls = callsTo('ReadResources');
    assert.ok(calls.length > 2);
    assert.deepEqual(calls[1], { area: 'queryGuard', view: 'sqls', filters: { state: 'SAFE', page: 0, size: 20 }, offset: 25 });
});

test('차단 기준 — 읽기는 영역의 값에서 그 DB Source 의 행, 저장은 op update 로 null(배포 기본값으로)까지 그대로 보낸다', async () => {
    const row = { dbConnectionId: 9, similarityBlockThreshold: 0.4, similarityBlockThresholdOverridden: true, minSafePoolSize: 20,
        minSafePoolSizeOverridden: false, defaults: { similarityBlockThreshold: 0.35, minSafePoolSize: 20 } };
    host.tools.ReadResources = () => read('queryGuard', { ops: ['update'], value: [{ dbConnectionId: 7 }, row] });
    assert.deepEqual(await fetchJson('/api/query-guard/connection-setting/9'), row);
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'queryGuard' }]);
    await assert.rejects(fetchJson('/api/query-guard/connection-setting/3'), /DB Source 3/);

    host.tools.EditResources = () => decided(Object.assign({}, row, { similarityBlockThreshold: 0.35 }));
    const saved = await fetchJson('/api/query-guard/connection-setting/9', post({ similarityBlockThreshold: null, minSafePoolSize: 30 }));
    assert.equal(saved.similarityBlockThreshold, 0.35);
    assert.deepEqual(callsTo('EditResources'), [{ area: 'queryGuard', op: 'update', id: '9',
        values: { similarityBlockThreshold: null, minSafePoolSize: 30 } }]);
});

test('Pool 의 조작 — 직접 등록은 inject, demote·requeue 는 그 SQL 의 id, 지우기는 하나든 여럿이든 sqlIds 로 한 번', async () => {
    host.tools.EditResources = (a) => decided(a.op === 'inject' ? { id: 11, state: 'SAFE', outcome: 'CREATED' }
        : a.op === 'delete' ? { deleted: a.values.sqlIds.length } : null);
    assert.deepEqual(await fetchJson('/api/query-guard/sql/inject', post({ dbConnectionId: 7, sql: 'select 1' })),
        { id: 11, state: 'SAFE', outcome: 'CREATED' });
    assert.equal(await fetchJson('/api/query-guard/sql/11/demote', post({})), null);
    await fetchJson('/api/query-guard/sql/12/requeue', post({ note: 'retry' }));
    assert.deepEqual(await fetchJson('/api/query-guard/sql/11/delete', post({})), { deleted: 1 });
    assert.deepEqual(await fetchJson('/api/query-guard/sql/bulk/delete', post({ ids: [3, 4] })), { deleted: 2 });
    assert.deepEqual(callsTo('EditResources'), [
        { area: 'queryGuard', op: 'inject', values: { dbConnectionId: 7, sqls: ['select 1'] } },
        { area: 'queryGuard', op: 'demote', id: '11' },
        { area: 'queryGuard', op: 'requeue', id: '12', values: { note: 'retry' } },
        { area: 'queryGuard', op: 'delete', values: { sqlIds: [11] } },
        { area: 'queryGuard', op: 'delete', values: { sqlIds: [3, 4] } }
    ]);
});

function sheetForm(name, text, dbConnectionId) {
    const form = new FormData();
    form.append('file', new File([text], name));
    if (dbConnectionId != null) form.append('dbConnectionId', dbConnectionId);
    return form;
}

test('일괄 등록 — 파일의 첫 열을 frame 이 읽어 sqls 로 보내고, 걸러진 줄은 시트의 행 번호로 되돌린다', async () => {
    host.tools.EditResources = () => decided({ injectedIds: [21], skipped: [{ line: 2, reason: 'not a SELECT' }], created: 1,
        promoted: 0, alreadySafe: 0, duplicateInFile: 0 });
    const csv = 'sql,note\nselect 1,a\n\n,blank\n  delete from t  ,b\n';
    const res = await postForm('/api/query-guard/sql/inject/bulk', sheetForm('seed.csv', csv, 7));
    assert.deepEqual(callsTo('EditResources'), [{ area: 'queryGuard', op: 'inject', values: { dbConnectionId: 7, sqls: ['select 1', 'delete from t'] } }]);
    assert.deepEqual(res.skipped, [{ line: 5, reason: 'not a SELECT' }]);
    assert.equal(res.created, 1);
});

test('일괄 등록 — SQL 이 하나뿐이면 도구가 단건 등록으로 답한다 — 화면이 읽는 일괄의 모양으로 옮긴다', async () => {
    host.tools.EditResources = () => decided({ id: 30, state: 'SAFE', outcome: 'ALREADY_SAFE' });
    assert.deepEqual(await postForm('/api/query-guard/sql/inject/bulk', sheetForm('one.csv', 'sql\nselect 1\n', 7)),
        { injectedIds: [30], skipped: [], created: 0, promoted: 0, alreadySafe: 1, duplicateInFile: 0 });
});

test('파일을 읽지 못하면 부르지 않고 web_quvi 서버의 말로 거절한다 — SQL 이 없는 파일·.xls·모르는 형식', async () => {
    host.tools.EditResources = () => { throw new Error('must not be called'); };
    await assert.rejects(postForm('/api/query-guard/sql/inject/bulk', sheetForm('empty.csv', 'sql\n\n', 7)), { message: 'error.NO_SQL_IN_FILE' });
    await assert.rejects(postForm('/api/query-guard/sql/inject/bulk', sheetForm('old.xls', 'x', 7)), { message: 'query_guard.file.xlsNotRead' });
    await assert.rejects(postForm('/api/query-guard/sql/inject/bulk', sheetForm('a.txt', 'x', 7)),
        { message: 'error.UNSUPPORTED_SHEET_FORMAT' });
    assert.deepEqual(callsTo('EditResources'), []);
});

// Bench·실측·사이클 시작/중지·Guard Rule 편집은 앱에 없다 — 채팅에서 agent 가 같은 도구로 한다. 그 web_quvi 주소는 아무 도구도
// 부르지 않고 거절된다.
test('앱에서 뺀 일(실측·Bench·사이클 시작/중지·Bench 파일 읽기·Guard Rule 편집)의 주소는 도구를 부르지 않고 거절한다', async () => {
    host.tools.EditResources = () => { throw new Error('must not be called'); };
    host.tools.ReadResources = () => { throw new Error('must not be called'); };
    for (const path of ['similarity/trial-run', 'similarity/trial-run/cancel', 'similarity/bench/pool-candidates',
        'similarity/bench/load-set', 'similarity/bench/load-set/progress', 'similarity/bench/load-set/cancel',
        'similarity/bench/bank-status', 'similarity/bench/probe', 'schedule/run-full', 'schedule/run-step/execute/cancel',
        'rules', 'rules/try', 'rules/5', 'rules/5/delete']) {
        await assert.rejects(fetchJson('/api/query-guard/' + path, post({ dbConnectionId: 7, sql: 'select 1' })), /No tool answers POST/, path);
    }
    for (const path of ['rules?dbConnectionId=7', 'rules/parse?condition=forbid']) {
        await assert.rejects(fetchJson('/api/query-guard/' + path), /No tool answers GET/, path);
    }
    await assert.rejects(postForm('/api/query-guard/similarity/bench/parse-file', sheetForm('set.csv', 'sql\nselect 1\n')), /No tool answers POST/);
    assert.deepEqual(host.calls, []);
});

test('거절은 서버의 말로, 사람이 물린 카드는 그 말로 reject 한다', async () => {
    host.tools.ReadResources = () => host.toolError('view gateLogs: verdict must be one of [PASS, BLOCK, PASS_IMMATURE, PASS_NO_BASELINE]');
    await assert.rejects(fetchJson('/api/query-guard/gate/logs?page=0&size=1&verdict=RULE_BLOCK&dbConnectionId=7'),
        { message: 'view gateLogs: verdict must be one of [PASS, BLOCK, PASS_IMMATURE, PASS_NO_BASELINE]' });
    host.tools.EditResources = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Nothing was written — the person declined.' } });
    await assert.rejects(fetchJson('/api/query-guard/sql/11/demote', post({})), { message: 'Nothing was written — the person declined.' });
    host.tools.EditResources = () => ({ success: true, data: { applied: false, message: 'No one could be asked; nothing was written.' } });
    await assert.rejects(fetchJson('/api/query-guard/sql/12/requeue', post({})), { message: 'No one could be asked; nothing was written.' });
    await assert.rejects(fetchJson('/api/query-guard/nowhere'), /No tool answers GET \/api\/query-guard\/nowhere/);
});
