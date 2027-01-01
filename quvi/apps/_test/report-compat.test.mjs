// Purpose: invariant — inside an app made from a report, the shared compatibility layer answers the calls the report's
// document made of the report screen, and only those: a dataset read (`fetch('/api/datasets/dataset_N[?name=value…]')`, also
// made by the document's own `quvi.endpoint`) becomes ReadDataEndpoint on that dataset's Data Endpoint — the owner's kept rows
// (`snapshot: 'read'`) when no values are given, as the screen read stored rows, else with the values as texts —
// answered in the body the screen gave (rows as objects, their meta, label and column metadata); a dataset over one call's rows is
// read window by window and answered whole, from windows of one result only, and a result the app cannot return whole is an
// error, never part of the rows; `quvi.write` runs, with CallDataEndpoint, only an id the document embeds and hands back the outcome, a rolled-back one
// included; any other address is refused without a call; of the keys pressed in the document the host is told of the voice's alone; the chart kit stays beside the document's own `window.quvi` and speaks
// the language of the console the app opened in — the one its address carries — not the browser's.
//
// Rule: QAP-C14 · QAP-C26
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { host } from './fake-host.mjs';

const kit = (file) => fs.readFileSync(new URL('../_kit/' + file, import.meta.url), 'utf8');

// What the converter writes beside the report's files: dataset_1 was deleted from the report, so it has no Data Endpoint.
const DATASETS = 'window.__quviReport = ' + JSON.stringify({
    reportId: 7,
    datasets: { dataset_0: 'ep-sales', dataset_3: 'ep-items' },
    embedded: ['ep-old-sales', 'ep-order'],
    labels: { dataset_0: { label: 'Sales', columnMetadata: '[{"name":"amt"}]' } },
}) + ';';

// The data script the server wrote into a stored report document when its author embedded a read bound to dataset_0 and a
// write, moved to a file unchanged by the conversion.
const EMBEDDED = 'window.quvi=Object.assign(window.quvi||{},{endpoints:'
    + '{"ep-old-sales":{"endpointId":"ep-old-sales","columns":[{"name":"m"},{"name":"amt"}],"rows":[],"rowCount":0,'
    + '"truncated":false,"executedAt":null},"ep-order":{"endpointId":"ep-order","columns":[],"rows":[],"rowCount":0,'
    + '"truncated":false,"executedAt":null}},datasets:{"ep-old-sales":"dataset_0"},'
    + "endpoint:function(id,o){var self=this,e=self.endpoints[id],k=self.datasets[id];"
    + "var ps=o&&o.params||{},q=Object.keys(ps).sort().map(function(n){"
    + "return encodeURIComponent(n)+'='+encodeURIComponent(String(ps[n]));}).join('&');"
    + "var snap=function(){return e?Promise.resolve(e):Promise.reject(new Error('no endpoint '+id));};"
    + "if(k===undefined)return q?Promise.reject(new Error('endpoint '+id+' takes values only in a report or a Canvas draft')):snap();"
    + "var p=self._live||(self._live={}),c=id+'?'+q;if(p[c])return p[c];"
    + "return p[c]=fetch('/api/datasets/'+k+(q?'?'+q:'')).then(function(r){"
    + "if(!r.ok)return r.json().then(function(b){return b&&b.error;},function(){return null;})"
    + ".then(function(m){throw new Error(m||('HTTP '+r.status));});return r.json();})"
    + ".then(function(b){var rows=Array.isArray(b.data)?b.data:[];"
    + "var cols=e&&e.columns&&e.columns.length?e.columns:(rows.length?Object.keys(rows[0]).map(function(n){return {name:n};}):[]);"
    + "var v={endpointId:id,columns:cols,rows:rows,rowCount:rows.length,truncated:false,executedAt:null};"
    + "if(!q)self.endpoints[id]=v;return v;})"
    + ".catch(function(x){delete p[c];if(q)throw x;return snap();});},"
    + "write:function(id,ps){var self=this,b=window.__qvBridge;"
    + "if(!b)return Promise.reject(new Error('quvi.write runs only in a report or a Canvas draft'));"
    + "if(!self._w){self._w={n:0,p:{}};b.on(function(d){if(!d||d.type!=='report-call-write-response')return;"
    + "var f=self._w.p[d.requestId];if(!f)return;delete self._w.p[d.requestId];"
    + "if(d.ok)f[0](d.body);else f[1](new Error(d.error||'not run'));});}"
    + "var r='w'+(++self._w.n)+'-'+Date.now();return new Promise(function(res,rej){self._w.p[r]=[res,rej];"
    + "b.send({type:'report-call-write',endpointId:String(id),params:ps||{},requestId:r});});}"
    + '});window.quvi.queries=window.quvi.endpoints;window.quvi.query=window.quvi.endpoint;';

// The app's page in the order the converter lays it out (Chart.js itself needs a canvas, so it is not run here).
const keyboard = new Map();
const frame = vm.createContext({
    console, setTimeout, clearTimeout, URLSearchParams, MessageChannel, MessagePort, MessageEvent, Response,
    parent: globalThis.parent,
    location: { hash: '#nonce=n1&host=http%3A%2F%2Fconsole' },
    navigator: { language: 'ko-KR' },
    screen: { availHeight: 1000 },
    document: { readyState: 'complete', addEventListener() {} },
    addEventListener: (type, run) => keyboard.set(type, run),
});
frame.window = frame;
for (const [name, source] of [['report-datasets.js', DATASETS], ['_kit/report-compat.js', kit('report-compat.js')],
    ['_kit/report-kit.js', kit('report-kit.js')], ['report-inline-1.js', EMBEDDED]]) {
    vm.runInContext(source, frame, { filename: name });
}
after(() => host.close());

/** The data surface's answer — its result is text only, as ReadDataEndpoint and CallDataEndpoint give it. */
function answered(payload) {
    return { raw: true, content: [{ type: 'text', text: JSON.stringify(payload) }], isError: false };
}

// Objects made in the frame have its own prototypes — compare their content.
const plain = (value) => JSON.parse(JSON.stringify(value));

function callsDuring(fn) {
    const from = host.calls.length;
    return Promise.resolve(fn()).then((value) => ({ value, calls: host.calls.slice(from) }));
}

const SALES = {
    endpointId: 'ep-sales',
    columns: [{ name: 'm', type: 'VARCHAR' }, { name: 'amt', type: 'DECIMAL' }],
    rowCount: 2,
    truncated: false,
    executedAt: '2026-12-18T00:00:00Z',
    rows: [{ m: '2026-01', amt: '1200.50' }, { m: '2026-02', amt: 800 }],
};

test('a dataset read is ReadDataEndpoint on its Data Endpoint, the owner\'s kept rows asked for, answered in the body the report screen gave', async () => {
    host.tools.ReadDataEndpoint = () => answered(SALES);

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.deepEqual(calls.map((c) => [c.name, c.arguments]), [['ReadDataEndpoint', { endpointId: 'ep-sales', limit: 1000, offset: 0, snapshot: 'read' }]]);
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.deepEqual(body.data, SALES.rows);
    assert.equal(body.label, 'Sales');
    assert.equal(body.columnMetadata, '[{"name":"amt"}]');
    assert.equal(body.meta.row_count, 2);
    assert.match(body.meta.generated_date, /^\d{4}-\d{2}-\d{2}$/);
    assert.deepEqual(body.meta.columns, [{ name: 'm', type: 'text' }, { name: 'amt', type: 'number' }]);
    assert.deepEqual(body.meta.agg, { amt: { sum: 2000.5, avg: 1000.25, max: 1200.5, min: 800 } });
});

test('the same read sent over the bridge is answered on the bridge', async () => {
    host.tools.ReadDataEndpoint = () => answered(SALES);
    const heard = new Promise((resolve) => frame.__qvBridge.on((d) => {
        if (d.type === 'report-fetch-dataset-response' && d.requestId === 'r1') resolve(d);
    }));

    frame.__qvBridge.send({ type: 'report-fetch-dataset', idx: 0, requestId: 'r1' });

    const d = await heard;
    assert.equal(d.status, 200);
    assert.deepEqual(plain(d.body.data), SALES.rows);
});

test('values in the address reach the Data Endpoint as texts, from fetch and from the document\'s quvi.endpoint', async () => {
    host.tools.ReadDataEndpoint = (args) => answered({ ...SALES, endpointId: args.endpointId });

    const direct = await callsDuring(() => frame.fetch('/api/datasets/dataset_3?region=East+Coast&top=5'));
    const viaEndpoint = await callsDuring(() => frame.quvi.endpoint('ep-old-sales', { params: { month: '2026-01' } }));

    assert.deepEqual(direct.calls[0].arguments, { endpointId: 'ep-items', limit: 1000, offset: 0, params: { region: 'East Coast', top: '5' } });
    assert.deepEqual(viaEndpoint.calls[0].arguments, { endpointId: 'ep-sales', limit: 1000, offset: 0, params: { month: '2026-01' } });
    assert.deepEqual(viaEndpoint.value.rows, SALES.rows);
});

test('a read with no values made by quvi.endpoint keeps the rows it read as that endpoint\'s', async () => {
    host.tools.ReadDataEndpoint = () => answered(SALES);

    const read = await frame.quvi.endpoint('ep-old-sales');

    assert.deepEqual(read.rows, SALES.rows);
    assert.deepEqual(frame.quvi.endpoints['ep-old-sales'].rows, SALES.rows);
});

test('any other address is refused in the frame and nothing is called', async () => {
    host.tools.ReadDataEndpoint = () => answered(SALES);

    const { calls } = await callsDuring(async () => {
        for (const url of ['https://example.com/x', '/api/report/7/dataset/0/rows', '/api/datasets/dataset_x', '//api/datasets/dataset_0']) {
            await assert.rejects(frame.fetch(url), { name: 'TypeError', message: 'Network request blocked: ' + url });
        }
    });

    assert.deepEqual(calls, []);
});

test('a dataset the app has no Data Endpoint for is not found, and nothing is called', async () => {
    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_1'));

    assert.equal(response.status, 404);
    assert.match((await response.json()).error, /dataset_1/);
    assert.deepEqual(calls, []);
});

test('the server\'s refusal reaches the document as the read\'s error', async () => {
    host.tools.ReadDataEndpoint = () => host.toolError("'params' was refused, so nothing ran: month must be a date");

    const response = await frame.fetch('/api/datasets/dataset_0?month=soon');
    await assert.rejects(frame.quvi.endpoint('ep-old-sales', { params: { month: 'later' } }), { message: /month must be a date/ });

    assert.equal(response.ok, false);
    assert.match((await response.json()).error, /month must be a date/);
});

// A server that cuts a result of `all` into windows the way ReadDataEndpoint does; `resultOf(offset)` names the result a window is
// cut from, so a test can make it move between windows.
function windowed(all, resultOf = () => 'r1') {
    return (args) => {
        const rows = all.slice(args.offset, args.offset + args.limit);
        return answered({ ...SALES, rowCount: all.length, truncated: args.offset + rows.length < all.length, offset: args.offset,
            resultId: resultOf(args.offset), rows });
    };
}

const numbered = (count) => Array.from({ length: count }, (_, i) => ({ m: 'm' + i, amt: i }));

test('a dataset over one call\'s rows is read window by window and answered whole', async () => {
    const all = numbered(2500);
    host.tools.ReadDataEndpoint = windowed(all);

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.deepEqual(calls.map((c) => c.arguments.offset), [0, 1000, 2000]);
    assert.deepEqual(plain(calls[2].arguments), { endpointId: 'ep-sales', limit: 1000, offset: 2000, snapshot: 'read' });
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.data.length, 2500);
    assert.deepEqual(body.data[1000], all[1000]);
    assert.deepEqual(body.data[2499], all[2499]);
    assert.equal(body.meta.row_count, 2500);
    assert.deepEqual(body.meta.agg.amt, { sum: 2499 * 2500 / 2, avg: 2499 / 2, max: 2499, min: 0 });
});

test('a read with values reads every window with the values, and the document\'s quvi.endpoint gets the whole body', async () => {
    host.tools.ReadDataEndpoint = windowed(numbered(1500));

    const { value, calls } = await callsDuring(() => frame.quvi.endpoint('ep-old-sales', { params: { month: '2026-03' } }));

    assert.deepEqual(calls.map((c) => [c.arguments.offset, c.arguments.params]), [[0, { month: '2026-03' }], [1000, { month: '2026-03' }]]);
    assert.equal(value.rows.length, 1500);
});

test('a result that moved between windows is read again from the first, and only the second reading is shown', async () => {
    const all = numbered(2200);
    let first = true;
    host.tools.ReadDataEndpoint = windowed(all, (offset) => (first && offset > 0 ? (first = false, 'moved') : 'r1'));

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.deepEqual(calls.map((c) => c.arguments.offset), [0, 1000, 0, 1000, 2000]);
    assert.equal(response.status, 200);
    assert.equal((await response.json()).data.length, 2200);
});

test('a result that never agrees with itself fails after three readings, saying why, with no rows', async () => {
    let n = 0;
    host.tools.ReadDataEndpoint = windowed(numbered(1500), () => 'r' + n++);

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.equal(calls.length, 6);
    assert.equal(response.status, 409);
    const body = await response.json();
    assert.equal(body.data, undefined);
    assert.match(body.error, /dataset_0 changed while it was being read.*ORDER BY/);
});

test('a window the server refuses is the read\'s error in the server\'s words, with no rows', async () => {
    host.tools.ReadDataEndpoint = (args) => (args.offset > 0 ? host.toolError('the endpoint failed to run: timeout')
        : windowed(numbered(1500))(args));

    const response = await frame.fetch('/api/datasets/dataset_0');

    assert.equal(response.status, 500);
    const body = await response.json();
    assert.equal(body.data, undefined);
    assert.match(body.error, /timeout/);
});

test('more rows than a call chain reaches is an error naming the count, after one call, with no rows', async () => {
    const above = windowed(numbered(10001));
    host.tools.ReadDataEndpoint = above;

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.equal(calls.length, 1);
    assert.equal(response.status, 413);
    const body = await response.json();
    assert.equal(body.data, undefined);
    assert.match(body.error, /10001 rows, more than the 10000/);
});

test('exactly the most a call chain reaches is read whole', async () => {
    host.tools.ReadDataEndpoint = windowed(numbered(10000));

    const { value: response, calls } = await callsDuring(() => frame.fetch('/api/datasets/dataset_0'));

    assert.equal(calls.length, 10);
    assert.equal((await response.json()).data.length, 10000);
});

test('a server that does not cut a result into windows fails the read rather than showing its first rows', async () => {
    host.tools.ReadDataEndpoint = () => answered({ ...SALES, rowCount: 1500, truncated: true });

    const response = await frame.fetch('/api/datasets/dataset_0');

    assert.equal(response.status, 500);
    const body = await response.json();
    assert.equal(body.data, undefined);
    assert.match(body.error, /1500 rows/);
});

test('with no rows, a column is a number when its type is one', async () => {
    host.tools.ReadDataEndpoint = () => answered({ ...SALES, rowCount: 0, rows: [] });

    const body = await (await frame.fetch('/api/datasets/dataset_0')).json();

    assert.deepEqual(body.meta.columns, [{ name: 'm', type: 'text' }, { name: 'amt', type: 'number' }]);
    assert.deepEqual(body.meta.agg, { amt: { sum: 0, avg: 0, max: 0, min: 0 } });
});

test('quvi.write runs an id the document embeds with its values as texts and hands back the outcome', async () => {
    const outcome = { endpointId: 'ep-order', applied: true, message: '1 row changed', statements: [{ statement: 1, rowsChanged: 1 }] };
    host.tools.CallDataEndpoint = () => answered(outcome);

    const { value, calls } = await callsDuring(() => frame.quvi.write('ep-order', { qty: 5, note: 'rush' }));

    // A write is the tool that may be asked of the person; a read is never sent through it.
    assert.deepEqual(calls.map((c) => [c.name, c.arguments]), [['CallDataEndpoint', { endpointId: 'ep-order', params: { qty: '5', note: 'rush' } }]]);
    assert.deepEqual(plain(value), outcome);
});

test('a write the server rolled back is still its outcome, not a failure', async () => {
    const rolledBack = { endpointId: 'ep-order', applied: false, message: 'rolled back: stock below zero', statements: [] };
    host.tools.CallDataEndpoint = () => host.toolError(JSON.stringify(rolledBack));

    const value = await frame.quvi.write('ep-order', { qty: 900 });

    assert.deepEqual(plain(value), rolledBack);
});

test('quvi.write of an id the document does not embed, or of values that are not texts or numbers, calls nothing', async () => {
    host.tools.CallDataEndpoint = () => answered({ applied: true });

    const { calls } = await callsDuring(async () => {
        await assert.rejects(frame.quvi.write('ep-elsewhere', {}), { message: /does not embed Data Endpoint ep-elsewhere/ });
        await assert.rejects(frame.quvi.write('ep-order', { qty: { n: 1 } }), { message: /names to texts or numbers/ });
    });

    assert.deepEqual(calls, []);
});

test('the voice\'s key alone, pressed by a person, is told to the host: once down, once up, and when the keyboard leaves', async () => {
    const told = [];
    host.port.addEventListener('message', ({ data }) => {
        if (data.method === 'quvi/notifications/voice-key') told.push(data.params);
    });
    const name = async (voiceKey) => {
        host.port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/host-context-changed', params: { voiceKey } });
        await new Promise((done) => setTimeout(done, 20));
    };
    let stopped = 0;
    const press = (type, more = {}) => keyboard.get(type)({ type, isTrusted: true, code: 'Space', ctrlKey: true, altKey: false,
        shiftKey: true, metaKey: false, repeat: false, preventDefault: () => { stopped += 1; }, stopPropagation() {}, ...more });

    await host.settle();
    press('keydown');
    await name('Ctrl+Shift+Space');
    press('keydown', { code: 'KeyA' });
    press('keydown', { shiftKey: false });
    press('keydown', { isTrusted: false });
    press('keyup');
    press('blur');
    assert.equal(stopped, 0);
    press('keydown');
    press('keydown', { repeat: true });
    press('keyup', { ctrlKey: false, shiftKey: false });
    press('keydown');
    press('blur');
    press('keyup');
    await name('');
    press('keydown');
    await host.settle();

    assert.deepEqual(told, [{ down: true }, { down: false }, { down: true }, { down: false, left: true }]);
});

test('the chart kit stands beside the document\'s own window.quvi', () => {
    assert.equal(typeof frame.quvi.chart.bar, 'function');
    assert.equal(typeof frame.quvi.endpoint, 'function');
});

// The kit reads its words once, as the document's scripts load — before the host's answer to initialize can arrive — so the
// console's language is in the frame's address. Each page here stands apart from the host the others use.
// No host answers these pages, so their timers must not keep node waiting.
function pageWith(hash, browserLanguage, later = (fn, ms) => setTimeout(fn, ms).unref()) {
    const ports = [];
    const page = vm.createContext({
        console, setTimeout: later, clearTimeout, URLSearchParams, MessageChannel, MessagePort, MessageEvent, Response,
        parent: { postMessage: (data, origin, handed) => ports.push(...(handed || [])) },
        location: { hash },
        navigator: { language: browserLanguage },
        screen: { availHeight: 1000 },
        document: { readyState: 'complete', addEventListener() {} },
        addEventListener() {},
    });
    page.window = page;
    for (const [name, source] of [['_kit/report-compat.js', kit('report-compat.js')], ['_kit/report-kit.js', kit('report-kit.js')]]) {
        vm.runInContext(source, page, { filename: name });
    }
    after(() => ports.forEach((port) => port.close()));
    return page;
}

test('the chart kit speaks the language the console put in the frame\'s address, whatever the browser\'s is', () => {
    const korean = pageWith('#nonce=n1&host=http%3A%2F%2Fconsole&lang=ko', 'en-US');
    const english = pageWith('#nonce=n1&host=http%3A%2F%2Fconsole&lang=en', 'ko-KR');

    assert.equal(korean.quvi.format.number(123456789, 'auto'), '1.2억');
    assert.equal(english.quvi.format.number(123456789, 'auto'), '123.5M');
    assert.equal(korean.__qvKitWords.empty, '데이터 없음');
    assert.equal(english.__qvKitWords.empty, 'No data');
});

test('an address that carries no language is read in the browser\'s', () => {
    assert.equal(pageWith('#nonce=n1&host=http%3A%2F%2Fconsole', 'ko-KR').__qvKitWords.empty, '데이터 없음');
    assert.equal(pageWith('#nonce=n1&host=http%3A%2F%2Fconsole', 'fr-FR').__qvKitWords.empty, 'No data');
});

// 2026-12-29 (#13026): the host had taken another file's port, and the page stayed loading with nothing said.
test('a read a host never answers fails with the reason instead of waiting for ever', async () => {
    const timers = [];
    const page = pageWith('#nonce=n1&host=http%3A%2F%2Fconsole', 'en-US', (fn) => timers.push(fn));
    const read = page.__qvReportActions().ready;
    assert.equal(timers.length, 1);
    timers[0]();

    await assert.rejects(read, { message: /console did not answer/ });
});
