// The MCP Servers screen tests' stand-in for web_quvi's REST: the console's side of the port (fake-host) answering the tools the
// screen's apiGet/apiPost now call (core/mcp-servers-api.js), in the shapes the server gives — ReadResources area mcpServers' value
// (the catalog) and detail (one row with its versions and its tools or usages) inside the operator-tool envelope, area
// mcpGatewayToolPolicies' value, an EditResources test's result as it is and any other op's area result inside the person's decision. A handler that throws
// `refuse(text)` is a tool refusal with the server's words; one that returns a Promise answers when it settles.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { host } from './fake-host.mjs';
import { MiniDocument } from './mini-dom.mjs';
import { domUtils } from './query-guard-tools.mjs';

export { host };

const read = body => ({ success: true, data: { body } });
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

/**
 * The globals web_quvi's MCP Server tests set by bare name, a MiniDocument as the page, and the host connected once.
 * Messages come back as their keys with the arguments after a space.
 */
export async function mcpServersPage(markup = '<div id="pane"></div>') {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.InfoTip = { html: text => `<span class="info-tip">${text}</span>` };
    globalThis.CSS = { escape: s => String(s) };
    globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
    globalThis.DOMUtils = domUtils();
    globalThis.SemanticUtils = { showAlert() {} };
    doc.body.innerHTML = markup;
    if (!mcpServersPage.connected) {
        mcpServersPage.connected = true;
        await host.connect();
    }
    return doc;
}

/**
 * Puts the handlers up.
 *
 * @param spec `{ catalog(), detail(id), policies(), universes(), ops: { name(values, id, test) } }` — catalog is
 *             area mcpServers' value `{ approvalRequired, oauthCallbackUrl, servers: [row] }`, detail one row with `tools`/`usages`/`versions`,
 *             policies area mcpGatewayToolPolicies' value `{ defaultAllow, tools: [{ id, source, known, ... }] }`
 */
export function mcpServersTools(spec = {}) {
    const ops = spec.ops || {};
    host.tools.ReadResources = (a) => answer(async () => {
        if (a.area === 'mcpServers') {
            if (a.view === 'folders') return { folders: [] };
            return a.id != null ? { id: a.id, detail: await spec.detail(a.id) }
                : { value: spec.catalog ? await spec.catalog() : { servers: [] } };
        }
        if (a.area === 'mcpGatewayToolPolicies') return { value: spec.policies ? await spec.policies() : { defaultAllow: true, tools: [] } };
        throw refuse('no area ' + a.area);
    }, read);
    host.tools.ReadUniverses = (a) => answer(() => (spec.universes ? spec.universes() : []), body => ({ success: true, data: { view: a.view, body } }));
    host.tools.EditResources = (a) => answer(() => (ops[a.op] ? ops[a.op](a.values || {}, a.id, a.test) : {}),
        body => (a.op === 'test' ? { success: true, data: { area: a.area, test: a.test, result: body } } : decided(body)));
    return host;
}
