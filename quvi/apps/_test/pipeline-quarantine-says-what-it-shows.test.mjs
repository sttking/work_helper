// Purpose: incident — 2026-12-13 코드 리뷰(#10206): 격리된 행 탭이 돌려받은 수가 실행이 센 수보다 적으면 언제나 "배포가 정한
// 수까지만 남긴다" 고 했다. 한 번에 읽는 500 개에 닿은 것도, 원본과 함께 지워진 실행도, 읽기 실패도 그렇게("격리된 행이 없습니다")
// 그려져 운영자가 남아 있는 격리 레코드를 다 보지 않고 다시 실을 수 있었다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 읽기는 ReadPipelines(id·view runs·view quarantine)이고, 탭은 frame 주소의
// `?tab=` 이다. 격리 레코드는 도구가 싣는 대로 원문 없이 온다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { pipelinesPage, host, read } from './pipelines-page.mjs';

const doc = await pipelinesPage('/admin/pipelines?tab=quarantine');

const run = (id, extra) => ({ id, state: 'SUCCEEDED', startedAt: '2026-12-12T01:00:00Z', replayable: true, replayOfRunId: null,
    rowsQuarantined: 800, streams: [{ table: 'orders', rowsQuarantined: 800 }], ...extra });
const record = n => ({ id: n, runId: 1, streamTable: 'orders', column: 'amount', page: 1, recordNo: n, reason: 'not a number' });

// Pipeline id 마다 실행 하나와 그 격리 레코드 읽기의 답을 놓는다.
const fixtures = new Map();
host.tools.ReadPipelines = (a) => {
    if (a.id != null) {
        const id = Number(a.id);
        return read('pipelines', { id: a.id, detail: { id: a.id, name: 'p' + id, state: 'SUCCEEDED', sourceKind: 'HTTP', definition: {} } });
    }
    const f = fixtures.get(Number(a.filters && a.filters.pipelineId));
    if (a.view === 'runs') return read('runs', { items: [f.run], total: 1, page: 0, size: 50 });
    if (a.view === 'quarantine') return f.rows instanceof Error ? host.toolError(f.rows.message) : read('quarantine', f.rows);
    return read(a.view, null);
};

doc.body.innerHTML = '<div id="pane"></div>';
const { pipelinePane } = await import('../admin/operations/pipeline-pane.js');
const pane = pipelinePane({ names: () => new Map(), pipelines: () => [] });
const paneHost = doc.getElementById('pane');

const quarantineReads = () => host.calls.filter(c => c.name === 'ReadPipelines' && c.arguments.view === 'quarantine')
    .map(c => c.arguments.filters);

async function open(id, fixture) {
    fixtures.set(id, fixture);
    host.calls.length = 0;
    await pane.render(id, paneHost);
    await host.settle();
    return paneHost.querySelector('[data-pl-panel="quarantine"]').innerHTML;
}

test('한 번에 읽는 수에 닿으면 처음 그만큼만 보인다고 하고, 나머지를 세기만 했다고 하지 않는다', async () => {
    const html = await open(1, { run: run(11), rows: Array.from({ length: 500 }, (_, i) => record(i + 1)) });
    assert.ok(html.includes('pipeline.quarantine.firstOnly'), 'says only the first ones are shown');
    assert.ok(!html.includes('pipeline.quarantine.bounded'), 'does not blame the deployment keep limit for the read cap');
});

test('읽은 수가 한 번에 읽는 수보다 적은데 센 수보다 적으면 그때만 배포가 정한 수까지 남긴다고 한다', async () => {
    const html = await open(2, { run: run(21), rows: Array.from({ length: 120 }, (_, i) => record(i + 1)) });
    assert.ok(html.includes('pipeline.quarantine.bounded'));
    assert.ok(!html.includes('pipeline.quarantine.firstOnly'));
});

test('원본과 함께 지워진 실행은 읽지 않고 지워졌다고 하며, 없다거나 세기만 했다고 하지 않는다', async () => {
    const html = await open(3, { run: run(31, { replayable: false }), rows: [] });
    assert.ok(html.includes('pipeline.quarantine.removed'));
    assert.ok(!html.includes('pipeline.quarantine.empty'));
    assert.ok(!html.includes('pipeline.quarantine.bounded'));
    assert.deepEqual(quarantineReads(), [], 'no read for records that are gone');
});

test('replay 실행은 원본을 남기지 않아도 제 격리 레코드를 읽어 그린다', async () => {
    const html = await open(4, { run: run(41, { replayable: false, replayOfRunId: 31, rowsQuarantined: 2,
        streams: [{ table: 'orders', rowsQuarantined: 2 }] }), rows: [record(1), record(2)] });
    assert.ok(!html.includes('pipeline.quarantine.removed'));
    assert.deepEqual(quarantineReads(), [{ pipelineId: 4, runId: 41, stream: 'orders' }]);
    assert.ok(html.includes('not a number'));
});

test('읽기에 실패하면 격리된 행이 없다고 하지 않고 읽기 실패로 그린다', async () => {
    const html = await open(5, { run: run(51), rows: new Error('503') });
    assert.ok(html.includes('loading-status--failed'));
    assert.ok(!html.includes('pipeline.quarantine.empty'));
    assert.ok(!html.includes('pipeline.quarantine.bounded'));
});
