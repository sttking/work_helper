// The DB Sources screen tests' stand-in for web_quvi's REST: the console's side of the port (fake-host) answering the tools the
// screen's apiGet/apiPost and its folders now call (core/db-sources-api.js, core/list-folders-api.js), the way quvi-data answers them —
// ReadResources areas dbSources·dbSourceExecuteAs·dbSourceWrites·dbSourceStatementRules·dbSourceResultRowCap (one row per DB Source,
// ids as strings) and view folders, EditResources ops applied as a person's decision, op test at once. A test reads and changes `db`;
// `db.refuse(args)` returning words is the tool refusing that call. The page is the screen's markup cut out of the app's index.html.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';
import { domUtils } from './query-guard-tools.mjs';

export { host };

export const db = {
    sources: [],
    executeAs: {},
    writes: {},
    rules: {},
    caps: {},
    folders: [],
    foldersReadable: true,
    edits: [],
    refuse: () => null,
    testResult: { connected: true, elapsedMs: 12, note: 'select 1' }
};

const PASSWORD = 'dbUserPw';
let nextId = 100;
let nextFolder = 1;

const areaRow = s => ({ ...s, id: String(s.id), usedByUniverseIds: s.usedByUniverseIds === undefined ? [] : s.usedByUniverseIds });

function areaValue(area) {
    const of = (s, row) => ({ id: String(s.id), label: s.label, dbType: s.dbType, connectionType: s.connectionType, ...row });
    switch (area) {
        case 'dbSources': return db.sources.map(areaRow);
        case 'dbSourceExecuteAs':
            return db.sources.map(s => of(s, db.executeAs[s.id] || { enabled: false, roleTemplate: null, lowercase: false }));
        case 'dbSourceWrites': return db.sources.map(s => of(s, { enabled: db.writes[s.id] === true }));
        case 'dbSourceStatementRules': return db.sources.map(s => of(s, { rules: db.rules[s.id] || [] }));
        case 'dbSourceResultRowCap': return db.sources.map(s => of(s, { cap: db.caps[s.id] ?? null }));
        default: throw new Error('no area ' + area);
    }
}

const folderBody = () => ({ folders: db.folders.map(f => ({ ...f, itemCount: f.itemIds.length })) });
const source = id => db.sources.find(s => String(s.id) === String(id));
const withoutPassword = values => Object.fromEntries(Object.entries(values || {}).filter(([k]) => k !== PASSWORD));

function apply(a) {
    const v = a.values || {};
    if (a.area === 'dbSources') {
        switch (a.op) {
            case 'add': {
                const row = { id: nextId++, active: true, ...withoutPassword(v) };
                db.sources.push(row);
                return areaRow(row);
            }
            case 'update': return areaRow(Object.assign(source(a.id), withoutPassword(v)));
            case 'enable': return areaRow(Object.assign(source(a.id), { active: true }));
            case 'disable': return areaRow(Object.assign(source(a.id), { active: false }));
            case 'createFolder': db.folders.push({ id: 'f' + nextFolder++, name: v.name, itemIds: [] }); return folderBody();
            case 'renameFolder': db.folders.find(f => f.id === a.id).name = v.name; return folderBody();
            case 'deleteFolder': db.folders = db.folders.filter(f => f.id !== a.id); return folderBody();
            case 'placeInFolder':
                db.folders.forEach(f => { f.itemIds = f.itemIds.filter(i => !v.itemIds.includes(i)); });
                if (v.folderId) db.folders.find(f => f.id === v.folderId).itemIds.push(...v.itemIds);
                return folderBody();
            default: throw new Error('no op ' + a.op);
        }
    }
    if (a.area === 'dbSourceExecuteAs') {
        db.executeAs[a.id] = { ...(db.executeAs[a.id] || { enabled: false, roleTemplate: null, lowercase: false }), ...v };
        return { id: a.id, ...db.executeAs[a.id] };
    }
    if (a.area === 'dbSourceWrites') { db.writes[a.id] = v.enabled; return { id: a.id, enabled: v.enabled }; }
    if (a.area === 'dbSourceStatementRules') { db.rules[a.id] = v.rules; return { id: a.id, rules: v.rules }; }
    if (a.area === 'dbSourceResultRowCap') { db.caps[a.id] = v.cap; return { id: a.id, cap: v.cap }; }
    throw new Error('no area ' + a.area);
}

host.tools.ReadResources = a => {
    if (a.view === 'folders') {
        if (!db.foldersReadable) return host.toolError('stored list folders are unreadable');
        return { success: true, data: { view: 'folders', body: folderBody() } };
    }
    return { success: true, data: { body: { value: areaValue(a.area) } } };
};

host.tools.EditResources = a => {
    db.edits.push(a);
    const why = db.refuse(a);
    if (why) return host.toolError(why);
    if (a.op === 'test') return { success: true, data: { area: a.area, test: a.test, result: db.testResult } };
    return { success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'Applied', result: apply(a) } } };
};

/** The edits of one area (and op) the screen sent, in order — each was one card. */
export function editsOf(area, op) {
    return db.edits.filter(e => e.area === area && (!op || e.op === op));
}

/**
 * Puts the DB Sources screen up at `/admin/db-sources<search>`, mounts it and opens it once. → `{ doc, DbSources, open }`;
 * `open()` stands the screen again (the app's next visit) and waits for it to settle. `showAlert(message, type)` hears the toasts.
 */
export async function dbSourcesPage(search = '', { showAlert } = {}) {
    const doc = await curationPage(screenMarkup('db-sources-content'), '/admin/db-sources' + search);
    if (showAlert) globalThis.SemanticUtils = { showAlert };
    doc.getElementById('db-sources-content').hidden = false;
    globalThis.DOMUtils = domUtils();
    globalThis.ConfirmDialog = { discard: async () => true, show: async () => true };
    // 움직임은 보지 않는다 — 이 DOM 에는 style 이 없다.
    globalThis.matchMedia = () => ({ matches: true });
    globalThis.requestAnimationFrame = () => 0;
    const { DbSources } = await import('../admin/operations/db-sources.js');
    DbSources.mount();
    const open = async () => {
        await DbSources.open();
        await host.settle();
    };
    await open();
    return { doc, DbSources, open };
}

/** Clicks and waits until the app and the host stop talking — a click on a dialog's button may not end until the dialog does. */
export async function click(doc, node) {
    doc.dispatch('click', node);
    await host.settle();
}

/** The dialog the screen put up last (formModal's overlay). */
export function dialog(doc) {
    const overlay = doc.body.children[doc.body.children.length - 1];
    return overlay && overlay.querySelector('[role="dialog"]') ? overlay : null;
}
