// Purpose: boundary — the two Masking cards of the Semantic Layer overview save through EditTable's setting areas. The person decides
// each save on a card, so the answer comes as `{ decision, result: { message, result } }`: applied, the screen draws the value the
// server saved; cancelled, nothing was written and the screen says so instead of "saved". Neither setting belongs to a Version, so on
// main no Branch is asked for. Only who the server calls an editor of the area gets a control for a Masking Exception.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';
import { MESSAGES } from '../admin/shared/messages.js';

const alerts = [];
const sentences = new Set();
const doc = await explorerPage(undefined, (key, ...args) => { sentences.add(key); return [key, ...args].join('|'); });
globalThis.I18n.has = () => false;
globalThis.QuviEscape = globalThis.DOMUtils;
await import('../admin/shared/loading.js');
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { setCurrent } = await import('../admin/core/branch-write.js');
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const T = 'semantic_layer.explorer.';
const GROUPS = [{ group: 'CONSOLE', roles: ['SYSTEM_ADMIN', 'AUDITOR'] }];
const table = exceptions => ({ unreadable: false, groups: GROUPS, exceptions });
const applied = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'Applied', result } } });
const cancelled = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Nothing was written.' } });

host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [] });
host.reads.GetReferenceGraph = () => host.pending();
SlExplorer.mount();

async function openOnMain(editable) {
    host.tools.ListTables = args => ({ success: true, data: { view: args.area, body: args.area === 'maskPolicyFallback'
        ? { ops: ['update'], editable: true, fields: [], value: [{ id: '7', label: 'warehouse', name: 'before' }] }
        : { ops: ['set'], editable, fields: [], value: table({ CONSOLE: { AUDITOR: 'MASK' } }) } } });
    setCurrent({ versionId: 1, isMain: true });
    SemanticLayerAPI.setVersion(1, true);
    await SlExplorer.load('pinned', true, { name: 'main', isMain: true });
    go('?', true);
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
}

const exceptionsCard = () => doc.querySelector('[data-mask-exceptions]');
const cell = role => exceptionsCard().querySelector('select[data-role="' + role + '"]');
const chosen = role => cell(role).querySelectorAll('option').filter(o => o.hasAttribute('selected')).map(o => o.getAttribute('value'));

async function choose(role, value) {
    cell(role).value = value;
    await doc.dispatch('change', cell(role));
    await host.settle();
}

async function saveFallback(value) {
    const row = doc.querySelector('[data-mask-fallback] tr[data-binding="7"]');
    row.querySelector('input').value = value;
    await doc.dispatch('click', row.querySelector('button'));
    await host.settle();
    return row.querySelector('input').value;
}

test('an applied Masking Exception sends its one cell, asks for no Branch and draws the table the server saved', async () => {
    await openOnMain(true);
    host.tools.EditTable = () => applied(table({ CONSOLE: { AUDITOR: 'MASK', SYSTEM_ADMIN: 'ORIGINAL' } }));
    await choose('SYSTEM_ADMIN', 'ORIGINAL');
    assert.deepEqual(host.calls, [{ name: 'EditTable', arguments: {
        area: 'maskingExceptions', op: 'set', values: { group: 'CONSOLE', role: 'SYSTEM_ADMIN', choice: 'ORIGINAL' } } }]);
    assert.deepEqual(chosen('SYSTEM_ADMIN'), ['ORIGINAL']);
    assert.deepEqual(chosen('AUDITOR'), ['MASK']);
    assert.deepEqual(alerts, [[T + 'maskingException.saved', 'success']]);
});

test('choosing the default clears the cell with a null choice', async () => {
    await openOnMain(true);
    host.tools.EditTable = () => applied(table({}));
    await choose('AUDITOR', '');
    assert.equal(host.calls[0].arguments.values.choice, null);
    assert.deepEqual(chosen('AUDITOR'), ['']);
});

test('a Masking Exception cancelled on the card is not called saved and the cell goes back', async () => {
    await openOnMain(true);
    host.tools.EditTable = cancelled;
    await choose('AUDITOR', 'ORIGINAL');
    assert.deepEqual(alerts, [[T + 'maskingException.saveFailed|Nothing was written.', 'error']]);
    assert.deepEqual(chosen('AUDITOR'), ['MASK']);
    assert.equal(cell('AUDITOR').disabled, false);
});

test('who may not edit Masking Exceptions reads them as text', async () => {
    await openOnMain(false);
    assert.equal(exceptionsCard().querySelectorAll('select').length, 0);
    assert.match(exceptionsCard().innerHTML, /maskingException\.mask/);
});

test('an applied Fallback Policy Name shows the name the server saved, and an emptied one is sent as null', async () => {
    await openOnMain(true);
    host.tools.EditTable = () => applied({ id: '7', name: 'normalized' });
    assert.equal(await saveFallback('  after '), 'normalized');
    assert.deepEqual(host.calls, [{ name: 'EditTable', arguments: {
        area: 'maskPolicyFallback', op: 'update', id: '7', values: { name: 'after' } } }]);
    assert.deepEqual(alerts, [[T + 'maskFallback.saved', 'success']]);

    host.tools.EditTable = () => applied({ id: '7', name: null });
    assert.equal(await saveFallback(''), '');
    assert.deepEqual(host.calls[1].arguments.values, { name: null });
});

test('a Fallback Policy Name cancelled on the card is not called saved', async () => {
    await openOnMain(true);
    host.tools.EditTable = cancelled;
    await saveFallback('after');
    assert.deepEqual(alerts, [[T + 'maskFallback.saveFailed|Nothing was written.', 'error']]);
});

const fold = key => doc.querySelector('[data-mask-fold="' + key + '"]');
const said = key => fold(key).querySelector('[data-fold-value]').textContent;

test('the two settings stand folded below the Semantic Table list, and each folded line says the value now', async () => {
    await openOnMain(true);
    const html = doc.getElementById('slDetailInner').innerHTML;
    assert.ok(html.indexOf(T + 'kind.tables') >= 0 && html.indexOf(T + 'kind.tables') < html.indexOf('data-mask-fold'));
    for (const key of ['fallback', 'exceptions']) assert.equal(fold(key).hasAttribute('open'), false);
    assert.equal(said('fallback'), 'warehouse: before');
    assert.equal(said('exceptions'), T + 'maskingException.set|1|CONSOLE · AUDITOR ' + T + 'maskingException.mask');
});

test('a save is said on the folded line, and an emptied setting says it is empty', async () => {
    await openOnMain(true);
    host.tools.EditTable = () => applied({ id: '7', name: null });
    await saveFallback('');
    assert.equal(said('fallback'), 'warehouse: ' + T + 'maskFallback.unset');
    host.tools.EditTable = () => applied(table({}));
    await choose('AUDITOR', '');
    assert.equal(said('exceptions'), T + 'maskingException.none');
});

test('a setting that could not be read says so while still folded', async () => {
    await openOnMain(true);
    host.tools.ListTables = () => ({ success: false, error: 'down' });
    go('?', true);
    await SlExplorer.load('pinned', true, { name: 'main', isMain: true });
    await host.settle();
    for (const key of ['fallback', 'exceptions']) assert.equal(said(key), 'common.loadFailed');
});

test('an opened setting stays open when the page is drawn again', async () => {
    await openOnMain(true);
    fold('exceptions').open = true;
    await doc.dispatch('toggle', fold('exceptions'));
    await SlExplorer.load('pinned', true, { name: 'main', isMain: true });
    await host.settle();
    assert.equal(fold('exceptions').hasAttribute('open'), true);
    assert.equal(fold('fallback').hasAttribute('open'), false);
});

test('every sentence the two cards drew above is carried in both languages', () => {
    const drawn = [...sentences].filter(k => /\.(maskSettings|maskFallback|maskingException)\.(?!role|group\.|places\.)/.test(k));
    assert.ok(drawn.includes(T + 'maskFallback.placeholder') && drawn.includes(T + 'maskingException.saveFailed'));
    for (const lang of ['ko', 'en']) assert.deepEqual(drawn.filter(k => !(k in MESSAGES[lang])), [], lang);
});
