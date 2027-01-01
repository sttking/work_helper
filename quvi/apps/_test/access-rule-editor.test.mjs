// Purpose: boundary — the Access Rule window reads and previews through views of ListTables and saves through EditTable, aimed by the
// Semantic Table's name with the whole rule list. The person decides each save on a card: cancelled, nothing was written, so the window
// stays open with what was typed and does not say "saved". While a save runs no gesture closes it (web_quvi
// access-rule-save-holds-dismiss.test.mjs).
// Rule: UX-I25
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';
import { MESSAGES } from '../admin/shared/messages.js';

const alerts = [];
const sentences = new Set();
const doc = await explorerPage('', (key, ...args) => { sentences.add(key); return [key, ...args].join('|'); });
globalThis.I18n.has = () => false;
globalThis.QuviEscape = globalThis.DOMUtils;
Object.getPrototypeOf(doc.createElement('div')).scrollIntoView ||= function () {};
await import('../admin/shared/loading.js');
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
let asked = 0;
globalThis.ConfirmDialog = { show: async () => true, discard: async () => { asked++; return true; } };

const { AccessRuleEditor } = await import('../admin/sections/access-rule-editor.js');

const T = 'semantic_layer.accessRule.';
const EAST = { type: 'where', enforcement: 'mandatory', expression: "region = 'east'", condition: null, description: null };
const decided = (decision, result) => ({ success: true, data: { decidedBy: 'user1', decision, result } });
host.reads.ListSemanticColumns = () => ({ columns: [{ columnId: 1, tableId: 9, name: 'amount', column: 'AMT' }] });

async function open(editable = true, rules = [EAST]) {
    host.reads.GetAccessRules = () => ({ tableId: 9, rules });
    AccessRuleEditor.show({ tableId: 9, name: 'orders', tableName: 'ORD_T' }, editable);
    const modal = doc.body.children[doc.body.children.length - 1];
    await host.settle();
    host.calls.length = 0;
    alerts.length = 0;
    asked = 0;
    return {
        modal,
        expr: () => modal.querySelector('.access-rule-rule__expr'),
        press: selector => doc.dispatch('click', modal.querySelector(selector)),
        isOpen: () => doc.contains(modal)
    };
}

test('a save replaces the whole list of the table it names, leaving empty fields out, and closes the window', async () => {
    const m = await open();
    assert.equal(m.expr().value, EAST.expression);
    m.expr().value = "region = 'west'";
    host.tools.EditTable = () => decided('apply', { message: 'Access Rules saved' });
    await m.press('.access-rule-save-btn');
    await host.settle();
    assert.deepEqual(host.calls, [{ name: 'EditTable', arguments: { tableName: 'orders',
        accessRules: [{ type: 'where', enforcement: 'mandatory', expression: "region = 'west'" }] } }]);
    assert.deepEqual(alerts, [[T + 'saved', 'success']]);
    assert.ok(!m.isOpen());
});

test('a save cancelled on the card is not called saved and keeps the window and the typed rule', async () => {
    const m = await open();
    m.expr().value = "region = 'west'";
    host.tools.EditTable = () => decided('cancel', 'Nothing was written.');
    await m.press('.access-rule-save-btn');
    await host.settle();
    assert.deepEqual(alerts, [[T + 'saveFailed', 'error']]);
    assert.ok(m.isOpen());
    assert.equal(m.expr().value, "region = 'west'");
    assert.match(m.modal.querySelector('#accessRuleError').textContent, /Nothing was written\./);
    await m.press('.access-rule-close-btn');
    await host.settle();
    assert.equal(asked, 1);
    assert.ok(!m.isOpen());
});

test('while the save runs no gesture asks or closes', async () => {
    const m = await open();
    m.expr().value = "region = 'west'";
    let answer;
    host.tools.EditTable = () => new Promise(resolve => { answer = resolve; });
    m.press('.access-rule-save-btn');
    for (let i = 0; i < 20 && !answer; i++) await new Promise(r => setTimeout(r, 0));
    assert.ok(answer, 'the save is running');
    doc.dispatch('keydown', m.expr(), { key: 'Escape' });
    m.press('.access-rule-close-btn');
    doc.dispatch('mousedown', m.modal);
    doc.dispatch('click', m.modal);
    await new Promise(r => setTimeout(r, 0));
    assert.equal(asked, 0);
    assert.ok(m.isOpen());
    answer(decided('apply', { message: 'Access Rules saved' }));
    await host.settle();
    assert.ok(!m.isOpen());
});

test('a test run previews the rules being written, not the saved ones, and writes nothing', async () => {
    const m = await open();
    m.expr().value = "region = 'west'";
    host.reads.PreviewAccessRules = () => ({ valid: true, matchedCount: 1, cases: [
        { evalCaseId: 5, originalSql: 'SELECT 1', shapedSql: 'SELECT 2', applied: true, appliedRules: [{ type: 'where', table: 'orders', expression: 'x' }] }] });
    await m.press('.access-rule-test-btn');
    await host.settle();
    assert.deepEqual(host.readCalls, [{ name: 'PreviewAccessRules', arguments: { tableId: 9, sqls: [],
        rules: [{ ...EAST, expression: "region = 'west'" }] } }]);
    assert.equal(host.calls.length, 1);
    assert.match(m.modal.querySelector('#accessRuleTestResult').textContent, /SELECT 2/);
    await m.press('.access-rule-close-btn');
    await host.settle();
});

test('a read-only Version shows the rules locked and has no save', async () => {
    const m = await open(false);
    assert.equal(m.expr().value, EAST.expression);
    assert.ok(m.expr().disabled);
    assert.equal(m.modal.querySelector('.access-rule-save-btn'), null);
    await m.press('.access-rule-close-btn');
    await host.settle();
    assert.ok(!m.isOpen());
});

test('rules that could not be read cannot be overwritten', async () => {
    host.reads.GetAccessRules = () => host.toolError('no answer');
    AccessRuleEditor.show({ tableId: 9, name: 'orders' }, true);
    const modal = doc.body.children[doc.body.children.length - 1];
    await host.settle();
    assert.ok(modal.querySelector('.access-rule-save-btn').disabled);
    assert.match(modal.querySelector('#accessRuleError').textContent, /no answer/);
});

test('every sentence the window drew above is carried in both languages', () => {
    const drawn = [...sentences].filter(k => k.startsWith(T) || k.startsWith('semantic_layer.tables.'))
        .concat('semantic_layer.tables.accessBtn', 'semantic_layer.tables.accessRulesReadOnly');
    assert.ok(drawn.includes(T + 'tipType') && drawn.includes(T + 'saveFailed'));
    for (const lang of ['ko', 'en']) assert.deepEqual(drawn.filter(k => !(k in MESSAGES[lang])), [], lang);
});
