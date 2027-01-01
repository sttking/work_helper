// The Query Guard screen tests' stand-in for web_quvi's REST: the console's side of the port (fake-host) answering the tools the
// screen's fetchJson now calls (core/query-guard-api.js), in the shapes the server gives — a ReadResources view's body inside the
// operator-tool envelope, an EditResources op's controller data inside the person's decision. A test says what each view and op
// answers; a handler that throws `refuse(text)` is a tool refusal with the server's words.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import fs from 'node:fs';
import vm from 'node:vm';
import { host } from './fake-host.mjs';
import { frameHistory } from '../admin/core/frame-history.js';

export { host };

const read = (view, body) => ({ success: true, data: { view, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });

/** A tool refusal — the screen gets an Error whose message is `text` (web_quvi's REST failure message). */
export function refuse(text) {
    return Object.assign(new Error(text), { refusal: true });
}

async function answer(fn, wrap) {
    try {
        return wrap(await fn());
    } catch (e) {
        if (e && e.refusal) return host.toolError(e.message);
        throw e;
    }
}

/**
 * Puts the handlers up and connects the host once.
 *
 * @param spec `{ views: { name(filters) }, ops: { name(values, id) }, sources: [...], catalog: [...] }` — a view or op
 *             without a handler answers `{}` (web_quvi's empty `data`); `sources` are the Universe's DB Sources (ReadUniverses view
 *             sources), `catalog` the DB Source names (view dbSources, `{dbSourceId, label, dbType}`).
 */
export async function queryGuardTools(spec = {}) {
    const views = spec.views || {};
    const ops = spec.ops || {};
    host.tools.ReadResources = (a) => answer(() => a.view ? (views[a.view] ? views[a.view](a.filters || {}) : {})
        : (views[''] ? views[''](a) : { value: [] }), body => read(a.view || 'queryGuard', body));
    host.tools.EditResources = (a) => answer(() => ops[a.op] ? ops[a.op](a.values || {}, a.id) : {}, decided);
    host.tools.ReadVersions = () => read('main', { universeId: 1 });
    host.tools.ReadUniverses = (a) => answer(() => a.view === 'sources' ? (spec.sources || []) : (spec.catalog || []),
        body => read(a.view, body));
    if (!queryGuardTools.connected) {
        queryGuardTools.connected = true;
        await host.connect();
    }
    return host;
}

/** The screen's address — web_quvi's `location.search` lives in the app's frame-history. */
export function atAddress(search) {
    frameHistory.replaceState(null, '', '/admin/query-guard' + (search || ''));
}

/** The real DOMUtils (the app's escape.js + dom-utils.js) — web_quvi's `dom-utils.mjs` `domUtils()`. */
export function domUtils() {
    const ctx = vm.createContext({});
    ctx.window = ctx;
    ctx.globalThis = ctx;
    for (const f of ['escape.js', 'dom-utils.js']) {
        vm.runInContext(fs.readFileSync(new URL('../admin/shared/' + f, import.meta.url), 'utf8'), ctx);
    }
    return ctx.DOMUtils;
}

/** window.TimeText and QuviServerTime as the app loads them (web_quvi's mini-dom put them up itself). */
export async function timeText() {
    globalThis.window = globalThis.window || globalThis;
    await import('../admin/shared/server-time.js');
    await import('../admin/shared/time-text.js');
    return globalThis.TimeText;
}
