// The Resources Version screen on the curation page (curation-page.mjs): its root of index.html stood up, shown and mounted.
// Its reads answer through the fake host's ReadResources, area resourcesVersions, view history, in the envelope quvi-data gives
// ({ success, data: { view, body } }): `rv.list(filters)` answers the log (web_quvi's REST `data` as the body) and `rv.state(filters)`
// the shapes at a time (the items wrapped in `items`), chosen by whether the filters carry `at`. A test sets `rv.list`/`rv.state` to
// change them; either may return a promise or `host.toolError(...)`.
// Not a `*.test.mjs` — `node --test` does not run it by itself.
import { host } from './fake-host.mjs';
import { curationPage, screenMarkup } from './curation-page.mjs';

export { host };

export const rv = {
    list: () => ({ total: 0, page: 0, size: 50, items: [] }),
    state: () => ({ items: [] })
};

/** The filters of each Resources Version read the app sent, in order — `at` tells a point read from a list read. */
export function historyCalls() {
    return host.calls.filter(c => c.name === 'ReadResources' && c.arguments.area === 'resourcesVersions')
        .map(c => c.arguments.filters);
}

async function readResources(args) {
    if (args.area !== 'resourcesVersions' || args.view !== 'history') return host.toolError('not a Resources Version read');
    const filters = args.filters || {};
    const body = await (filters.at ? rv.state(filters) : rv.list(filters));
    return body && body.raw ? body : { success: true, data: { view: 'history', body } };
}

/** Puts the screen up at `search` (the frame address' query) and mounts it; `open()` is the test's to call. */
export async function resourcesVersionsPage(search = '') {
    host.tools.ReadResources = readResources;
    const doc = await curationPage(screenMarkup('resources-versions-content'), '/admin/resources-versions' + search);
    doc.getElementById('resources-versions-content').hidden = false;
    await import('../admin/shared/loading.js');
    const { ResourcesVersions } = await import('../admin/operations/checkpoint-versions.js');
    ResourcesVersions.mount();
    return { doc, screen: ResourcesVersions };
}
