// Purpose: invariant — the app a synthetic report became (a kit chart, a DATE parameter, a write its document embeds), run as
// the move made it, does in the console's host what the report did on its screen: the owner's first read of each dataset asks
// for the kept rows, a read with the document's values sends them and asks for no kept rows, the document's own quvi.write runs
// the Data Endpoint it embeds, Refresh reruns each dataset's Data Endpoint keeping the result (never the write) and asks the
// host to load the app anew, Share's HTML is made by ExportReportHtml from the report's document and saved as text/html, and
// Share's PowerPoint is placed by PlanReportPptx, made by ExportReportPptx and saved as a pptx — every call a tool the app's
// manifest declares, every file through the host's file save.
//
// The bundle is apps/_test/fixtures/synthetic-report-app.json, which quring-agent's SyntheticReportMoveTest checks is what the
// move makes of synthetic-report.json; the shared _kit/ it loads is the one this repository holds, which the move carries as is.
//
// Rule: QAP-C9, QAP-C14, QAP-C17
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { host } from './fake-host.mjs';
import { MiniDocument } from './mini-dom.mjs';

const read = (path) => fs.readFileSync(new URL(path, import.meta.url), 'utf8');
const fixture = JSON.parse(read('./fixtures/synthetic-report.json'));
const bundle = JSON.parse(read('./fixtures/synthetic-report-app.json'));
const declared = JSON.parse(bundle['manifest.json']).tools['quvi-data'];
const WRITE = fixture.ownerEndpoints[0].endpointId;
const PPTX = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';

function answered(payload) {
    return { raw: true, content: [{ type: 'text', text: JSON.stringify(payload) }], isError: false };
}

const plain = (value) => JSON.parse(JSON.stringify(value));

const ROWS = {
    dataset_0: [{ m: '2026-01', amt: 1200 }, { m: '2026-02', amt: 800 }],
    dataset_1: [{ branch: 'North', amt: 1500 }, { branch: 'South', amt: 500 }],
};

// The page as the move laid it out: the report's body, then every <script src> in the order index.html names them.
const doc = new MiniDocument();
// The screen reader measures text on a canvas; this page has none, and the PPT test hands it the view it reads.
const createElement = doc.createElement.bind(doc);
doc.createElement = (tag) => (tag === 'canvas' ? { getContext: () => ({}) } : createElement(tag));
doc.body.innerHTML = /<body[^>]*>([\s\S]*)<\/body>/i.exec(bundle['index.html'])[1];
const frame = vm.createContext({
    console, URLSearchParams, MessageChannel, MessagePort, MessageEvent, Response, clearTimeout,
    // A toast stays for seconds; nothing here waits for one to go.
    setTimeout: (fn, ms) => ((ms || 0) >= 1000 ? 0 : setTimeout(fn, ms)),
    parent: globalThis.parent,
    location: { hash: '#nonce=n1&host=http%3A%2F%2Fconsole' },
    navigator: { language: 'en-US' },
    screen: { availHeight: 1000 },
    document: doc,
    addEventListener() {},
});
frame.window = frame;

const endpointOf = {};
// ReadDataEndpoint reads and refuses the write; CallDataEndpoint is the write's.
host.tools.ReadDataEndpoint = (args) => {
    if (args.endpointId === WRITE) return host.toolError('this Data Endpoint changes data, and ReadDataEndpoint only reads');
    const key = Object.keys(endpointOf).find((k) => endpointOf[k] === args.endpointId);
    const rows = ROWS[key];
    return answered({ endpointId: args.endpointId, columns: Object.keys(rows[0]).map((name) => ({ name })), rowCount: rows.length,
        truncated: false, rows });
};
host.tools.CallDataEndpoint = (args) => {
    if (args.endpointId !== WRITE) return host.toolError('the app asked CallDataEndpoint to read: ' + args.endpointId);
    return answered({ endpointId: WRITE, applied: true, message: '1 row changed', statements: [{ statement: 1, rowsChanged: 1 }] });
};

const scripts = [...bundle['index.html'].matchAll(/<script src="([^"]+)"><\/script>/g)].map((m) => m[1]);
for (const path of scripts) {
    // Chart.js needs a real canvas; the report's document draws with the chart kit, which runs here.
    if (path === '_kit/vendor/chart.umd.min.js') continue;
    const source = path.startsWith('_kit/') ? read('../' + path) : bundle[path];
    assert.ok(source !== undefined, 'the bundle holds ' + path);
    vm.runInContext(source, frame, { filename: path });
    if (path === 'report-datasets.js') Object.assign(endpointOf, frame.__quviReport.datasets);
}
let nextView = null;
frame.__qvReportLayout.read = () => Promise.resolve(structuredClone(nextView));
after(() => host.close());
await host.settle();
const loaded = host.calls.slice();
const bar = doc.querySelector('[data-qv-report-actions]');
const $ = (id) => bar.querySelector('#' + id);

async function during(fn) {
    const from = host.calls.length;
    await fn();
    await host.settle();
    return host.calls.slice(from);
}

const click = (el) => during(() => doc.dispatch('click', el));

test('the page runs the scripts the move laid out, with the shared kit before the report\'s own', () => {
    assert.deepEqual(scripts.slice(0, 4), ['report-datasets.js', '_kit/report-compat.js', '_kit/report-layout.js', '_kit/report-actions.js']);
    assert.ok(scripts.indexOf('_kit/report-kit.js') < scripts.indexOf('report-inline-1.js'));
    assert.deepEqual(Object.keys(endpointOf), ['dataset_0', 'dataset_1']);
    assert.deepEqual(plain(frame.__quviReport.embedded), [WRITE]);
    assert.ok(bar, 'the action bar stands');
});

test('the owner\'s first read of each dataset asks for the kept rows, and the kit draws them', () => {
    assert.deepEqual(loaded.map((c) => [c.name, plain(c.arguments)]), [
        ['ReadDataEndpoint', { endpointId: endpointOf.dataset_0, limit: 1000, offset: 0, snapshot: 'read' }],
        ['ReadDataEndpoint', { endpointId: endpointOf.dataset_1, limit: 1000, offset: 0, snapshot: 'read' }],
    ]);
    assert.match(doc.getElementById('trend').innerHTML, /<svg[\s\S]*data-qv-chart/);
    assert.match(doc.getElementById('branches').innerHTML, /<svg[\s\S]*North/);
});

test('a read with the document\'s date sends it as a value and asks for no kept rows', async () => {
    doc.getElementById('since').value = '2026-03-01';

    const calls = await click(doc.getElementById('apply'));

    assert.deepEqual(calls.map((c) => [c.name, plain(c.arguments)]), [
        ['ReadDataEndpoint', { endpointId: endpointOf.dataset_0, limit: 1000, offset: 0, params: { since: '2026-03-01' } }],
    ]);
});

test('the document\'s quvi.write runs the Data Endpoint it embeds and hands back the outcome', async () => {
    doc.getElementById('note').value = 'Call back on Monday';

    const calls = await click(doc.getElementById('save'));

    assert.deepEqual(calls.map((c) => [c.name, plain(c.arguments)]), [
        ['CallDataEndpoint', { endpointId: WRITE, params: { note: 'Call back on Monday' } }],
    ]);
    assert.equal(doc.getElementById('status').textContent, '1 row changed');
});

test('Share\'s HTML is made by ExportReportHtml from the report\'s document and saved through the host as text/html', async () => {
    host.tools.ExportReportHtml = () => ({
        success: true, data: { file: { name: 'Branch sales.html', mimeType: 'text/html', bytes: 17, text: '<html>file</html>' } },
    });
    const downloads = host.downloads.length;

    await click($('qvMore'));
    const pending = click($('qvHtmlItem'));
    const script = doc.querySelector('script[src="report-document.js"]');
    assert.ok(script, 'the document is loaded only when HTML is chosen');
    vm.runInContext(bundle['report-document.js'], frame, { filename: 'report-document.js' });
    const documentText = frame.__quviReportDocument;
    script.onload();
    const calls = await pending;

    assert.deepEqual(calls.map((c) => c.name), ['ExportReportHtml']);
    const args = plain(calls[0].arguments);
    assert.equal(args.html, documentText);
    assert.match(args.html, /<h1>Branch sales<\/h1>/);
    assert.equal(args.title, 'Branch sales');
    assert.deepEqual(Object.keys(args.datasets).sort(), ['0', '1']);
    assert.deepEqual(args.datasets['1'].data, ROWS.dataset_1);
    assert.deepEqual(plain(host.downloads.slice(downloads)), [{
        contents: [{ type: 'resource', resource: { uri: 'Branch sales.html', mimeType: 'text/html', text: '<html>file</html>' } }],
    }]);
});

const VIEW = {
    kind: 'screen',
    label: 'Branch sales',
    layout: {
        width: 1280,
        height: 720,
        blocks: [
            { id: 'b0', label: 'Monthly sales', kinds: ['chart'], row: 0, x: 0, y: 0, w: 640, h: 300, gapBefore: 0 },
            { id: 'b1', label: 'Top branches', kinds: ['chart'], row: 0, x: 640, y: 0, w: 640, h: 300, gapBefore: 0 },
        ],
        elements: [
            { kind: 'text', x: 10, y: 10, w: 200, h: 20, blockId: 'b0', runs: [{ text: 'Monthly sales' }] },
            { kind: 'image', x: 10, y: 40, w: 600, h: 250, blockId: 'b1', image: 'data:image/png;base64,AAAA' },
        ],
    },
};

test('Share\'s PowerPoint is placed by PlanReportPptx, made by ExportReportPptx and saved through the host as a pptx', async () => {
    nextView = VIEW;
    host.tools.PlanReportPptx = () => host.pending();
    host.tools.ExportReportPptx = () => ({
        success: true, data: { file: { name: 'Branch sales.pptx', mimeType: PPTX, bytes: 4, base64: 'UEsDBA==' } },
    });
    const downloads = host.downloads.length;

    await click($('qvMore'));
    await click($('qvPptxItem'));
    assert.equal($('pptxCaptureBar').hidden, false);
    const planned = await click($('pptxCapturePreview'));
    const made = await click($('pptxExportConfirm'));

    assert.deepEqual(planned.map((c) => c.name), ['PlanReportPptx']);
    assert.deepEqual(plain(planned[0].arguments.slide.selection), [['b0', 'b1']]);
    assert.deepEqual(made.map((c) => c.name), ['ExportReportPptx']);
    const deck = plain(made[0].arguments.deck);
    assert.equal(deck.title, 'Branch sales');
    assert.equal(deck.slides.length, 1);
    assert.deepEqual(plain(host.downloads.slice(downloads)), [{
        contents: [{ type: 'resource', resource: { uri: 'Branch sales.pptx', mimeType: PPTX, blob: 'UEsDBA==' } }],
    }]);
    assert.equal($('pptxCaptureBar').hidden, true);
});

test('Refresh reruns each dataset\'s Data Endpoint keeping the result, never the write, then asks the host to load the app anew', async () => {
    const reloads = host.reloads;

    const calls = await click($('qvRefresh'));

    assert.deepEqual(calls.map((c) => [c.name, plain(c.arguments)]), [
        ['ReadDataEndpoint', { endpointId: endpointOf.dataset_0, limit: 1, snapshot: 'refresh' }],
        ['ReadDataEndpoint', { endpointId: endpointOf.dataset_1, limit: 1, snapshot: 'refresh' }],
    ]);
    assert.equal(host.reloads, reloads + 1);
});

test('every call the app made is a tool its manifest declares', () => {
    const called = [...new Set(host.calls.map((c) => c.name))].sort();
    assert.deepEqual(called, [...declared].sort());
});

// The host holds an app to the Data Endpoints its manifest lists, so what the layer called must all be on that list, and the
// list holds the endpoints behind the datasets and the embedded write and nothing else.
test('every Data Endpoint the app called is one its manifest lists, and the list names no other', () => {
    const listed = JSON.parse(bundle['manifest.json']).dataEndpoints;
    const called = new Set(host.calls.filter((c) => c.name === 'CallDataEndpoint' || c.name === 'ReadDataEndpoint')
        .map((c) => c.arguments.endpointId));
    assert.ok(called.size > 0);
    for (const id of called) assert.ok(listed.includes(id), id + ' is listed');
    assert.deepEqual([...listed].sort(), [...Object.values(endpointOf), WRITE].sort());
});
