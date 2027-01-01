// Purpose: invariant — an app made from a report offers the report screen's own actions, in the host's language, in a strip
// of their own above the document that covers none of the report and that a captured view leaves out: refresh
// reruns every Data Endpoint the app reads (never one its document only writes through) keeping the owner's result, one at a
// time, then asks the host to load the document anew — and says which could not be refreshed instead; Share makes the HTML
// from the report's document and the dataset answers the app already received, never while one is still loading, and the PPT
// from views the person captures, asking where parts stand with coordinates only; each file reaches the person through the
// host's file save; a format the deployment closed is no longer offered, and Share goes when none is left.
//
// Rule: QAP-C17
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { host } from './fake-host.mjs';
import { MiniDocument } from './mini-dom.mjs';

const kit = (file) => fs.readFileSync(new URL('../_kit/' + file, import.meta.url), 'utf8');
const PPTX = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';

// What the converter writes beside the report's files: two datasets, and a write the document embeds.
const DATASETS = 'window.__quviReport = ' + JSON.stringify({
    reportId: 7,
    title: '월별 매출',
    datasets: { dataset_0: 'ep-sales', dataset_2: 'ep-items' },
    embedded: ['ep-order'],
    labels: { dataset_0: { label: 'Sales', columnMetadata: null } },
}) + ';';

const SALES = {
    endpointId: 'ep-sales',
    columns: [{ name: 'm', type: 'VARCHAR' }, { name: 'amt', type: 'DECIMAL' }],
    rowCount: 1,
    truncated: false,
    rows: [{ m: '2026-01', amt: 1200 }],
};

host.context = { ...host.context, lang: 'ko-KR' };

const doc = new MiniDocument();
// The screen reader measures text on a canvas; this page has none, and each test hands it the view it reads.
const createElement = doc.createElement.bind(doc);
doc.createElement = (tag) => (tag === 'canvas' ? { getContext: () => ({}) } : createElement(tag));
// The bar reserves its strip with <html>'s top padding; the mini document keeps the values it is given.
const htmlStyle = {};
doc.documentElement.style = { setProperty: (name, value, priority) => { htmlStyle[name] = { value, priority }; } };
const frame = vm.createContext({
    console, URLSearchParams, MessageChannel, MessagePort, MessageEvent, Response, clearTimeout,
    // A toast stays for seconds; the tests read it at once and do not wait for it to go.
    setTimeout: (fn, ms) => ((ms || 0) >= 1000 ? 0 : setTimeout(fn, ms)),
    parent: globalThis.parent,
    location: { hash: '#nonce=n1&host=http%3A%2F%2Fconsole' },
    navigator: { language: 'en-US' },
    screen: { availHeight: 1000 },
    document: doc,
    addEventListener() {},
});
frame.window = frame;
for (const [name, source] of [['report-datasets.js', DATASETS], ['_kit/report-compat.js', kit('report-compat.js')],
    ['_kit/report-layout.js', kit('report-layout.js')], ['_kit/report-actions.js', kit('report-actions.js')]]) {
    vm.runInContext(source, frame, { filename: name });
}
let nextView = null;
frame.__qvReportLayout.read = () => Promise.resolve(structuredClone(nextView));
after(() => host.close());
await host.settle();
const bar = doc.querySelector('[data-qv-report-actions]');

const $ = (id) => bar.querySelector('#' + id);
const toasts = () => $('qvToasts').children.map((n) => n.textContent);
const plain = (value) => JSON.parse(JSON.stringify(value));

async function click(id) {
    const from = host.calls.length;
    await doc.dispatch('click', $(id));
    await host.settle();
    return host.calls.slice(from);
}

async function share(format) {
    await click('qvMore');
    return click(format === 'pptx' ? 'qvPptxItem' : 'qvHtmlItem');
}

function answered(payload) {
    return { raw: true, content: [{ type: 'text', text: JSON.stringify(payload) }], isError: false };
}

function clearToasts() {
    $('qvToasts').replaceChildren();
}

test('the bar stands outside the report\'s body and speaks the host\'s language', () => {
    assert.equal(bar.parentNode, doc.documentElement);
    assert.equal($('qvRefresh').getAttribute('aria-label'), '최신 데이터로 갱신');
    assert.equal($('qvRefresh').hidden, false);
    const menu = $('qvMoreMenu').textContent;
    assert.match(menu, /공유하기/);
    assert.match(menu, /PPT.*고른 화면마다 한 장/);
    assert.match(menu, /HTML.*파일 하나/);
});

test('the bar stands in a strip of its own above the document, so it covers none of the report', () => {
    assert.deepEqual(htmlStyle['padding-top'], { value: '48px', priority: 'important' });
    // The screen reader takes the strip out of a captured view's coordinates by this height.
    assert.equal(doc.documentElement.getAttribute('data-qv-actions-band'), '48');
});

test('refresh reruns each Data Endpoint the app reads, one at a time, and says which could not be refreshed instead of redrawing', async () => {
    clearToasts();
    host.tools.ReadDataEndpoint = (args) => (args.endpointId === 'ep-items'
        ? host.toolError('{"error":"the endpoint failed to run: timeout"}') : answered(SALES));

    const calls = await click('qvRefresh');

    assert.deepEqual(calls.map((c) => [c.name, c.arguments]), [
        ['ReadDataEndpoint', { endpointId: 'ep-sales', limit: 1, snapshot: 'refresh' }],
        ['ReadDataEndpoint', { endpointId: 'ep-items', limit: 1, snapshot: 'refresh' }],
    ]);
    assert.equal(host.reloads, 0);
    assert.deepEqual(toasts(), [
        'dataset_2 은(는) 갱신하지 못해 전의 숫자를 그대로 둡니다 — the endpoint failed to run: timeout',
        '나머지는 갱신했습니다. 앱을 다시 열면 새 숫자가 보입니다.',
    ]);
    assert.equal($('qvRefresh').disabled, false);
});

test('a host that cannot load the app anew leaves the new result for the next opening, and says so', async () => {
    clearToasts();
    host.tools.ReadDataEndpoint = () => answered(SALES);
    host.reload = () => host.rpcError(-32601, 'Method not found: quvi/reload');

    await click('qvRefresh');

    assert.equal(host.reloads, 1);
    assert.deepEqual(toasts(), ['나머지는 갱신했습니다. 앱을 다시 열면 새 숫자가 보입니다.']);
    assert.equal($('qvRefresh').disabled, false);
    host.reload = () => ({});
});

test('HTML is not made while a dataset is still loading — a half-filled view would become the file', async () => {
    clearToasts();
    let release;
    host.tools.ReadDataEndpoint = () => new Promise((resolve) => { release = resolve; });
    const read = frame.fetch('/api/datasets/dataset_0');
    await host.settle();

    const calls = await share('html');

    assert.deepEqual(calls, []);
    assert.deepEqual(toasts(), ['보고서를 불러오는 중입니다. 화면이 다 그려진 뒤 다시 시도하세요.']);
    release(answered(SALES));
    assert.equal((await read).status, 200);
});

test('HTML is made from the report\'s document and the answers the app received, and saved through the host', async () => {
    clearToasts();
    host.tools.ExportReportHtml = () => ({
        success: true, data: { file: { name: '월별 매출.html', mimeType: 'text/html', bytes: 17, text: '<html>file</html>' } },
    });
    const downloads = host.downloads.length;

    await click('qvMore');
    const pending = click('qvHtmlItem');
    const script = doc.querySelector('script[src="report-document.js"]');
    assert.ok(script, 'the document is loaded only when HTML is chosen');
    frame.__quviReportDocument = '<html><body>report</body></html>';
    script.onload();
    await pending;
    await host.settle();

    const call = host.calls.filter((c) => c.name === 'ExportReportHtml').at(-1);
    const args = plain(call.arguments);
    assert.equal(args.html, '<html><body>report</body></html>');
    assert.deepEqual(args.notices, []);
    assert.equal(args.title, '월별 매출');
    assert.equal(args.language, 'ko');
    assert.deepEqual(Object.keys(args.datasets), ['0']);
    assert.deepEqual(args.datasets['0'].data, SALES.rows);
    assert.deepEqual(plain(host.downloads.slice(downloads)), [{
        contents: [{ type: 'resource', resource: { uri: '월별 매출.html', mimeType: 'text/html', text: '<html>file</html>' } }],
    }]);
    assert.equal(frame.__quviReportDocument, undefined);
});

const VIEW = {
    kind: 'screen',
    label: '월별 매출',
    layout: {
        width: 1280,
        height: 720,
        blocks: [
            { id: 'b0', label: '월별 매출 추이', kinds: ['chart'], row: 0, x: 0, y: 0, w: 640, h: 300, gapBefore: 0 },
            { id: 'b1', label: '지점별 실적', kinds: ['table'], row: 0, x: 640, y: 0, w: 640, h: 300, gapBefore: 0 },
        ],
        elements: [
            { kind: 'text', x: 10, y: 10, w: 200, h: 20, blockId: 'b0', runs: [{ text: '월별 매출 추이' }] },
            { kind: 'image', x: 10, y: 40, w: 600, h: 250, blockId: 'b0', image: 'data:image/png;base64,AAAA' },
        ],
    },
};

test('PPT captures the current view at once, previews with coordinates only, and saves the deck through the host', async () => {
    clearToasts();
    nextView = VIEW;
    host.tools.PlanReportPptx = () => host.pending();
    host.tools.ExportReportPptx = () => ({
        success: true, data: { file: { name: '월별 매출.pptx', mimeType: PPTX, bytes: 4, base64: 'UEsDBA==' } },
    });

    await share('pptx');

    assert.equal($('pptxCaptureBar').hidden, false);
    assert.equal($('pptxCaptureCount').textContent, '1장 담김');
    assert.deepEqual(toasts(), ['월별 매출 — 1장째로 담았습니다.']);
    // Capturing the same view again adds no slide.
    clearToasts();
    await click('pptxCaptureAdd');
    assert.deepEqual(toasts(), ['이미 담긴 화면입니다.']);
    // A refresh would load the document anew and lose what was captured.
    clearToasts();
    assert.deepEqual(await click('qvRefresh'), []);
    assert.deepEqual(toasts(), ['화면을 담는 동안에는 갱신하지 않습니다. 담기를 마치거나 취소한 뒤 갱신하세요.']);

    const planCalls = await click('pptxCapturePreview');
    assert.equal($('pptxExportModal').hidden, false);
    assert.deepEqual(planCalls.map((c) => c.name), ['PlanReportPptx']);
    const slide = plain(planCalls[0].arguments.slide);
    assert.deepEqual(slide.blocks, [
        { id: 'b0', row: 0, x: 0, y: 0, w: 640, h: 300, gapBefore: 0 },
        { id: 'b1', row: 0, x: 640, y: 0, w: 640, h: 300, gapBefore: 0 },
    ]);
    assert.deepEqual(slide.selection, [['b0', 'b1']]);
    const sent = JSON.stringify(slide);
    assert.ok(!sent.includes('월별 매출 추이'), sent);
    assert.ok(!sent.includes('지점별 실적'), sent);
    assert.ok(!sent.includes('base64'), sent);

    const downloads = host.downloads.length;
    const exportCalls = await click('pptxExportConfirm');

    assert.deepEqual(exportCalls.map((c) => c.name), ['ExportReportPptx']);
    const deck = plain(exportCalls[0].arguments.deck);
    assert.equal(deck.title, '월별 매출');
    assert.equal(deck.slides.length, 1);
    assert.equal(deck.slides[0].title, '월별 매출');
    assert.deepEqual(deck.slides[0].selection, [['b0', 'b1']]);
    assert.equal(deck.slides[0].elements[1].image, 'data:image/png;base64,AAAA');
    assert.deepEqual(plain(host.downloads.slice(downloads)), [{
        contents: [{ type: 'resource', resource: { uri: '월별 매출.pptx', mimeType: PPTX, blob: 'UEsDBA==' } }],
    }]);
    assert.equal($('pptxCaptureBar').hidden, true);
    assert.equal($('pptxExportModal').hidden, true);
});

test('a save the person declines keeps what was captured', async () => {
    clearToasts();
    nextView = VIEW;
    host.download = () => host.rpcError(-32000, 'Download denied by user');

    await share('pptx');
    await click('pptxCapturePreview');
    await click('pptxExportConfirm');

    assert.equal($('pptxCaptureBar').hidden, false);
    assert.deepEqual(toasts(), ['월별 매출 — 1장째로 담았습니다.']);
    await click('pptxCaptureCancel');
    assert.equal($('pptxCaptureBar').hidden, true);
    host.download = () => ({});
});

test('a format the deployment closed is no longer offered, and Share goes when none is left', async () => {
    clearToasts();
    host.tools.ExportReportHtml = () => host.toolError(
        "'ExportReportHtml' is not available to this person: the screen it serves is closed to them.");

    await share('html');

    assert.equal($('qvHtmlItem').hidden, true);
    assert.equal($('qvMoreGroup').hidden, false);
    assert.deepEqual(toasts(), ['이 배포에서는 HTML 로 내려받지 않습니다.']);

    clearToasts();
    nextView = VIEW;
    // An app whose manifest does not declare the tool: the host refuses it before anything is called.
    delete host.tools.PlanReportPptx;
    await share('pptx');
    await click('pptxCapturePreview');

    assert.equal($('qvPptxItem').hidden, true);
    assert.equal($('qvMoreGroup').hidden, true);
    assert.equal($('pptxCaptureBar').hidden, true);
    assert.equal($('qvRefresh').hidden, false);
});

test('refresh that reruns every Data Endpoint asks the host to load the document anew, and takes no second press meanwhile', async () => {
    clearToasts();
    host.tools.ReadDataEndpoint = () => answered(SALES);
    const reloads = host.reloads;

    const calls = await click('qvRefresh');

    assert.deepEqual(calls.map((c) => c.arguments.endpointId), ['ep-sales', 'ep-items']);
    assert.equal(host.reloads, reloads + 1);
    assert.deepEqual(toasts(), []);
    assert.equal($('qvRefresh').disabled, true);
    assert.deepEqual(await click('qvRefresh'), []);
});
