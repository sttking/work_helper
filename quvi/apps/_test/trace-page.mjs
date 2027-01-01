// The Trace screens on the test DOM: the app's own escape, server clock, messages (Korean unless told — web_quvi's Trace tests
// render in Korean too) and TimeText, the person's roles, the fake host, and the frame address. The screens draw their whole
// root, so the page is only the three roots (list, Session detail, workflow detail).
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import '../admin/shared/escape.js';

export const alerts = [];

/** Puts the Trace roots up as the page at `address`, connects the fake host and returns the document. */
export async function tracePage(address, { roles, lang } = {}) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.SemanticUtils = { showAlert: (text, type) => { alerts.push([type, text]); } };
    await import('../admin/shared/dom-utils.js');
    await import('../admin/shared/server-time.js');
    const { useLanguage } = await import('../admin/shared/i18n.js');
    useLanguage(lang || 'ko');
    await import('../admin/shared/time-text.js');
    await import('../admin/shared/info-tip.js');
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    doc.body.innerHTML = '<div id="history-content"></div><div id="history-session-content"></div><div id="history-workflow-content"></div>';
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    await host.connect();
    return doc;
}

/** The arguments of the last call to `name` — of the given `view` when a tool has several (`workflows`, `trace`, `lines` when it names none). */
export function lastCall(name, view) {
    const fallback = { ListWorkflows: 'workflows', GetWorkflowTrace: 'trace', GetLog: 'lines' }[name];
    const call = host.calls.filter(c => c.name === name && (view === undefined || (c.arguments.view || fallback) === view)).at(-1);
    return call && call.arguments;
}

/** One page of quvi-data's trace list. */
export function tracePageOf(content, { page = 0, size = 20, totalElements = content.length, sort = null } = {}) {
    return { content, page, size, totalElements, sort };
}
