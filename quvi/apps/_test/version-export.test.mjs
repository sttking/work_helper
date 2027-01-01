// Purpose: boundary — the Version screen's export across the app↔host seam. Each main commit row and each Pull Request row has
// an export handle (a Branch has it in its menu), as on web_quvi; the window reads the Version's file through ReadVersions view export,
// aimed at that row's versionId, the Semantic Layer form first and the Global form when toggled; Download hands the shown JSON to
// the host as one `ui/download-file` under web_quvi's file name. A refusal the person made or the console already explained says
// nothing more; any other refusal is told.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage();
const alerts = [];
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push([msg, type]) };
const FILES = {
    SL: { exportedAt: '2026-12-17T09:00:00', tables: [{ name: 'orders' }] },
    GLOBAL: { exportedAt: '2026-12-17T09:00:00', prompts: [] }
};
serveVersions({
    history: [{ versionId: 3, version: 3 }, { versionId: 2, version: 2 }],
    pulls: [{ versionId: 9, branchName: 'fix/orders', status: 'PR_OPEN' }],
    branches: [{ versionId: 7, branchName: 'user1-work', sourceVersionId: 3, status: 'ACTIVE' },
        { versionId: 9, branchName: 'fix/orders', sourceVersionId: 3, status: 'PR_OPEN' }],
    more: { export: (args) => FILES[args.scope] }
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
const { frameHistory } = await import('../admin/core/frame-history.js');
const rows = () => doc.getElementById('vpRows');
const exportCalls = () => host.calls.filter(c => c.name === 'ReadVersions' && c.arguments.view === 'export')
    .map(c => ({ versionId: c.arguments.versionId, scope: c.arguments.scope }));
const dialog = () => doc.querySelectorAll('.modal').pop();

async function openTab(tab) {
    frameHistory.replaceState(null, '', '/admin/versions?tab=' + tab);
    await VersionPanel.init(null, 'user1');
    await host.settle();
}

async function openExport(versionId) {
    const btn = rows().querySelectorAll('.sg-export-btn').find(b => b.dataset.versionId === String(versionId));
    assert.ok(btn, 'export handle for ' + versionId);
    btn.click();
    await host.settle();
    return dialog();
}

beforeEach(() => {
    host.calls.length = 0;
    host.downloads.length = 0;
    host.download = () => ({});
    alerts.length = 0;
    doc.querySelectorAll('.modal').forEach(m => m.remove());
});

test('a main commit row opens the export of that commit, Semantic Layer first, Global on the toggle', async () => {
    await openTab('history');
    assert.equal(rows().querySelectorAll('.sg-export-btn').length, 2);

    const modal = await openExport(2);
    assert.deepEqual(exportCalls(), [{ versionId: 2, scope: 'SL' }]);
    assert.ok(modal.querySelector('.gie-export-textarea'));
    assert.equal(modal.querySelector('.gie-download-btn').disabled, false);
    assert.equal(modal.querySelector('#gieCopyBtn'), null, 'the frame cannot write the clipboard');

    modal.querySelectorAll('.gie-scope-btn').find(b => b.dataset.scope === 'GLOBAL').click();
    await host.settle();
    assert.deepEqual(exportCalls(), [{ versionId: 2, scope: 'SL' }, { versionId: 2, scope: 'GLOBAL' }]);
});

test('Download hands the host the shown JSON as one file, under web_quvi\'s name', async () => {
    await openTab('history');
    const modal = await openExport(3);
    modal.querySelector('.gie-download-btn').click();
    await host.settle();

    assert.deepEqual(host.downloads, [{ contents: [{ type: 'resource', resource: {
        uri: 'file:///semantic-layer-export-v3.json', mimeType: 'application/json', text: JSON.stringify(FILES.SL, null, 2)
    } }] }]);

    modal.querySelectorAll('.gie-scope-btn').find(b => b.dataset.scope === 'GLOBAL').click();
    await host.settle();
    modal.querySelector('.gie-download-btn').click();
    await host.settle();
    assert.equal(host.downloads[1].contents[0].resource.uri, 'file:///global-export-v3.json');
    assert.equal(host.downloads[1].contents[0].resource.text, JSON.stringify(FILES.GLOBAL, null, 2));
    assert.deepEqual(alerts, []);
});

test('a Pull Request row exports its Branch, named by the Branch with the path folded', async () => {
    await openTab('pulls');
    const modal = await openExport(9);
    assert.deepEqual(exportCalls(), [{ versionId: 9, scope: 'SL' }]);
    modal.querySelector('.gie-download-btn').click();
    await host.settle();
    assert.equal(host.downloads[0].contents[0].resource.uri, 'file:///semantic-layer-export-fix-orders.json');
});

test('a Branch row has export in its menu', async () => {
    await openTab('branches');
    assert.ok(rows().querySelector('.menu__item.sg-export-btn'));
});

test('declined by the person or already explained by the console says nothing; another refusal is told', async () => {
    await openTab('history');
    const modal = await openExport(3);
    const download = modal.querySelector('.gie-download-btn');

    for (const code of [-32000, -32603]) {
        host.download = () => host.rpcError(code, 'no');
        download.click();
        await host.settle();
        assert.equal(download.disabled, false);
    }
    assert.deepEqual(alerts, []);

    host.download = () => host.rpcError(-32602, 'The file is larger than the host saves');
    download.click();
    await host.settle();
    assert.deepEqual(alerts, [['sl_version.dialog.downloadFailed|The file is larger than the host saves', 'error']]);
});
