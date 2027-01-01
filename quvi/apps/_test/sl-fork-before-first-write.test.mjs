// Purpose: invariant — an edit never lands on main unasked. On main the app asks which Branch takes the change before it sends the
// write (MCP would otherwise fork a Branch the person never named): closing the question sends nothing and says so once as a warning;
// naming a Branch opens it with CreateBranch and then sends the write. When a write's result says it landed on another Branch, the
// screen follows it (the version bar and the explorer read again).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage(undefined, key => key);
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { setCurrent, currentBranch, onFork } = await import('../admin/core/branch-write.js');
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 4, name: 'net_sales', expr: 'SUM(amount)' }] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

const forks = [];
onFork(branch => { forks.push(branch); });

SlExplorer.mount();

// 닫힌 창은 사라지는 움직임 뒤에 걷힌다 — 지금 떠 있는 것은 마지막 것이다.
const dialog = () => [...doc.querySelectorAll('[aria-labelledby="bfdTitle"]')].filter(d => !d.classList.contains('modal--closing')).pop();

async function pressDeleteOnMain() {
    setCurrent({ versionId: 1, isMain: true });
    SemanticLayerAPI.setVersion(1, true);
    await SlExplorer.load('pinned', true, { name: 'main', isMain: true });
    go('?expression=net_sales', true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
    forks.length = 0;
    doc.querySelector('#slDetailInner [data-act="delete"]').click();
    await host.settle();
}

test('on main, the Branch question comes before any write, and closing it sends nothing', async () => {
    host.tools.DeleteExpression = () => ({ success: true, data: { message: 'deleted', expressionName: 'net_sales' } });
    await pressDeleteOnMain();
    assert.ok(dialog(), 'the Branch question is up');
    assert.deepEqual(host.calls, [], 'nothing sent while it is up');
    await doc.dispatch('click', dialog().querySelector('[data-bfd-close]'));
    await host.settle();
    assert.deepEqual(host.calls, []);
    assert.deepEqual(alerts, [['sl_version.fork.cancelled', 'warning']], 'one warning, no error toast');
    assert.equal(currentBranch().isMain, true);
});

test('naming a Branch opens it with CreateBranch, then the write goes, and the screen follows where it landed', async () => {
    host.tools.CreateBranch = () => ({ success: true, data: { created: true, branch: 'fix-revenue', message: 'opened' } });
    host.tools.DeleteExpression = () => ({
        raw: true, isError: false,
        content: [
            { type: 'text', text: JSON.stringify({ success: true, data: { message: 'deleted', expressionName: 'net_sales' } }) },
            { type: 'text', text: JSON.stringify({ branch: { name: 'fix-revenue', versionId: 9, created: false } }) }
        ]
    });
    await pressDeleteOnMain();
    const name = dialog().querySelector('#bfdName');
    name.value = 'fix-revenue';
    dialog().querySelector('#bfdMessage').value = 'drop the old measure';
    await doc.dispatch('click', dialog().querySelector('[data-bfd-primary]'));
    await host.settle();
    assert.deepEqual(host.calls.slice(0, 2), [
        { name: 'CreateBranch', arguments: { name: 'fix-revenue', description: 'drop the old measure' } },
        { name: 'DeleteExpression', arguments: { name: 'net_sales' } }
    ]);
    assert.deepEqual(forks, [{ versionId: null, branchName: 'fix-revenue' }]);
    assert.deepEqual(currentBranch(), { versionId: 9, branchName: 'fix-revenue', isMain: false });
    assert.deepEqual(alerts.map(a => a[1]), ['success', 'success']);
});

test('a refused CreateBranch keeps the question open with the server\'s words and writes nothing', async () => {
    host.tools.CreateBranch = () => host.toolError('name must be lower-case words joined by hyphens');
    await pressDeleteOnMain();
    dialog().querySelector('#bfdName').value = 'Fix Revenue';
    await doc.dispatch('click', dialog().querySelector('[data-bfd-primary]'));
    await host.settle();
    assert.deepEqual(host.calls.map(c => c.name), ['CreateBranch']);
    assert.ok(dialog(), 'still open');
    assert.equal(dialog().querySelector('[data-bfd-error]').hidden, false);
    assert.match(dialog().querySelector('[data-bfd-error] .alert__message').textContent, /lower-case/);
    await doc.dispatch('click', dialog().querySelector('[data-bfd-close]'));
    await host.settle();
});

test('a write the server put on a Branch the screen did not know about moves the screen there', async () => {
    setCurrent({ versionId: 1, isMain: false, branchName: 'old' });
    forks.length = 0;
    host.tools.DeleteJoin = () => ({
        raw: true, isError: false,
        content: [{ type: 'text', text: '{"success":true,"data":{"message":"deleted","name":"j"}}' },
            { type: 'text', text: '{"branch":{"name":"auto-1","versionId":12,"created":true}}' }]
    });
    await SemanticLayerAPI.deleteJoin({ name: 'j' });
    assert.deepEqual(forks, [{ versionId: 12, branchName: 'auto-1' }]);
    assert.deepEqual(currentBranch(), { versionId: 12, branchName: 'auto-1', isMain: false });
});
