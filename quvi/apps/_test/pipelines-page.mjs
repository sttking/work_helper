// The Pipelines screen tests' stand-in for web_quvi's REST and page: the globals the screen modules read by bare name (as web_quvi's
// pipeline tests set them) and the console's side of the port (fake-host) answering the tools core/pipelines-api.js calls, in the
// shapes the server gives — a ReadPipelines read's body inside the operator-tool envelope, an EditPipelines op's result inside the person's
// decision. Messages come back as their keys with the arguments after a space, so a test reads which sentence was drawn.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';
import { domUtils } from './query-guard-tools.mjs';

export { host };

export const read = (view, body) => ({ success: true, data: { view, body } });
export const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'done', result } } });

/** EditPipelines' fields as ReadPipelines lists them — the save takes what web_quvi's REST save took, upstream, Operator, freshness and notification included. */
export const TOOL_FIELDS = ['name', 'sourceKind', 'targetDbSourceId', 'targetSchema', 'scheduleCron', 'upstreamPipelineId', 'operatorUserId',
    'notification', 'freshnessMinutes', 'enabled', 'definition', 'sourceKey', 'runId', 'stream', 'from', 'to'];

export const toasts = [];

/** The globals, a MiniDocument as the page, and the host connected once. The frame address is `address`. */
export async function pipelinesPage(address = '/admin/pipelines') {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.CSS = { escape: s => String(s) };
    globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
    globalThis.DOMUtils = domUtils();
    globalThis.InfoTip = { html: text => `<span class="info-tip">${text}</span>` };
    globalThis.SemanticUtils = { showAlert: (message, type) => toasts.push({ message, type }) };
    globalThis.TimeText = { text: s => String(s), html: s => String(s) };
    globalThis.Loading = {
        html: () => '<div class="loading-status">common.loading</div>',
        failHtml: () => '<div class="loading-status loading-status--failed">common.loadFailed</div>',
        into(el) { el.innerHTML = this.html(); },
        button: async (btn, p) => p
    };
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    if (!pipelinesPage.connected) {
        pipelinesPage.connected = true;
        await host.connect();
    }
    return doc;
}

/** ReadPipelines without id or view — the list and the fields its save takes. */
export function listRead(rows, fields = TOOL_FIELDS) {
    return read('pipelines', { ops: [], editable: true, fields: fields.map(name => ({ name })), value: rows });
}
