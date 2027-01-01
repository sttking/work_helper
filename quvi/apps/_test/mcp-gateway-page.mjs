// The MCP Gateway screen on the test DOM, as web_quvi's mcp-gateway tests stood it up: the screen's markup from index.html (sort heads
// taken out — mini-dom does not know table-sort's `:scope`), messages that read as their keys with the arguments after a space, the
// app's own escape and loading, the frame address, and the console's side of the port answering the tools the screen's apiGet and
// apiPost now call (core/mcp-gateway-api.js) in the shapes the server gives — a ReadResources area's value inside its body, a view's
// body, ReadAuditLog's page of lines, an EditResources op's result inside the person's decision (op test: with no card, straight). Each test file gets one screen — the module keeps its state, as the
// page did. Not a `*.test.mjs` — `node --test` does not run it by itself.
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import { screenMarkup } from './curation-page.mjs';
import { frameHistory, onFrameMove } from '../admin/core/frame-history.js';

export { host };

/** Toasts the screen raised — `{ message, type }`. */
export const toasts = [];
/** Every address the screen wrote, as `path?query#hash` — web_quvi's `history.replaceState` urls. */
export const addresses = [];
onFrameMove(address => addresses.push(address));

const body = (view, value) => ({ success: true, data: { view, body: value } });
const tested = (a, result) => ({ success: true, data: { area: a.area, test: a.test, result } });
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
 * The area value of mcpGuardrail for a web_quvi `/mcp-gateway/guardrail` answer — the tool carries each rule's fields beside its
 * counts under `<layer>:<id>`, and no Universe number on the universe layer (ReadVersions main gives it, see {@link gatewayTools}).
 */
export function guardrailArea(overview) {
    const layer = (name, v) => v && {
        ...(v.universeName != null ? { universeName: v.universeName } : {}),
        mode: v.mode, editable: v.editable,
        rules: (v.rules || []).map(r => ({ id: name + ':' + r.id, ...r.rule, detections: r.detections, falsePositives: r.falsePositives }))
    };
    const out = { deployment: layer('deployment', overview.deployment) };
    if (overview.universe) out.universe = layer('universe', overview.universe);
    out.alwaysOn = overview.alwaysOn || [];
    out.countDays = overview.countDays;
    return out;
}

/** The area value of mcpGatewayToolPolicies for a web_quvi `/mcp-gateway/tool-policies` answer — rows carry the tool's name as id. */
export function policiesArea(policies) {
    return { defaultAllow: policies.defaultAllow, tools: policies.tools.map(({ name, ...rest }) => ({ id: name, ...rest })) };
}

/**
 * Puts the handlers up (once per call; a later call replaces them).
 *
 * @param spec `{ areas: { <area>(args) }, views: { '<area>.<view>'(filters) }, edits: { <area>: { <op>(values, id) } },
 *             auditLog(args), universes(), universeId }` — an area handler returns the area's value, a view handler its body, an edit
 *             handler the area's apply result (its `values` is undefined when the call carries none; op `test` answers its result at
 *             once), auditLog the page ReadAuditLog's body holds; any of them may return a promise (held until the test resolves it) or throw `refuse(text)`.
 *             An area, view or op with no handler is refused as the server refuses an unknown one.
 */
export function gatewayTools(spec = {}) {
    const areas = spec.areas || {};
    const views = spec.views || {};
    const edits = spec.edits || {};
    host.tools.ReadResources = a => answer(() => {
        if (a.view) {
            const view = views[a.area + '.' + a.view];
            if (!view) throw refuse(a.area + ' has no view `' + a.view + '`');
            return view(a.filters || {});
        }
        if (!areas[a.area]) throw refuse('unknown area ' + a.area);
        return areas[a.area](a);
    }, value => (a.view ? body(a.view, value) : body(a.area, { ops: [], editable: true, fields: [], value })));
    host.tools.EditResources = a => answer(() => {
        const op = (edits[a.area] || {})[a.op];
        if (!op) throw refuse(a.area + ' takes no op ' + a.op);
        return op(a.values, a.id);
    }, value => (a.op === 'test' ? tested(a, value) : decided(value)));
    host.tools.ReadAuditLog = a => answer(() => {
        if (!spec.auditLog) throw refuse('the Audit Log cannot be read here');
        return spec.auditLog(a);
    }, value => body(a.view, value));
    host.tools.ReadUniverses = a => answer(() => (spec.universes ? spec.universes(a) : []), list => body(a.view, list));
    host.tools.ReadVersions = () => body('main', { universeId: spec.universeId ?? 1 });
    return host;
}

/**
 * Puts the MCP Gateway screen up at `address` (`/admin/mcp-gateway#…`), connects the fake host, mounts the screen and returns the
 * document and the screen (not yet opened). Set the handlers with {@link gatewayTools} before opening.
 */
export async function gatewayPage(address = '/admin/mcp-gateway') {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
    globalThis.SemanticUtils = { showAlert: (message, type) => { toasts.push({ message, type }); } };
    globalThis.InfoTip = { html: text => `<span class="info-tip">${text}</span>` };
    globalThis.CSS = { escape: s => String(s) };
    await import('../admin/shared/escape.js');
    await import('../admin/shared/dom-utils.js');
    doc.body.innerHTML = screenMarkup('mcp-gateway-content').replace(/ data-sort="[^"]*"/g, '');
    frameHistory.replaceState(null, '', address);
    addresses.length = 0;
    await host.connect();
    const { McpGateway } = await import('../admin/operations/mcp-gateway.js');
    McpGateway.mount();
    return { doc, McpGateway };
}

/** The last address's `#…` part — what web_quvi's tests read off `history.replaceState`. */
export function lastHash() {
    const last = addresses[addresses.length - 1] || '';
    const at = last.indexOf('#');
    return at < 0 ? '' : last.slice(at);
}
