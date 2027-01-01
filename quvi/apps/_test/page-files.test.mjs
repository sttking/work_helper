// Purpose: invariant — the console makes the file of a page it shows, an app saved before this existed included: the script it puts ahead
// of the page offers a report's app PDF beside PPT and HTML in the app's own Share, though its bundle holds an older bar and its
// manifest names no such tool; any other page gets no bar, only what the person needs to pick screens; a draft in the Canvas offers no
// Share; a format the console did not name is not offered; and asked from the conversation, the file is made of the screens held without
// the person picking.
//
// Rule: QAP-C17, QAP-C44
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { host } from './fake-host.mjs';
import { MiniDocument } from './mini-dom.mjs';

const kit = (file) => fs.readFileSync(new URL('../_kit/' + file, import.meta.url), 'utf8');
const DATASETS = 'window.__quviReport = ' + JSON.stringify({
    reportId: 7, title: '월별 매출', datasets: { dataset_0: 'ep-sales' }, embedded: [], labels: {},
}) + ';';
// The bar as an older bundle holds it: it takes the hand when it is there, and would stand a second bar.
const OLD_BAR = 'if (typeof window.__qvReportActions === "function") { window.oldBar = window.__qvReportActions(); }';
const view = (label) => ({ kind: 'screen', label, layout: { width: 1280, height: 720,
    blocks: [{ id: 'b0', label, kinds: ['chart'], row: 0, x: 0, y: 0, w: 640, h: 300, gapBefore: 0 }],
    elements: [{ kind: 'text', x: 10, y: 10, w: 200, h: 20, blockId: 'b0', runs: [{ text: label }] }] } });
const plain = (value) => JSON.parse(JSON.stringify(value));
host.context = { ...host.context, lang: 'ko-KR' };
const ports = [];
// The mini document has no styles; what is set on one is kept.
const styles = new WeakMap();
Object.defineProperty(Object.getPrototypeOf(new MiniDocument().documentElement), 'style', {
    get() {
        if (!styles.has(this)) styles.set(this, { setProperty() {} });
        return styles.get(this);
    },
    set(value) { styles.set(this, value); },
});
after(() => { host.close(); ports.forEach((port) => port.close()); });

/** A page with the console's script ahead of it, and the console's side of the port. */
async function page({ report = false, canvas = false, formats = ['pptx', 'pdf', 'html'] } = {}) {
    const doc = new MiniDocument();
    const createElement = doc.createElement.bind(doc);
    doc.createElement = (tag) => (tag === 'canvas' ? { getContext: () => ({}) } : createElement(tag));
    const htmlStyle = {};
    doc.documentElement.style = { setProperty: (name, value) => { htmlStyle[name] = value; } };
    const heard = [];
    const frame = vm.createContext({
        console, URLSearchParams, MessageChannel, MessagePort, MessageEvent, Response, clearTimeout,
        setTimeout: (fn, ms) => ((ms || 0) >= 1000 ? 0 : setTimeout(fn, ms)),
        parent: globalThis.parent, location: { hash: '#nonce=n1&host=http%3A%2F%2Fconsole' }, navigator: { language: 'en-US' },
        screen: { availHeight: 1000 }, document: doc, addEventListener: (type, fn) => { if (type === 'message') heard.push(fn); },
    });
    frame.window = frame;
    const shell = `(function () { var quviPageFiles = { css: '.shell{}', canvas: ${canvas} };\n window.kitShell = quviPageFiles;\n`
        + [kit('page-files.js'), kit('report-layout.js'), kit('report-actions.js')].join('\n') + '\n})();';
    vm.runInContext(shell, frame, { filename: 'shell' });
    let next = view('첫 화면');
    frame.__qvReportLayout.read = () => Promise.resolve(structuredClone(next));
    // What the browser draws is seen in the e2e; here a screen is its label and has two pages.
    const made = [];
    frame.__qvReportLayout.shownPart = () => ({ root: null, kind: 'screen', label: next.label });
    frame.kitShell.pdf = {
        take: () => Promise.resolve({ signature: next.label, pages: [1, 2].map((n) => ({ name: next.label + n, w: 842, h: 595, scale: 1, box: { w: 800 }, at: { x: 0, y: 0 }, doc: { ground: '#fff' } })) }),
        draw: (page) => { made.push(page.name); return Promise.resolve({ jpeg: 'data:,' + page.name }); },
        file: (pages, pictures, title) => Promise.resolve(title + ':' + pages.map((p, i) => pictures[i].jpeg).join('|')),
    };
    if (report) {
        vm.runInContext(DATASETS, frame);
        vm.runInContext(kit('report-compat.js'), frame);
        vm.runInContext(OLD_BAR, frame);
    }
    const { port1, port2 } = new MessageChannel();
    ports.push(port1);
    const calls = [];
    const saved = [];
    const told = [];
    const answers = { call: () => ({ failed: false, text: '', data: { success: true, data: { file: { name: '첫 화면.pdf', base64: 'JVBERg==' } } } }) };
    port1.onmessage = (e) => {
        const m = e.data;
        if (m.ask === undefined) { told.push(m); return; }
        if (m.call) calls.push(m.call); else saved.push(m.save);
        const answer = m.call ? answers.call(m.call) : (answers.save ? answers.save() : undefined);
        port1.postMessage(answer instanceof Error ? { answer: m.ask, error: answer.message } : { answer: m.ask, result: answer });
    };
    const message = (over = {}) => ({ source: frame.parent, origin: 'http://console', ports: [port2], stopImmediatePropagation() {},
        data: { type: 'quring-page-files', formats, title: '우리 앱', lang: 'ko', theme: 'light', sight: { top: 100, height: 500 } }, ...over });
    await host.settle();
    if (host.port) ports.push(host.port);
    const settle = async () => { for (let i = 0; i < 4; i++) await host.settle(); };
    let id = 0;
    const at = {
        frame, doc, calls, drawn: made, saved, told, answers, htmlStyle, message, heard,
        show: (label) => { next = view(label); },
        bars: () => doc.querySelectorAll('[data-qv-report-actions]'),
        $: (name) => doc.querySelector('[data-qv-report-actions]').querySelector('#' + name),
        async click(name) { await doc.dispatch('click', at.$(name)); await settle(); },
        async make(format, how = {}) {
            const mine = ++id;
            port1.postMessage({ id: mine, make: format, ...how });
            await settle();
            return told.find((m) => m.done === mine);
        },
    };
    heard.forEach((fn) => fn(message()));
    await settle();
    return at;
}

test('an app saved from a report before PDF existed offers it in its own Share, and the console makes and saves it', async () => {
    const at = await page({ report: true });

    assert.equal(at.bars().length, 1);
    assert.equal(at.frame.oldBar, undefined);
    assert.deepEqual(plain(at.told), [{ own: true }]);
    assert.match(at.$('qvMoreMenu').textContent, /공유하기.*PPT.*PDF.*보이는 모습 그대로.*HTML/s);
    assert.equal(at.$('qvPdfItem').hidden, false);

    await at.click('qvPdfItem');
    assert.equal(at.$('pptxCaptureBar').hidden, false);
    await at.click('pptxCapturePreview');
    assert.equal(at.$('pptxExportTitle').textContent, 'PDF 로 내려받기');
    await at.click('pptxExportConfirm');

    // The page draws it and no server is asked; each page is drawn once, for the preview and the file.
    assert.deepEqual(at.calls, []);
    assert.deepEqual(plain(at.drawn), ['첫 화면1', '첫 화면2']);
    assert.deepEqual(plain(at.saved), [{ uri: '월별 매출.pdf', mimeType: 'application/pdf', blob: '월별 매출:data:,첫 화면1|data:,첫 화면2' }]);
    assert.equal(at.$('pptxCaptureBar').hidden, true);
    // Nothing of it went through the app's own port, whose manifest names no such tool.
    assert.deepEqual(host.calls.filter((c) => /^(Plan|Export)/.test(c.name)), []);
});

test('a format the console did not name is not offered, and Share goes when it names none', async () => {
    const at = await page({ report: true, formats: ['pptx', 'html'] });
    assert.equal(at.$('qvPdfItem').hidden, true);
    assert.equal(at.$('qvPptxItem').hidden, false);
    assert.match((await at.make('pdf')).error, /PDF 로 내려받지 않습니다/);

    const none = await page({ report: true, formats: [] });
    assert.equal(none.$('qvMoreGroup').hidden, true);
});

test('a page that is no report has no bar and no strip, and the person picks its screens and gets the file', async () => {
    const at = await page();
    assert.deepEqual(plain(at.told), [{ own: false }]);
    assert.equal(at.$('qvMore'), null);
    assert.deepEqual(at.htmlStyle, {});

    assert.deepEqual(plain(await at.make('pdf')), { done: 1 });
    assert.equal(at.$('pptxCaptureBar').hidden, false);
    // What stands over the page stands where the person sees it.
    assert.equal(at.$('qvSight').style.top, '100px');
    // The save the person declined keeps what was captured.
    at.answers.save = () => new Error('Download denied by user');
    await at.click('pptxCapturePreview');
    await at.click('pptxExportConfirm');
    assert.equal(at.$('pptxCaptureBar').hidden, false);

    assert.deepEqual(plain(await at.make('html')), { done: 2, datasets: {} });
});

test('a draft in the Canvas offers no Share, also when it is a report\'s document', async () => {
    const at = await page({ report: true, canvas: true });
    assert.deepEqual(plain(at.told), [{ own: false }]);
    const group = at.$('qvMoreGroup');
    assert.ok(!group || group.hidden);
});

test('asked from the conversation, each screen is held and the last one makes the file of them all', async () => {
    const at = await page();
    assert.deepEqual(plain(await at.make('pdf', { now: true, add: true })), { done: 1, slides: 1, pages: 2 });
    assert.deepEqual(at.calls, []);

    at.show('둘째 화면');
    assert.deepEqual(plain(await at.make('pdf', { now: true })), { done: 2, slides: 2, pages: 4 });
    assert.deepEqual(at.calls, []);
    assert.deepEqual(plain(at.saved.map((s) => s.blob)), ['우리 앱:data:,첫 화면1|data:,첫 화면2|data:,둘째 화면1|data:,둘째 화면2']);
    assert.equal(at.$('pptxCaptureBar').hidden, true);
});

test('screens held for one format are not made into another', async () => {
    const at = await page();
    await at.make('pdf', { now: true, add: true });
    assert.match((await at.make('pptx', { now: true })).error, /PDF 로 화면을 담는 중/);
    assert.equal(at.saved.length, 0);
});

test('only the console that framed the page is heard', async () => {
    const at = await page();
    const before = at.told.length;
    at.heard.forEach((fn) => fn(at.message({ origin: 'http://elsewhere' })));
    at.heard.forEach((fn) => fn(at.message({ source: {} })));
    await host.settle();
    assert.equal(at.told.length, before);
});
