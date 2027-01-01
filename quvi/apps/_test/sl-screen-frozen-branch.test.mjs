// Purpose: invariant — when the connection's Version is a Branch with an open Pull Request, the Semantic Layer screen does not drop to
// main: it opens that Branch read-only and says why the edit buttons are gone. It falls to main only when the Version is no live
// Branch (merged or closed), and main keeps the edit buttons (the first save asks for a Branch). The version bar names that Branch.
// Rule: SV-C20
// web_quvi src/test/js/sl-screen-frozen-branch.test.mjs 에서 옮김 — 흉내만 REST(listBranches·getActiveBranch) → 호스트의 tools/call
// (ReadVersions view branches·activeBranch) 로. 가져오기 단추는 앱에 없어 그 줄은 뺐다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage, EXPLORER_MARKUP } from './explorer-page.mjs';

const BAR = '<select id="versionBarSelect"></select><span id="versionBarBadge" hidden></span>'
    + '<div id="slFrozenNotice" hidden></div>';
const doc = await explorerPage(BAR + EXPLORER_MARKUP, key => key);
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SlExplorer } = await import('../admin/explorer/sl-explorer.js');
const { VersionBar, openVersion } = await import('../admin/version/version-bar.js');
const { currentBranch } = await import('../admin/core/branch-write.js');

const MAIN = { versionId: 1, branchName: 'main', status: 'ACTIVE' };
function serve(pinned, branches) {
    host.tools.ReadVersions = (args) => ({ success: true, data: { view: 'branches', body: args.view === 'activeBranch' ? { versionId: pinned } : {
        main: MAIN, branches: branches.filter(b => b.status === args.status) } } });
    host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 9, versionId: pinned, name: 'orders' }] });
}
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

SlExplorer.mount();
const loads = [];
const load = (editable, info) => { loads.push({ editable, info }); return SlExplorer.load('pinned', editable, info); };
const notice = () => doc.getElementById('slFrozenNotice');
const editButton = () => doc.querySelector('#slDetailInner [data-act="edit"]');

async function openOn(pinned, branches) {
    loads.length = 0;
    serve(pinned, branches);
    const v = await VersionBar.refresh();
    await openVersion(v, load);
    await host.settle();
    return v;
}

test('a Branch with an open Pull Request opens read-only, with the reason shown', async () => {
    const v = await openOn(5, [{ versionId: 5, branchName: 'b-frozen', status: 'PR_OPEN' }]);
    assert.deepEqual([v.versionId, v.isMain, v.status], [5, false, 'PR_OPEN']);
    assert.deepEqual(loads, [{ editable: false, info: { name: 'b-frozen', isMain: false } }]);
    assert.equal(notice().hidden, false);
    assert.equal(doc.getElementById('versionBarSelect').value, '5');
    assert.equal(doc.getElementById('versionBarBadge').hidden, false);
    assert.equal(currentBranch().isMain, false);
});

test('once the Pull Request is withdrawn the same Branch opens for editing and the notice goes', async () => {
    await openOn(5, [{ versionId: 5, branchName: 'b-frozen', status: 'ACTIVE' }]);
    assert.deepEqual(loads.map(l => l.editable), [true]);
    assert.equal(notice().hidden, true);
});

test('only a Version that is no live Branch falls to main, which keeps its edit buttons', async () => {
    const v = await openOn(5, []);
    assert.deepEqual([v.versionId, v.isMain], [1, true]);
    assert.deepEqual(loads, [{ editable: true, info: { name: 'main', isMain: true } }]);
    assert.equal(notice().hidden, true);
    assert.equal(doc.getElementById('versionBarSelect').value, '');
    assert.equal(doc.getElementById('versionBarBadge').hidden, true);
    assert.equal(currentBranch().isMain, true);
});

test('the version bar reads only live Branches and offers them to pick', async () => {
    host.calls.length = 0;
    await openOn(1, []);
    assert.deepEqual(host.calls.filter(c => c.name === 'ReadVersions' && c.arguments.view === 'branches').map(c => c.arguments), [
        { view: 'branches', status: 'ACTIVE' }, { view: 'branches', status: 'PR_OPEN' }
    ]);
    assert.equal(doc.getElementById('versionBarSelect').disabled, false);
});

test('the edit buttons follow: none on the frozen Branch', async () => {
    await openOn(5, [{ versionId: 5, branchName: 'b-frozen', status: 'PR_OPEN' }]);
    const { go } = await import('../admin/explorer/sl-explorer.js');
    go('?table=orders', true);
    await host.settle();
    assert.equal(editButton(), null);
    await openOn(5, [{ versionId: 5, branchName: 'b-frozen', status: 'ACTIVE' }]);
    go('?table=orders', true);
    await host.settle();
    assert.ok(editButton());
});
