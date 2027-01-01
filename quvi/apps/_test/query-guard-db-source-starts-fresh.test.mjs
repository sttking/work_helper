// Purpose: invariant — choosing another DB Source on the Query Guard screen starts it fresh, as web_quvi's page reload did: the
// address moves to that DB Source, every tab reads it, and nothing tied to the DB Source left before survives (picked rows), so no
// operation can aim one DB Source's SQL at another. Coming back (back button, or a link to the default DB Source) starts fresh
// again; moving inside the screen keeps the DB Source.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { curationPage, screenMarkup } from './curation-page.mjs';
import { host } from './fake-host.mjs';

const read = (view, body) => ({ success: true, data: { view, body } });
const doc = await curationPage(screenMarkup('query-guard-pool-content'), '/admin/query-guard');
globalThis.Loading = { html: () => '', rowHtml: () => '<tr></tr>', failHtml: m => 'FAIL ' + m, button: (b, p) => p, update() {}, into() {} };
globalThis.TimeText = { text: s => String(s), parts: () => ({}), date: s => String(s) };
globalThis.Clip = { html: t => String(t) };
globalThis.ICONS = { eye: '' };

host.tools.ReadVersions = () => read('main', { universeId: 42 });
host.tools.ReadUniverses = (a) => read(a.view, a.view === 'sources'
    ? [{ dbConnectionId: 7, label: 'warehouse' }, { dbConnectionId: 9, label: 'ops' }]
    : [{ dbSourceId: 7, label: 'warehouse' }, { dbSourceId: 9, label: 'ops' }]);
host.tools.ReadResources = (a) => a.view === 'sqls'
    ? read('sqls', { content: [{ id: a.filters.dbConnectionId * 100 + 1, state: 'SAFE' }], totalElements: 1, totalPages: 1 })
    : read(a.view, {});

const { QueryGuard } = await import('../admin/query-guard/query-guard.js');
const { frameLocation, frameHistory } = await import('../admin/core/frame-history.js');
const { Screens } = await import('../admin/core/screens.js');
const { selected } = await import('../admin/query-guard/pool/pool-state.js');

const listedFor = () => host.calls.filter(c => c.name === 'ReadResources' && c.arguments.view === 'sqls')
    .map(c => c.arguments.filters.dbConnectionId);
const address = () => frameLocation.pathname + frameLocation.search;

await Screens.start({ screens: [{ gate: 'G', root: 'query-guard-pool-content', match: p => p === '/admin/query-guard',
    load: async () => ({ mount: QueryGuard.mount, open: QueryGuard.open, pop: QueryGuard.pop }) }],
    opens: () => true, gateRoles: () => [], landing: () => '/admin/query-guard' });
await host.settle();

test('처음에는 기본 DB Source(첫 소스)의 Pool 이 서고, 소스가 둘이라 고르기 칸이 선다', () => {
    assert.deepEqual(listedFor(), [7]);
    assert.equal(doc.getElementById('queryGuardSourcePicker').hidden, false);
    assert.equal(address(), '/admin/query-guard');
});

test('다른 DB Source 를 고르면 주소가 그 소스로 옮기고, 앞 소스의 고른 행 없이 처음부터 그 소스를 읽는다', async () => {
    const box = doc.querySelector('#poolRows input[data-pick]');
    box.checked = true;
    await doc.dispatch('change', box);
    assert.equal(selected.size, 1);
    host.calls.length = 0;

    const select = doc.getElementById('queryGuardSource');
    select.value = '9';
    await doc.dispatch('change', select);
    await host.settle();
    assert.equal(address(), '/admin/query-guard?db=9');
    assert.deepEqual(listedFor(), [9]);
    assert.equal(selected.size, 0);
    assert.equal(doc.getElementById('poolBulk').hidden, true);
    assert.match(doc.getElementById('poolRows').innerHTML, /data-id="901"/);
});

test('화면 안에서 옮겨도(탭) DB Source 는 주소에 남는다', async () => {
    await doc.dispatch('click', doc.querySelector('#queryGuardTabs [data-tab="log"]'));
    await host.settle();
    assert.equal(address(), '/admin/query-guard?tab=log&db=9');
    await doc.dispatch('click', doc.querySelector('#queryGuardTabs [data-tab="pool"]'));
    await host.settle();
    assert.equal(address(), '/admin/query-guard?db=9');
});

test('뒤로 가기로 기본 DB Source 의 주소에 돌아오면 그 소스로 처음부터 다시 선다', async () => {
    host.calls.length = 0;
    frameHistory.replaceState(null, '', '/admin/query-guard');
    await QueryGuard.pop();
    await host.settle();
    assert.deepEqual(listedFor(), [7]);
    assert.match(doc.getElementById('poolRows').innerHTML, /data-id="701"/);
});
