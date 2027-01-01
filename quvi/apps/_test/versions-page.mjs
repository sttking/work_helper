// The Version screen's page for tests — the globals web_quvi's version tests set, the screen's markup, the fake host connected and
// the frame's address set. Messages come back as their keys (with the arguments after `|`). `serveVersions` answers the reads the
// screen makes, the way the tools shape them: ReadVersions views inside `{ success, data: { view, body } }`,
// the connection's Version (view activeBranch) among them.
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';

export const VERSIONS_MARKUP = '<div id="versions-content">'
    + '<nav id="versionsTabs"><a data-tab="history"><span data-tab-count="history">0</span></a>'
    + '<a data-tab="pulls"><span data-tab-count="pulls">0</span><span id="vpPullsAttention" hidden></span></a>'
    + '<a data-tab="branches"><span data-tab-count="branches">0</span></a></nav>'
    + '<div id="vpView"></div><input id="vpSearch"><button id="vpSearchBtn"></button><button id="vpResetBtn"></button>'
    + '<span id="vpCountWrap" hidden><strong id="vpCount">0</strong></span>'
    + '<div id="vpTableWrap"><div class="admin-table-scroll"><table><thead id="vpHead"></thead><tbody id="vpRows"></tbody></table></div></div>'
    + '<div id="vpEmpty"><span id="vpEmptyText"></span></div>'
    + '<span id="vpPageInfo"></span><button id="vpPrev"></button><button id="vpNext"></button></div>';

export const key = (k, ...args) => [k, ...args.filter(a => a !== undefined)].join('|');

/** Puts the Version screen up at `/admin/versions` + `search`, connects the fake host and returns the document. */
export async function versionsPage({ search = '?tab=history', markup = VERSIONS_MARKUP, t = key } = {}) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t, has: () => false, lang: 'en' };
    globalThis.ICONS = new Proxy({}, { get: () => '' });
    globalThis.DOMUtils = {
        escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;'),
        personHtml: (userId, name) => userId ? '<span>' + (name || userId) + '</span>' : ''
    };
    globalThis.SemanticUtils = { showAlert() {} };
    globalThis.ConfirmDialog = { show: async () => false, discard: async () => true };
    globalThis.InfoTip = { html: () => '', htmlRaw: () => '' };
    // 이 DOM 에 없는 inline style — 병합 단추를 보일 때 쓴다.
    Object.defineProperty(Object.getPrototypeOf(doc.createElement('div')), 'style', {
        get() { return (this._style ||= {}); },
        configurable: true
    });
    doc.body.innerHTML = markup;
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', '/admin/versions' + search);
    await host.connect();
    return doc;
}

const ok = body => ({ success: true, data: { body } });

/**
 * Answers the screen's reads. `branches` carry their status (ACTIVE, PR_OPEN, CLOSED) and ReadVersions hands each status its own;
 * `pinned` is the versionId the connection stands on (view activeBranch); `main` defaults to the
 * newest history row. A field given as a function is called with the tool's arguments.
 */
export function serveVersions({ history = [], branches = [], pulls = [], mine = [], pinned, main, more = {} } = {}) {
    const val = (v, args) => (typeof v === 'function' ? v(args) : v);
    host.tools.ReadVersions = (args) => {
        const h = val(history, args);
        const mainRow = main || (h[0] ? { versionId: h[0].versionId } : null);
        if (args.view === 'activeBranch') return ok({ versionId: pinned == null ? null : val(pinned) });
        if (args.view === 'history') return ok(h);
        if (args.view === 'pullRequests') return ok(val(pulls, args));
        if (args.view === 'myPullRequests') return ok(val(mine, args));
        if (args.view === 'branches') return ok({ main: mainRow, branches: val(branches, args).filter(b => b.status === args.status) });
        if (more[args.view]) return ok(val(more[args.view], args));
        throw new Error('no ReadVersions view ' + args.view);
    };
    host.reads.ListSemanticTables = () => ({ tables: pinned == null ? [] : [{ tableId: 1, versionId: val(pinned), name: 't' }] });
    host.reads.ListExpressions = () => ({ expressions: [] });
    host.reads.ListJoins = () => ({ joins: [] });
}
