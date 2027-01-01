// Purpose: boundary — the app↔host seam that replaces web_quvi's `/api/mcp-event/*` REST. The MCP Event screen and its folders still
// call get·post with web_quvi's address and body; each call goes out as the operator tool that reads or does the same thing (ReadQuFeed
// area eventConditions·eventSubscriptions and its view folders, EditQuFeed's ops on those areas, its op test for the preview and the
// condition test) and comes back as the `data` web_quvi's REST returned — the area's value, the folders as `{ folders, assign }`, an
// op's result taken out of the person's decision. Saved SQL's text comes from the chat screen's ListSavedSql, its DB Source from the
// area. A refused or declined call — and a condition test that could not run — rejects with the server's words. Whether MCP Event is
// on is whether ReadQuFeed lists the area.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
await host.connect();
const { createApi, mcpEventAvailable } = await import('../admin/core/mcp-event-api.js');
const api = createApi('/api/mcp-event');
const folders = createApi('/api/mcp-event/folders');

const read = (view, body) => ({ success: true, data: { view, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);

const VALUE = {
    approvalRequired: true, defaultSourceId: 3, sources: [{ universeSourceId: 3, label: 'warehouse' }],
    conditions: [{ id: 'c1', name: 'low_stock', state: 'ACTIVE', enabled: true }],
    savedSql: [{ id: 9, title: 'Low stock', universeSourceId: 3, shared: false, mine: true, sql: 'select 1 from stock where …' }]
};
const SUBS = { subscriptions: [{ id: 'sub_1', eventName: 'low_stock', mode: 'POLL' }], recipients: [{ name: 'ops-mail' }], conditions: [] };

beforeEach(() => {
    host.calls.length = 0;
    host.tools = {};
    host.tools.ReadQuFeed = (a) => a.view === 'folders'
        ? read('folders', { folders: [{ id: 'f1', name: 'Team', itemCount: 2, itemIds: ['c1', 'c2'] }, { id: 'f2', name: 'Empty', itemCount: 0, itemIds: [] }] })
        : read(a.area, { value: a.area === 'eventConditions' ? VALUE : SUBS });
});

test('목록 읽기는 ReadQuFeed 의 영역 값 — 조건은 값 그대로, 구독·받는 곳은 eventSubscriptions 의 그 칸', async () => {
    assert.deepEqual(await api.get('/conditions'), VALUE);
    assert.deepEqual(await api.get('/subscriptions'), SUBS.subscriptions);
    assert.deepEqual(await api.get('/recipients'), SUBS.recipients);
    assert.deepEqual(callsTo('ReadQuFeed'), [{ area: 'eventConditions' }, { area: 'eventSubscriptions' }, { area: 'eventSubscriptions' }]);
});

test('창으로 잘려 온 영역 몸은 끝까지 이어 읽어 푼다', async () => {
    const text = JSON.stringify({ value: VALUE });
    host.tools.ReadQuFeed = (a) => ({ success: true, data: a.offset
        ? { bodyText: text.slice(10) } : { bodyText: text.slice(0, 10), totalChars: text.length, nextOffset: 10 } });
    assert.deepEqual(await api.get('/conditions'), VALUE);
    assert.deepEqual(callsTo('ReadQuFeed'), [{ area: 'eventConditions' }, { area: 'eventConditions', offset: 10 }]);
});

test('폴더 — view folders 를 web_quvi 의 { folders, assign } 으로, 쓰기는 그 영역의 폴더 op 이고 답의 폴더로 다시 그린다', async () => {
    const shaped = { folders: [{ id: 'f1', name: 'Team' }, { id: 'f2', name: 'Empty' }], assign: { c1: 'f1', c2: 'f1' } };
    assert.deepEqual(await folders.get(''), shaped);
    assert.deepEqual(callsTo('ReadQuFeed'), [{ area: 'eventConditions', view: 'folders' }]);

    const after = { folders: [{ id: 'f1', name: 'Team', itemCount: 1, itemIds: ['c1'] }] };
    const ops = [];
    host.tools.EditQuFeed = (a) => { ops.push(a); return decided(after); };
    const expected = { folders: [{ id: 'f1', name: 'Team' }], assign: { c1: 'f1' } };
    assert.deepEqual(await folders.post('', { name: 'Team' }), expected);
    assert.deepEqual(await folders.post('/assign', { itemId: 'c1', folderId: 'f1' }), expected);
    assert.deepEqual(await folders.post('/assign', { itemId: 'c2', folderId: null }), expected);
    assert.deepEqual(await folders.post('/f1', { name: 'Team 2' }), expected);
    assert.deepEqual(await folders.post('/f1/delete', {}), expected);
    assert.deepEqual(ops, [
        { area: 'eventConditions', op: 'createFolder', values: { name: 'Team' } },
        { area: 'eventConditions', op: 'placeInFolder', values: { itemIds: ['c1'], folderId: 'f1' } },
        { area: 'eventConditions', op: 'placeInFolder', values: { itemIds: ['c2'] } },
        { area: 'eventConditions', op: 'renameFolder', id: 'f1', values: { name: 'Team 2' } },
        { area: 'eventConditions', op: 'deleteFolder', id: 'f1' }
    ]);

    // 넣기에서 거절된 항목은 web_quvi 의 넣기 실패처럼 reject — 화면은 옮긴 행을 되돌린다.
    host.tools.EditQuFeed = () => ({ success: true, data: { decidedBy: 'user1', decision: 'apply',
        result: { message: '0 of 1 items placed.', refused: ['gone'], refusedReason: 'not in this list', result: after } } });
    await assert.rejects(folders.post('/assign', { itemId: 'gone', folderId: 'f1' }), /not in this list/);
});

test('조건 요청 — 새 조건은 add(정의 칸과 memo), 고침은 update(켬/끔 없이), 켬/끔은 enable·disable, 삭제·승인·반려는 그 op', async () => {
    const ops = [];
    host.tools.EditQuFeed = (a) => { ops.push(a); return decided({ id: 'c9' }); };
    const definition = { name: 'low_stock', description: 'Low stock', sql: 'select 1', parameters: [{ name: 'min', type: 'NUMBER' }],
        everyMinutes: 10, cron: null, notifyOn: 'BECOMES_MET', keyColumn: null, payload: 'COUNT', enabled: true, universeSourceId: 3 };
    assert.deepEqual(await api.post('/conditions', { ...definition, memo: 'why' }), { id: 'c9' });
    await api.post('/conditions/c1', { ...definition, memo: null });
    await api.post('/conditions/c1/enabled', { enabled: false });
    await api.post('/conditions/c1/enabled', { enabled: true });
    await api.post('/conditions/c1/delete', {});
    await api.post('/conditions/c1/revisions/4/approve');
    await api.post('/conditions/c1/revisions/4/reject', {});
    const { enabled, ...withoutEnabled } = definition;
    assert.equal(enabled, true);
    assert.deepEqual(ops, [
        { area: 'eventConditions', op: 'add', values: { ...definition, memo: 'why' } },
        { area: 'eventConditions', op: 'update', id: 'c1', values: { ...withoutEnabled, memo: null } },
        { area: 'eventConditions', op: 'disable', id: 'c1' },
        { area: 'eventConditions', op: 'enable', id: 'c1' },
        { area: 'eventConditions', op: 'delete', id: 'c1' },
        { area: 'eventConditions', op: 'approve', id: 'c1', values: { revision: 4 } },
        { area: 'eventConditions', op: 'reject', id: 'c1', values: { revision: 4 } }
    ]);
});

test('미리보기·조건 시험은 op test(preview·query) — 정의 칸만 싣고(memo·arguments 는 빼고) 답의 result 를 돌려준다', async () => {
    const calls = [];
    host.tools.EditQuFeed = (a) => {
        calls.push(a);
        return { success: true, data: { area: a.area, test: a.test, result: a.test === 'preview'
            ? { descriptor: { name: 'low_stock' }, problem: null }
            : { ran: true, rowCount: 2, truncated: false, columns: ['id'], elapsedMs: 40 } } };
    };
    const form = { name: 'low_stock', sql: 'select 1', notifyOn: 'BECOMES_MET', memo: 'm', arguments: {} };
    assert.deepEqual(await api.post('/preview', form), { descriptor: { name: 'low_stock' }, problem: null });
    assert.equal((await api.post('/test', form)).rowCount, 2);
    const values = { name: 'low_stock', sql: 'select 1', notifyOn: 'BECOMES_MET' };
    assert.deepEqual(calls, [
        { area: 'eventConditions', op: 'test', test: 'preview', values },
        { area: 'eventConditions', op: 'test', test: 'query', values }
    ]);

    // 돌지 못한 조건 시험은 web_quvi 의 REST 실패처럼 그 까닭으로 reject.
    host.tools.EditQuFeed = () => ({ success: true, data: { area: 'eventConditions', test: 'query', result: { ran: false, failure: 'column x does not exist' } } });
    await assert.rejects(api.post('/test', form), /column x does not exist/);
});

test('구독 — 받는 곳으로 구독은 eventSubscriptions add, 끊기는 delete', async () => {
    const ops = [];
    host.tools.EditQuFeed = (a) => { ops.push(a); return decided({ id: 'sub_2' }); };
    await api.post('/subscriptions', { conditionId: 'c1', arguments: { min: '3' }, recipient: 'ops-mail' });
    await api.post('/subscriptions/sub_1/delete');
    assert.deepEqual(ops, [
        { area: 'eventSubscriptions', op: 'add', values: { conditionId: 'c1', arguments: { min: '3' }, recipient: 'ops-mail' } },
        { area: 'eventSubscriptions', op: 'delete', id: 'sub_1' }
    ]);
});

test('쓰기를 사람이 물렸거나 도구가 거절하면 그 말로 reject 한다', async () => {
    host.tools.EditQuFeed = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'The person declined.' } });
    await assert.rejects(api.post('/conditions/c1/enabled', { enabled: false }), /The person declined/);
    host.tools.EditQuFeed = () => host.toolError('A request is approved by an operator other than its requester');
    await assert.rejects(api.post('/conditions/c1/revisions/4/approve'), /other than its requester/);
    host.tools.ReadQuFeed = () => host.toolError('eventConditions is not on in this deployment');
    await assert.rejects(api.get('/conditions'), /not on in this deployment/);
    await assert.rejects(api.get('/unknown'), /No tool answers GET \/api\/mcp-event\/unknown/);
});

test('저장된 SQL — 본문·주인·때는 ListSavedSql(글로 온 봉투를 연다), 돌 DB Source 는 영역의 savedSql 에서', async () => {
    const items = [
        { id: 9, title: 'Low stock', sql: 'select 1\nfrom stock\nwhere qty < 3', shared: false, mine: true, sharedBy: null,
          createdAt: '2026-12-01T10:00:00', updatedAt: '2026-12-02T10:00:00' },
        { id: 10, title: 'Shared', sql: 'select 2', shared: true, mine: false, sharedBy: 'Kim', createdAt: '2026-12-01T10:00:00', updatedAt: null }
    ];
    host.tools.ListSavedSql = () => ({ content: [{ type: 'text', text: JSON.stringify({ success: true, data: { items, folders: null } }) }],
        isError: false, raw: true });
    assert.deepEqual(await api.get('/saved-sql'), [
        { id: 9, title: 'Low stock', sql: 'select 1\nfrom stock\nwhere qty < 3', universeSourceId: 3, shared: false, mine: true,
          ownerName: null, createdAt: '2026-12-01T10:00:00', updatedAt: '2026-12-02T10:00:00' },
        { id: 10, title: 'Shared', sql: 'select 2', universeSourceId: null, shared: true, mine: false, ownerName: 'Kim',
          createdAt: '2026-12-01T10:00:00', updatedAt: null }
    ]);
    assert.deepEqual(callsTo('ListSavedSql'), [{}]);
    assert.deepEqual(callsTo('ReadQuFeed'), [{ area: 'eventConditions' }]);
});

test('MCP Event 가 켜졌는가는 ReadQuFeed 의 영역 목록에 eventConditions 가 있는가 — 못 읽으면 꺼진 것으로 본다', async () => {
    host.tools.ReadQuFeed = () => ({ success: true, data: { areas: [{ area: 'triggers' }, { area: 'eventConditions' }] } });
    assert.equal(await mcpEventAvailable(), true);
    assert.deepEqual(callsTo('ReadQuFeed'), [{}]);
    host.tools.ReadQuFeed = () => ({ success: true, data: { areas: [{ area: 'triggers' }] } });
    assert.equal(await mcpEventAvailable(), false);
    host.tools.ReadQuFeed = () => host.toolError('refused');
    assert.equal(await mcpEventAvailable(), false);
});
