// The Suggestions screen on the curation page (curation-page.mjs): its root cut out of index.html, shown and mounted once. The reads
// web_quvi's tests answered by address (SemanticAPI.request) are answered here by tool — a test sets `reads(fn)`, and fn gets the
// tool's name and arguments. Messages come back as their keys with the arguments, toasts land in `toasts`, and the window
// listeners the screen hangs (resize) in `windowListeners`.
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';

export const READS = ['ReadProspector'];
export const toasts = [];
export const windowListeners = {};

// The screen's reads are tool calls to ListSuggestions (a view) and ReviewSuggestion (a preview). The tests name them by what they
// read: ListSuggestionQueue is view list, ListSuggestionBatches view batches, CountSuggestions view counts, GetSuggestion view one,
// GetSuggestionCard and CheckSuggestionGoldSql the ReviewSuggestion previews changes and goldSql. Arguments are the screen's own
// (page and size, not the tool's offset and limit) — the wire itself is locked in suggestions-api-tools-call.
const FILTERS = ['status', 'kind', 'action', 'source', 'q'];

function pick(args, names) {
    const out = {};
    for (const n of names) if (args[n] !== undefined) out[n] = args[n];
    return out;
}

/** The logical read a tool call is — `{ name, args }`, or null for a call that is not a read of the queue. */
export function logicalRead(tool, args) {
    if (tool === 'ListSuggestions') {
        const size = args.limit;
        const paging = size ? { page: (args.offset || 0) / size, size } : {};
        switch (args.view) {
            case 'batches': return { name: 'ListSuggestionBatches', args: { ...pick(args, FILTERS), ...paging } };
            case 'counts': return { name: 'CountSuggestions', args: pick(args, [...FILTERS, 'batch', 'loose']) };
            case 'one': return { name: 'GetSuggestion', args: pick(args, ['id']) };
            default: return { name: 'ListSuggestionQueue', args: { ...pick(args, [...FILTERS, 'sort', 'batch', 'loose']), ...paging } };
        }
    }
    if (tool === 'ReviewSuggestion' && args.preview === 'changes') return { name: 'GetSuggestionCard', args: { id: args.id } };
    if (tool === 'ReviewSuggestion' && args.preview === 'goldSql') return { name: 'CheckSuggestionGoldSql', args: { id: args.id } };
    return null;
}

/** The arguments of each call of one logical read, in order. */
export function readCalls(name) {
    return host.calls.map(c => logicalRead(c.name, c.arguments)).filter(r => r && r.name === name).map(r => r.args);
}

// What a tool answers for the value a test gave the read: the page's rows and total, the heads' page, the counts, the one item, and
// the card or the run as a preview's result.
function envelope(name, v) {
    if (v === host.pending() || (v && v.raw)) return v;
    const data = {
        ListSuggestionQueue: () => ({ items: v.content, total: v.totalElements, shownCount: v.content.length, truncated: false }),
        ListSuggestionBatches: () => ({ batches: v.batches.content, total: v.batches.totalElements, shownCount: v.batches.content.length,
            truncated: false, looseTotal: v.looseTotal, names: v.names }),
        CountSuggestions: () => v,
        GetSuggestion: () => ({ items: [v], total: 1, shownCount: 1, truncated: false }),
        GetSuggestionCard: () => ({ message: 'Nothing was written or closed.', preview: 'changes', result: v }),
        CheckSuggestionGoldSql: () => ({ message: 'Nothing was written.', preview: 'goldSql', result: v })
    }[name]();
    return { success: true, data };
}

let answer = () => null;
let judge = () => { throw new Error('no ReviewSuggestion judgement was served'); };

function serve(tool) {
    return (args) => {
        const read = logicalRead(tool, args);
        if (!read) return judge(args);
        const v = answer(read.name, read.args);
        return v && typeof v.then === 'function' ? v.then(x => envelope(read.name, x)) : envelope(read.name, v);
    };
}

/** Every read answers through `fn(name, args)` — a value, a Promise, `host.pending()` or `host.toolError(..)`. */
export function reads(fn) {
    answer = fn;
    host.tools.ListSuggestions = serve('ListSuggestions');
    host.tools.ReviewSuggestion = serve('ReviewSuggestion');
    host.tools.ReadProspector = args => fn('ReadProspector', args);
}

/** What ReviewSuggestion answers when it stands a card (not a preview) — the person's choice, as the host relays it. */
export function judging(fn) {
    judge = fn;
}

/** The queue's one page as the queue read answers it. */
export function page(rows, total = rows.length) {
    return { content: rows, totalElements: total, totalPages: total ? 1 : 0, number: 0, size: 20 };
}

export const NO_COUNTS = { cells: {}, byStatus: {}, bySource: {} };

/** Puts the screen up at `address` (the frame's), mounts it and returns the document and the module. */
export async function suggestionsPage(address = '/admin/suggestions') {
    const doc = await curationPage(screenMarkup('suggestions-content'), address);
    doc.getElementById('suggestions-content').hidden = false;
    globalThis.innerHeight = 900;
    window.addEventListener = (type, fn) => { windowListeners[type] = fn; };
    globalThis.SemanticUtils = { showAlert: (message, type) => { toasts.push([message, type]); } };
    globalThis.DOMUtils.personHtml = (userId, name) => (!userId ? '' : name && name !== userId ? name : userId);
    const { Suggestions } = await import('../admin/operations/suggestions.js');
    Suggestions.mount();
    return { doc, Suggestions };
}

/** Opens the screen anew at `address`, the way the app stands it up, and waits for its reads. */
export async function openAt(Suggestions, address) {
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    Suggestions.open();
    await host.settle();
}

// The document's outside-click handler reads the path the click took.
export function click(doc, el) {
    const path = [];
    for (let n = el; n; n = n.parentNode) path.push(n);
    return doc.dispatch('click', el, { composedPath: () => path });
}
