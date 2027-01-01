// Purpose: invariant — when the active Branch cannot be read, the version bar says so and offers Retry; it does not stand on main,
// and Eval has no Version to pair with. Retry (or the next screen that asks) reads it again. An empty Semantic Layer is not a
// failed read: the server names the Branch the connection stands on, whether or not that Version has rows.
// Rule: TI-I14
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage('<select id="versionBarSelect" disabled></select><span id="versionBarBadge" hidden></span>'
    + '<button id="versionBarRetry" hidden></button><button id="versionBarRebase" hidden></button>'
    + '<button id="versionBarMerge" hidden></button>', key => key);
globalThis.SemanticUtils = { showAlert() {} };

const { VersionBar, openVersion } = await import('../admin/version/version-bar.js');
const { currentBranch } = await import('../admin/core/branch-write.js');
const { EvalUIHelpers } = await import('../admin/eval/eval-ui-helpers.js');
const { Screens } = await import('../admin/core/screens.js');
let reopens = 0;
Screens.reopen = async () => { reopens++; };

let broken = null;
host.tools.ReadVersions = (args) => {
    if (args.view === broken) return host.toolError('refused');
    return { success: true, data: { view: args.view, body: args.view === 'activeBranch' ? { versionId: 42 } : {
        main: { versionId: 1, branchName: 'main', status: 'ACTIVE' },
        branches: args.status === 'ACTIVE' ? [{ versionId: 42, branchName: 'fix', status: 'ACTIVE', sourceVersionId: 1 }] : [] } } };
};
host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });

const select = () => doc.getElementById('versionBarSelect');
const retry = () => doc.getElementById('versionBarRetry');

for (const [view, message] of [['activeBranch', 'ops.versionBar.activeLoadFailed'], ['branches', 'ops.versionBar.branchesLoadFailed']]) {
    test('a failed read of ' + view + ' leaves the Branch unknown, shown as an error with Retry', async () => {
        broken = null;
        await VersionBar.refresh();
        broken = view;
        assert.equal(await VersionBar.refresh(), null);
        assert.equal(VersionBar.current(), null);
        assert.equal(EvalUIHelpers.activeVersion(), null);
        assert.equal(currentBranch().isMain, false);
        assert.ok(select().innerHTML.includes(message));
        assert.ok(!select().innerHTML.includes('>main<'));
        assert.equal(select().disabled, true);
        assert.equal(retry().hidden, false);
        assert.equal(doc.getElementById('versionBarMerge').hidden, true);
    });
}

test('with the Branch unknown the Semantic Layer screen opens read-only and names no Branch', async () => {
    let opened = null;
    await openVersion(null, (editable, info) => { opened = { editable, info }; });
    assert.deepEqual(opened, { editable: false, info: { name: null, isMain: false } });
});

test('Retry that fails again keeps the error; one that succeeds stands on the Branch and opens the screen again', async () => {
    broken = 'activeBranch';
    await VersionBar.refresh();
    reopens = 0;
    await doc.dispatch('click', retry());
    await host.settle();
    assert.equal(VersionBar.current(), null);
    assert.equal(retry().hidden, false);
    assert.equal(reopens, 0);

    broken = null;
    await doc.dispatch('click', retry());
    await host.settle();
    assert.equal(VersionBar.current().versionId, 42);
    assert.equal(select().value, '42');
    assert.equal(select().disabled, false);
    assert.equal(retry().hidden, true);
    assert.equal(reopens, 1);
});

test('a screen that asks after a failed read makes the bar read again', async () => {
    broken = 'activeBranch';
    await VersionBar.refresh();
    broken = null;
    assert.equal((await VersionBar.load()).versionId, 42);
});

test('a Branch whose Semantic Layer is empty is still the active Branch', async () => {
    const v = await VersionBar.refresh();
    assert.deepEqual([v.versionId, v.branchName, v.isMain], [42, 'fix', false]);
});
