// The Universes screen tests' stand-in for web_quvi's REST: the console's side of the port (fake-host) answering the tools the
// screen's apiGet/apiPost now call (core/universes-api.js), in the shapes the server gives — a ReadUniverses view's body and a
// ReadResources area's value inside the operator-tool envelope, an EditUniverses/EditResources op's apply answer inside the person's
// decision. A handler that throws `refuse(text)` is a tool refusal with the server's words. Every call lands in `host.calls`.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { host } from './fake-host.mjs';

export { host };

const read = (key, body) => ({ success: true, data: { view: key, body } });
const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });

/** A tool refusal — the screen gets an Error whose message is `text`. */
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

function valueOf(entry, args) {
    return typeof entry === 'function' ? entry(args) : entry;
}

/**
 * Puts the handlers up and connects the host once (`connect: false` when the page helper connected it).
 *
 * @param spec `{ own, views: { universes, sources(args), assignmentConditions, dbSources }, areas: { approvalRules, tableOwners, users },
 *             edits: { 'EditUniverses:rename'(args), 'EditResources:approvalRules:update'(args) } }` — a view or area without an
 *             entry answers `[]`; an edit without one answers `null` as its result. `own` is the Universe the connection stands in.
 */
export async function universesTools(spec = {}, { connect = true } = {}) {
    const views = spec.views || {};
    const areas = spec.areas || {};
    const edits = spec.edits || {};
    host.tools.ReadVersions = () => (spec.own === null ? host.toolError('no universe') : read('main', { universeId: spec.own ?? 1 }));
    host.tools.ReadUniverses = a => answer(() => valueOf(views[a.view] ?? [], a), body => read(a.view, body));
    host.tools.ReadResources = a => answer(() => valueOf(areas[a.area] ?? [], a), value => read(a.area, { value }));
    host.tools.EditUniverses = a => answer(() => valueOf(edits['EditUniverses:' + a.op] ?? null, a), decided);
    host.tools.EditResources = a => answer(() => valueOf(edits['EditResources:' + a.area + ':' + a.op] ?? null, a), decided);
    if (connect && !universesTools.connected) {
        universesTools.connected = true;
        await host.connect();
    }
    return host;
}

/** The calls of one tool, arguments only. */
export function callsOf(name) {
    return host.calls.filter(c => c.name === name).map(c => c.arguments);
}

export const tick = async (n = 12) => { for (let i = 0; i < n; i++) await new Promise(r => setTimeout(r, 0)); };
