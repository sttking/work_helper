// Purpose: boundary — the explorer's DB Source axis is ReadUniverses view sources, the list web_quvi's page read from
// /universes/{id}/sources. Until that list is read the Semantic Table page claims nothing from it: no DB Source pill, the schema
// only as stored, no Encryption button (a locked one would give a wrong reason). Once it is read, a Universe of several DB Sources
// names the table's own, an empty schema shows its DB Source's default schema as inherited, and the Encryption button opens only on
// a gateway (PROXY) DB Source and reads PreviewEncryption for that table.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage(undefined, key => key);
Object.getPrototypeOf(doc.createElement('div')).scrollIntoView ||= function () {};
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');
const { SourceRegistry } = await import('../admin/core/sl-sources.js');

host.reads.ListSemanticTables = () => ({ tables: [
    { tableId: 3, versionId: 2, name: 'orders', tableName: 'orders', schemaName: '', universeSourceId: 1 },
    { tableId: 4, versionId: 2, name: 'leads', tableName: 'leads', schemaName: 'sales', universeSourceId: 2 }] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.reads.PreviewEncryption = () => ({ proxy: true, columns: [], cases: [] });

SlExplorer.mount();
await SlExplorer.load('pinned', false, { name: 'main', isMain: true });
await host.settle();

async function page(address) {
    go(address, true);
    await host.settle();
    return doc.querySelector('#slDetailInner');
}

test('before the DB Source list is read the page claims nothing from it', async () => {
    const box = await page('?table=orders');
    assert.equal(box.querySelector('[data-act="enc"]'), null);
    assert.ok(!box.innerHTML.includes('pill--purple'), 'no DB Source pill');
    assert.ok(!box.innerHTML.includes('semantic_layer.tables.schemaInherited'));
});

test('once read, the page names the DB Source, shows the inherited schema and gates Encryption on PROXY', async () => {
    host.tools.ReadUniverses = () => ({ success: true, data: { view: 'sources', body: [
        { universeSourceId: 1, dbConnectionId: 11, label: 'erp', connectionType: 'PROXY', defaultSchema: 'S1', active: true },
        { universeSourceId: 2, dbConnectionId: 12, label: 'crm', connectionType: 'JDBC', defaultSchema: 'dbo', active: true }] } });
    await SourceRegistry.load(7);
    assert.deepEqual(host.calls.filter(c => c.name === 'ReadUniverses').map(c => c.arguments), [{ view: 'sources', universeId: 7 }]);

    const orders = await page('?table=orders');
    assert.match(orders.innerHTML, /pill--purple">erp</);
    assert.match(orders.innerHTML, /data-tooltip="semantic_layer\.tables\.schemaInherited">S1\.orders</);
    const enc = orders.querySelector('[data-act="enc"]');
    assert.ok(enc && !enc.disabled, 'a PROXY DB Source opens the Encryption preview');
    host.calls.length = 0;
    enc.click();
    await host.settle();
    assert.deepEqual(host.readCalls.filter(c => c.name === 'PreviewEncryption').map(c => c.arguments), [{ tableId: 3 }]);
    doc.body.children[doc.body.children.length - 1].querySelector('.modal__close').click();

    const leads = await page('?table=leads');
    assert.match(leads.innerHTML, /pill--purple">crm</);
    const locked = leads.querySelector('[data-act="enc"]');
    assert.ok(locked && locked.disabled, 'not a gateway — the button stands locked');
    assert.equal(locked.getAttribute('data-tooltip'), 'semantic_layer.tables.encProxyOnly');
});
