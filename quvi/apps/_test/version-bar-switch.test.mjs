// Purpose: boundary — picking a Branch on the version bar moves the connection's Branch with EditVersions switchBranch (main by
// main's versionId), then the bar reads where the connection now stands and the screen opens again, as web_quvi reloaded the page.
// A switch the server refuses (a deployment that keeps the agent's rule for every call) or the person declines leaves the bar on
// the Branch the connection still stands on, with web_quvi's "could not switch" toast; open edits are asked about first.
// web_quvi src/test/js/version-bar-switch-failure-keeps-branch.test.mjs 의 실패 줄을 옮김 — 흉내만 REST POST → 호스트의 tools/call.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const BAR = '<select id="versionBarSelect" disabled></select><span id="versionBarBadge" hidden></span>'
    + '<button id="versionBarRebase" hidden></button><button id="versionBarMerge" hidden></button>';
const doc = await explorerPage(BAR, key => key);
const alerts = [];
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push([msg, type]) };
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };
let leave = true;
window.UnsavedGuard = { confirmLeave: async () => leave, leaveAgreed() {} };

const { VersionBar } = await import('../admin/version/version-bar.js');
const { Screens } = await import('../admin/core/screens.js');
let reopens = 0;
Screens.reopen = async () => { reopens++; };

const MAIN = { versionId: 1, branchName: 'main', status: 'ACTIVE' };
const BRANCHES = [
    { versionId: 42, branchName: 'fix', status: 'ACTIVE', sourceVersionId: 1 },
    { versionId: 43, branchName: 'other', status: 'ACTIVE', sourceVersionId: 1 }
];
let pinned = 42;
host.tools.ReadVersions = (args) => ({ success: true, data: { view: 'branches', body: args.view === 'activeBranch' ? { versionId: pinned } : {
    main: MAIN, branches: BRANCHES.filter(b => b.status === args.status) } } });

const select = () => doc.getElementById('versionBarSelect');
const switches = () => host.calls.filter(c => c.name === 'EditVersions').map(c => c.arguments);

async function standOn(versionId) {
    pinned = versionId;
    await VersionBar.refresh();
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
    reopens = 0;
    leave = true;
}

async function pick(value) {
    select().value = value;
    await doc.dispatch('change', select());
    await host.settle();
}

test('the bar is open once it knows where the connection stands', async () => {
    await standOn(42);
    assert.equal(select().disabled, false);
    assert.equal(select().value, '42');
});

test('picking a Branch moves the connection there, and the bar and the screen follow', async () => {
    await standOn(42);
    host.tools.EditVersions = (args) => {
        pinned = args.versionId;
        return { success: true, data: { decidedBy: 'user1', decision: 'switch', result: 'Switched to Branch other.' } };
    };
    await pick('43');
    assert.deepEqual(switches(), [{ op: 'switchBranch', versionId: 43 }]);
    assert.equal(select().value, '43');
    assert.equal(VersionBar.current().versionId, 43);
    assert.equal(reopens, 1);
    assert.deepEqual(alerts, []);
});

test('picking main moves the connection to main by main\'s versionId', async () => {
    await standOn(42);
    host.tools.EditVersions = (args) => {
        pinned = args.versionId;
        return { success: true, data: { decidedBy: 'user1', decision: 'switch', result: 'Now reading main.' } };
    };
    await pick('');
    assert.deepEqual(switches(), [{ op: 'switchBranch', versionId: 1 }]);
    assert.equal(VersionBar.current().isMain, true);
    assert.equal(select().value, '');
});

test('a refused switch leaves the bar on the Branch the connection still stands on, with the toast', async () => {
    await standOn(42);
    host.tools.EditVersions = () => host.toolError('On the MCP surface the person moves this session with the branch prompt.');
    await pick('43');
    assert.equal(select().value, '42');
    assert.equal(VersionBar.current().versionId, 42);
    assert.equal(reopens, 0);
    assert.deepEqual(alerts.map(a => a[1]), ['error']);
    assert.match(alerts[0][0], /^ops\.versionBar\.switchFailed: On the MCP surface/);
});

test('a switch the person declined moves nothing', async () => {
    await standOn(42);
    host.tools.EditVersions = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Nothing was written.' } });
    await pick('43');
    assert.equal(select().value, '42');
    assert.equal(reopens, 0);
    assert.deepEqual(alerts.map(a => a[1]), ['error']);
});

test('with open edits the person is asked first, and staying sends nothing', async () => {
    await standOn(42);
    leave = false;
    host.tools.EditVersions = () => { throw new Error('must not be called'); };
    await pick('43');
    assert.deepEqual(switches(), []);
    assert.equal(select().value, '42');
});
