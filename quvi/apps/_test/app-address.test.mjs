// Purpose: invariant — the admin app opens at the in-app address its host tells it (where a refresh or a bookmark left the
// person), an address it does not know or does not open for the person lands on the first screen, and every move it makes —
// a link, a redirect, back and forward — is told to the host, so the console address always names the screen that stands.
// Rule: QAP-C4
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
globalThis.SemanticUtils = { showAlert: () => {} };

// The frame's own session history (state only — a sandboxed document has no URL of its own); back fires popstate.
const popListeners = [];
globalThis.addEventListener = (type, fn) => { if (type === 'popstate') popListeners.push(fn); };
const realHistory = {
    entries: [null], at: 0,
    pushState(state) { this.entries = this.entries.slice(0, this.at + 1).concat([state]); this.at++; },
    replaceState(state) { this.entries[this.at] = state; },
    async go(delta) {
        this.at += delta;
        await Promise.all(popListeners.map(fn => fn({ state: this.entries[this.at] })));
        await new Promise(r => setTimeout(r, 0));
    }
};
globalThis.history = realHistory;

const { frameLocation } = await import('../admin/core/frame-history.js');
const { Screens, navigate, redirect } = await import('../admin/core/screens.js');
const { followAddress, ADDRESS_CHANGED } = await import('../admin/core/app-address.js');
const { GATES } = await import('../admin/registry.js');
const { useRoles, holdsAny } = await import('../admin/core/roles.js');

doc.body.innerHTML = `
  <div id="history-content"></div>
  <div id="evalRuns-content" hidden></div>
  <div id="evalRun-content" hidden></div>
  <div id="versions-content" hidden></div>
  <div id="query-guard-pool-content" hidden></div>`;

const screen = (root, gate, match) => ({ root, gate, match, load: async () => ({ open: () => {} }) });
const SCREENS = [
    screen('history-content', 'TRACE', p => p === '/admin/trace'),
    screen('evalRuns-content', 'EVAL', p => p === '/admin/eval/runs'),
    screen('evalRun-content', 'EVAL', p => /^\/admin\/eval\/runs\/\d+$/.test(p)),
    screen('versions-content', 'VERSION', p => p === '/admin/versions'),
    screen('query-guard-pool-content', 'QUERY_GUARD', p => p === '/admin/query-guard')
];
const start = () => Screens.start({
    screens: SCREENS, opens: gate => !!GATES[gate] && holdsAny(GATES[gate]), gateRoles: gate => GATES[gate] || [],
    landing: () => '/admin/trace'
});
const standing = () => SCREENS.map(s => s.root).filter(id => !doc.getElementById(id).hidden);
const here = () => frameLocation.pathname + frameLocation.search + frameLocation.hash;

function host() {
    const told = [];
    return { told, notify: (method, params) => { assert.equal(method, ADDRESS_CHANGED); told.push(params.address); } };
}

useRoles(['AUDITOR']);

// First, while the frame's history is still the document's own first entry.
test('no address opens the first screen, and the host is told the first screen', async () => {
    const h = host();
    followAddress(undefined, h.notify);
    await start();
    assert.deepEqual(standing(), ['history-content']);
    assert.deepEqual(h.told, ['/admin/trace']);
});

test('an address it does not know lands on the first screen, and the host is told the first screen', async () => {
    const h = host();
    followAddress('/admin/nowhere', h.notify);
    await start();
    assert.deepEqual(standing(), ['history-content']);
    assert.equal(here(), '/admin/trace');
    assert.equal(h.told.at(-1), '/admin/trace');
});

test('the address the host tells opens that screen, query and fragment included', async () => {
    followAddress('/admin/eval/runs/142?status=FAIL#cases', () => {});
    await start();
    assert.deepEqual(standing(), ['evalRun-content']);
    assert.equal(here(), '/admin/eval/runs/142?status=FAIL#cases');
});

test('a screen closed to the person lands on the first screen, and the host is told that', async () => {
    const h = host();
    followAddress('/admin/query-guard?tab=log', h.notify);
    await start();
    assert.deepEqual(standing(), ['history-content']);
    assert.equal(h.told.at(-1), '/admin/trace');
});

test('every move is told — a link, a redirect, and back and forward to the address returned to', async () => {
    const h = host();
    followAddress(undefined, h.notify);
    h.told.length = 0;
    await navigate('/admin/eval/runs');
    await navigate('/admin/eval/runs/142?status=FAIL');
    await redirect('/admin/versions');
    assert.deepEqual(h.told, ['/admin/eval/runs', '/admin/eval/runs/142?status=FAIL', '/admin/versions']);

    await realHistory.go(-1);
    assert.deepEqual(standing(), ['evalRuns-content']);
    assert.equal(h.told.at(-1), '/admin/eval/runs');
    await realHistory.go(1);
    assert.deepEqual(standing(), ['versions-content']);
    assert.equal(h.told.at(-1), '/admin/versions');
});
