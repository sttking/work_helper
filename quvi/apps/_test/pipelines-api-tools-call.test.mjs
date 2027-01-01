// Purpose: boundary — the app↔host seam that replaces web_quvi's `/api/admin/pipelines/*` REST (and the form's `/db-sources` and
// `/universes`). The Pipelines screens still call apiGet·apiPost with web_quvi's path and body; each call goes out as the operator tool
// that reads or does the same thing (ReadPipelines read·id·views, EditPipelines ops, PreviewPipeline, ReadResources areas dbSources
// and dbSourceWrites, ReadUniverses view universes) and comes back as the `data` web_quvi's REST returned — ids as numbers, a cut-down
// last run read in full, a Pipeline's upstream, Operator, notification, freshness, Streams and Objects as the tool carries them, a save
// carrying only the fields the tool takes and the source key never as a value. A refused or declined
// call rejects with the server's words; the file upload, which no tool takes, is answered by none.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
await host.connect();
const { apiGet, apiPost, savedFields } = await import('../admin/core/pipelines-api.js');

const read = (view, body) => ({ success: true, data: { view, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const FIELDS = ['name', 'sourceKind', 'targetDbSourceId', 'targetSchema', 'scheduleCron', 'upstreamPipelineId', 'operatorUserId',
    'notification', 'freshnessMinutes', 'enabled', 'definition', 'sourceKey', 'runId', 'stream', 'from', 'to'].map(name => ({ name }));

beforeEach(() => {
    host.calls.length = 0;
    host.tools = {};
});

test('목록은 ReadPipelines 한 번 — id 는 숫자로, 저장이 받는 칸은 그 읽기의 fields 로', async () => {
    host.tools.ReadPipelines = () => read('pipelines', { fields: FIELDS, value: [
        { id: '7', name: 'orders', state: 'FAILED', lastRun: { id: '31', state: 'FAILED', replayOfRunId: '30' } }] });
    assert.deepEqual(await apiGet('/pipelines'),
        [{ id: 7, name: 'orders', state: 'FAILED', lastRun: { id: 31, state: 'FAILED', replayOfRunId: 30 } }]);
    assert.deepEqual(callsTo('ReadPipelines'), [{}]);
    assert.deepEqual([...await savedFields()], FIELDS.map(f => f.name));
    assert.equal(callsTo('ReadPipelines').length, 1, 'the fields come with the list read');
});

test('한 Pipeline 은 ReadPipelines id — 줄여 실린 마지막 실행은 view run 으로 온전히, 앞 Pipeline·Operator·알림·신선도·Stream·Object 는 도구의 것 그대로', async () => {
    const streams = [{ table: 'orders', syncMode: 'INCREMENTAL_DEDUP', keyColumns: ['id'], cursorColumn: 'updated', columnCount: 3,
        notLoadedCount: 1, encryptedCount: 1, cursor: '2026-11-30', addedFields: ['volume'], widened: {}, generations: ['2026-12-01T00:00:00Z'],
        adoptTable: false }];
    const notification = { universeId: 3, recipient: 'ops@example.com', onFailure: true };
    const objects = [{ id: '4', pipelineId: '7', dbSourceId: 2, kind: 'TABLE', streamTable: 'orders', present: true, rowCount: 120,
        lastLoadAt: '2026-12-01T00:00:00Z', setAsideAt: null }];
    host.tools.ReadPipelines = (a) => a.view === 'run'
        ? read('run', { id: 31, state: 'FAILED', rowsFetched: 10, rowsQuarantined: 2, streams: [] })
        : read('pipelines', { id: a.id, detail: { id: '7', name: 'orders', lastRun: { id: '31', state: 'FAILED' }, upstreamPipelineId: '4',
            upstreamPipelineName: 'rates', operatorUserId: 'user1', notification, freshnessMinutes: 60, minutesSinceSuccess: 90, stale: true,
            streams, runs: [{ id: '31' }], objects } });
    const view = await apiGet('/pipelines/7');
    assert.deepEqual(callsTo('ReadPipelines'), [{ id: '7' }, { view: 'run', filters: { pipelineId: 7, runId: 31 } }]);
    assert.equal(view.id, 7);
    assert.deepEqual(view.lastRun, { id: 31, state: 'FAILED', rowsFetched: 10, rowsQuarantined: 2, streams: [] });
    assert.deepEqual(view.runs, [{ id: 31 }]);
    assert.deepEqual(view.objects, [{ id: 4, pipelineId: 7, dbSourceId: 2, kind: 'TABLE', streamTable: 'orders', present: true, rowCount: 120,
        lastLoadAt: '2026-12-01T00:00:00Z', setAsideAt: null }]);
    assert.deepEqual(view.streams, streams);
    assert.equal(view.upstreamPipelineId, 4, 'a Pipeline id is a number as web_quvi\'s REST gave it');
    assert.equal(view.upstreamPipelineName, 'rates');
    assert.equal(view.operatorUserId, 'user1');
    assert.deepEqual(view.notification, notification);
    assert.equal(view.freshnessMinutes, 60);
    assert.equal(view.minutesSinceSuccess, 90);
    assert.equal(view.stale, true);

    host.calls.length = 0;
    host.tools.ReadPipelines = (a) => read('pipelines', { id: a.id, detail: { id: '7', lastRun: { id: '31', rowsFetched: 1 }, streams: [],
        notification: null } });
    const full = await apiGet('/pipelines/7');
    assert.deepEqual(callsTo('ReadPipelines'), [{ id: '7' }], 'a full last run is not read again');
    assert.equal(full.notification, null);
});

test('실행 기록·격리된 행·만든 것은 ReadPipelines 의 view — 주소의 조건이 filters 가 되고 빈 조건은 싣지 않는다', async () => {
    host.tools.ReadPipelines = (a) => {
        if (a.view === 'runs') return read('runs', { items: [{ id: 31, replayOfRunId: 30 }], total: 1, page: 0, size: 20 });
        if (a.view === 'quarantine') return read('quarantine', [{ id: 1, streamTable: 'orders' }]);
        return read('objects', { count: 1, items: [{ id: '4', pipelineId: null, dbSourceId: 2 }] });
    };
    assert.deepEqual(await apiGet('/pipelines/7/runs?page=1&size=20&state=FAILED&from=2026-12-01'),
        { items: [{ id: 31, replayOfRunId: 30 }], total: 1, page: 0, size: 20 });
    await apiGet('/pipelines/7/runs?size=50');
    assert.deepEqual(await apiGet('/pipelines/7/runs/31/quarantine?stream=orders'), [{ id: 1, streamTable: 'orders' }]);
    await apiGet('/pipelines/7/runs/31/quarantine');
    await apiGet('/pipelines/7/runs/31');
    assert.deepEqual(await apiGet('/pipelines/objects'), [{ id: 4, pipelineId: null, dbSourceId: 2 }]);
    assert.deepEqual(callsTo('ReadPipelines'), [
        { view: 'runs', filters: { pipelineId: 7, state: 'FAILED', from: '2026-12-01', page: 1, size: 20 } },
        { view: 'runs', filters: { pipelineId: 7, size: 50 } },
        { view: 'quarantine', filters: { pipelineId: 7, runId: 31, stream: 'orders' } },
        { view: 'quarantine', filters: { pipelineId: 7, runId: 31 } },
        { view: 'run', filters: { pipelineId: 7, runId: 31 } },
        { view: 'objects' }]);
});

test('고르기 칸 — DB Source 는 area dbSources 에 dbSourceWrites 의 쓰기 켬을 얹고, Universe 는 ReadUniverses view universes', async () => {
    host.tools.ReadResources = (a) => read(a.area, { value: a.area === 'dbSources'
        ? [{ id: '1', label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'DIRECT', active: true },
            { id: '2', label: 'gateway', dbType: 'POSTGRESQL', connectionType: 'PROXY', active: false }]
        : [{ id: '1', enabled: true }, { id: '2', enabled: false }] });
    host.tools.ReadUniverses = () => read('universes', [{ universeId: 3, name: 'Sales' }]);
    assert.deepEqual(await apiGet('/db-sources?includeInactive=true'), [
        { id: 1, label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'DIRECT', active: true, writesEnabled: true },
        { id: 2, label: 'gateway', dbType: 'POSTGRESQL', connectionType: 'PROXY', active: false, writesEnabled: false }]);
    assert.deepEqual(await apiGet('/universes'), [{ universeId: 3, name: 'Sales' }]);
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'dbSources' }, { area: 'dbSourceWrites' }]);
    assert.deepEqual(callsTo('ReadUniverses'), [{ view: 'universes' }]);
});

test('저장은 EditPipelines op add·update — 도구가 받는 칸만, 원천 키는 값이 아니라 카드에서 넣는다는 표시로', async () => {
    host.tools.ReadPipelines = () => read('pipelines', { fields: FIELDS, value: [] });
    await apiGet('/pipelines');
    host.tools.EditPipelines = (a) => decided({ id: a.id || '12', name: a.values.name });
    const keyed = { http: { url: 'https://api.example.com', keyIn: 'QUERY', keyName: 'key' }, streams: [] };
    const body = { name: 'orders', sourceKind: 'HTTP', targetDbSourceId: 1, targetSchema: null, scheduleCron: '0 0 2 * * *',
        upstreamPipelineId: null, freshnessMinutes: null, operatorUserId: null, enabled: false, notification: null,
        definition: keyed, sourceKey: true };
    assert.deepEqual(await apiPost('/pipelines', body), { id: 12, name: 'orders' });
    assert.deepEqual(await apiPost('/pipelines/7', Object.assign({}, body, { sourceKey: null })), { id: 7, name: 'orders' });
    await apiPost('/pipelines/7', Object.assign({}, body, { definition: { http: { keyIn: 'NONE' }, streams: [] } }));
    assert.deepEqual(callsTo('EditPipelines'), [
        { op: 'add', values: { name: 'orders', sourceKind: 'HTTP', targetDbSourceId: 1, scheduleCron: '0 0 2 * * *', enabled: false,
            definition: keyed, sourceKey: { secret: true } } },
        // 고치는 저장의 null 은 「비운다」다 — 받는 칸이면 그대로 싣는다.
        { op: 'update', id: '7', values: { name: 'orders', sourceKind: 'HTTP', targetDbSourceId: 1, targetSchema: null,
            scheduleCron: '0 0 2 * * *', upstreamPipelineId: null, freshnessMinutes: null, operatorUserId: null, notification: null,
            enabled: false, definition: keyed } },
        // 키를 싣지 않는 정의에는 표시도 보내지 않는다 — 도구가 거절한다.
        { op: 'update', id: '7', values: { name: 'orders', sourceKind: 'HTTP', targetDbSourceId: 1, targetSchema: null,
            scheduleCron: '0 0 2 * * *', upstreamPipelineId: null, freshnessMinutes: null, operatorUserId: null, notification: null,
            enabled: false, definition: { http: { keyIn: 'NONE' }, streams: [] } } }]);
});

test('원천 미리보기는 화면 도구 PreviewPipeline — 친 정의를 키 없이 보내고, 모델용 요약이 아니라 레코드가 든 결과를 돌려준다', async () => {
    const result = { stream: 'orders', fetched: 3, sample: ['{"id":"1"}'], fields: [{ path: 'id', type: 'TEXT' }], arrays: [] };
    host.tools.PreviewPipeline = () => ({ success: true, data: result });
    const definition = { name: 'orders', sourceKind: 'HTTP', targetDbSourceId: 1, targetSchema: null, notification: null,
        definition: { http: { url: 'https://api.example.com', keyIn: 'QUERY' } }, sourceKey: true, enabled: true };
    assert.deepEqual(await apiPost('/pipelines/preview', { pipelineId: 7, stream: null, definition }), result);
    await apiPost('/pipelines/preview', { pipelineId: null, stream: 'orders', definition });
    const { sourceKey, ...typed } = definition;
    assert.deepEqual(callsTo('PreviewPipeline'), [{ definition: typed, pipelineId: 7 }, { definition: typed, stream: 'orders' }]);
    assert.deepEqual(callsTo('EditPipelines'), [], 'the agent\'s test carries no records');
});

test('판의 누름은 EditPipelines 의 op — 시작한 실행은 { runId } 숫자로', async () => {
    host.tools.EditPipelines = (a) => decided(['run', 'replay', 'backfill', 'reset'].includes(a.op) ? { pipeline: 'orders', runId: '55' }
        : a.op === 'delete' ? { deleted: '7' } : { id: '7', name: 'orders' });
    assert.deepEqual(await apiPost('/pipelines/7/enabled?enabled=true'), { id: 7, name: 'orders' });
    await apiPost('/pipelines/7/enabled?enabled=false');
    assert.equal(await apiPost('/pipelines/7/delete'), null);
    assert.deepEqual(await apiPost('/pipelines/7/run'), { runId: 55 });
    assert.deepEqual(await apiPost('/pipelines/7/runs/31/replay', { stream: 'orders' }), { runId: 55 });
    await apiPost('/pipelines/7/runs/31/replay', { stream: null });
    assert.deepEqual(await apiPost('/pipelines/7/backfill', { from: '2026-12-01', to: '2026-12-02' }), { runId: 55 });
    assert.deepEqual(await apiPost('/pipelines/7/reset', { stream: 'orders' }), { runId: 55 });
    await apiPost('/pipelines/7/streams/' + encodeURIComponent('raw orders') + '/revert');
    await apiPost('/pipelines/objects/4/delete');
    await apiPost('/pipelines/objects/4/remove');
    await apiPost('/pipelines/objects/4/release');
    assert.deepEqual(callsTo('EditPipelines'), [
        { op: 'enable', id: '7' },
        { op: 'disable', id: '7' },
        { op: 'delete', id: '7' },
        { op: 'run', id: '7' },
        { op: 'replay', id: '7', values: { runId: '31', stream: 'orders' } },
        { op: 'replay', id: '7', values: { runId: '31' } },
        { op: 'backfill', id: '7', values: { from: '2026-12-01', to: '2026-12-02' } },
        { op: 'reset', id: '7', values: { stream: 'orders' } },
        { op: 'revert', id: '7', values: { stream: 'raw orders' } },
        { op: 'dropObject', id: '4' },
        { op: 'removeObject', id: '4' },
        { op: 'releaseObject', id: '4' }]);
});

test('도구의 거절·사람이 물린 카드는 그 말로 reject 하고, 파일 올리기는 어느 도구도 답하지 않는다', async () => {
    host.tools.EditPipelines = () => host.toolError('A run of Pipeline orders is RUNNING; it cannot be run until that run ends.');
    await assert.rejects(apiPost('/pipelines/7/run'), /is RUNNING; it cannot be run/);
    host.tools.EditPipelines = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Declined on the card.' } });
    await assert.rejects(apiPost('/pipelines/7/delete'), /Declined on the card\./);
    host.tools.ReadPipelines = () => host.toolError('Pipelines are read by System Admin.');
    await assert.rejects(apiGet('/pipelines/7'), /read by System Admin/);
    await assert.rejects(apiPost('/pipelines/7/files', {}), /No tool answers POST \/pipelines\/7\/files/);
    assert.deepEqual(host.calls.map(c => c.name), ['EditPipelines', 'EditPipelines', 'ReadPipelines']);
});
