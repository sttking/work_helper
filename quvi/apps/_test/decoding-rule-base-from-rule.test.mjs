// Purpose: incident — 2026-12-30 기본 강도가 꺼졌거나 없을 때 그것을 따르는 규칙의 창에서 저장하면 기본 강도는 써졌는데 규칙 저장이
// "Give strength or enabled — what changes" 로 거절되고, 다시 저장해도 이미 한 기본 강도 쓰기를 되풀이해 또 거절됐다(#13346).
// 도구는 quvi-data 의 거절(바뀐 것 없는 수정, 이미 있는 규칙의 추가)을 그대로 흉내 낸다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc, alerts } = await panelPage({ panel: 'decoding-rules-content', roles: ['SL_EDITOR'], branch: { versionId: 20, branchName: 'edit-1' } });
// 화면의 Loading.button 처럼 저장을 돌려준다 — 거절이 창에 닿아야 창이 남는지 본다.
globalThis.Loading.button = (button, busy) => busy;

const target = column => ({ universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: column });
const rule = (id, column, strength, enabled = true) => ({
    id, versionId: 20, nodeType: 'SQL_AGENT', kind: 'VALUE_PENALTY', site: 'VALUE', targetKey: column, enabled,
    target: column === '*' ? null : target(column),
    semanticName: column === '*' ? null : 'orders.' + column, physicalName: column === '*' ? null : 'sales.orders.' + column,
    params: strength == null ? {} : { strength }
});
const nameOf = r => r.semanticName || '*';

let rows = [];
let writes = [];
let refuseColumn = null;
let failReads = 0;
const refused = message => ({ success: false, error: { message } });
host.reads.ListDecodingRuleRows = () => {
    if (failReads > 0) {
        failReads--;
        throw new Error('read failed');
    }
    return { rules: rows.map(r => ({ ...r, params: { ...r.params } })) };
};
host.tools.EditDecodingRules = args => {
    writes.push(args);
    if (args.column === refuseColumn) return refused('refused');
    const row = rows.find(r => nameOf(r) === args.column);
    if (args.op === 'add') {
        if (row) return refused('already has a rule');
        rows.push(rule(rows.length + 10, args.column.replace('orders.', ''), args.strength == null ? null : String(args.strength)));
        return { success: true, data: { column: args.column } };
    }
    if (args.strength == null && args.enabled == null) return refused('Give strength or enabled — what changes');
    const same = (args.strength == null || String(args.strength) === row.params.strength) && (args.enabled == null || args.enabled === row.enabled);
    if (same) return refused('No change');
    if (args.strength != null) row.params.strength = String(args.strength);
    if (args.enabled != null) row.enabled = args.enabled;
    return { success: true, data: { column: args.column } };
};

const { mountDecodingRules } = await import('../admin/agent/decoding-rules.js');

const lastOverlay = () => doc.body.children[doc.body.children.length - 1];
const errors = () => alerts.filter(a => a[1] === 'error');
const saved = () => alerts.filter(a => a[1] === 'success').length;
const edit = (column, more) => ({ op: 'edit', kind: 'VALUE_PENALTY', column, ...more });

async function open(list, id) {
    rows = list;
    await mountDecodingRules();
    await settle();
    await doc.dispatch('click', doc.querySelector(`[data-open="${id}"]`));
    return lastOverlay();
}

async function submit(overlay) {
    await doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await settle();
}

beforeEach(() => {
    writes = [];
    alerts.length = 0;
    refuseColumn = null;
    failReads = 0;
});

test('꺼진 기본 강도를 따르는 규칙의 창에서 저장하면 기본 강도만 켜고 저장으로 끝난다', async () => {
    await submit(await open([rule(1, '*', '8', false), rule(2, 'region', null)], 2));

    assert.deepEqual(writes, [edit('*', { enabled: true })]);
    assert.deepEqual(errors(), []);
    assert.equal(saved(), 1);
});

test('기본 강도가 없으면 만들기만 하고 저장으로 끝난다', async () => {
    await submit(await open([rule(2, 'region', null)], 2));

    assert.deepEqual(writes, [{ op: 'add', kind: 'VALUE_PENALTY', column: '*', strength: 1 }]);
    assert.deepEqual(errors(), []);
    assert.equal(saved(), 1);
});

test('아무것도 바꾸지 않고 저장하면 쓰지 않고 저장으로 끝난다', async () => {
    await submit(await open([rule(1, '*', '8'), rule(2, 'region', '3')], 2));

    assert.deepEqual(writes, []);
    assert.deepEqual(errors(), []);
    assert.equal(saved(), 1);
});

test('기본 강도를 만든 뒤 새 규칙이 거절되면, 다시 저장할 때 기본 강도를 또 만들지 않는다', async () => {
    host.reads.ListDecodingRuleCandidateColumns = () => ({ columns: [{ semanticName: 'orders.city', target: target('city') }] });
    rows = [];
    await mountDecodingRules();
    await settle();
    // 기다리지 않는다 — 만들기 단추의 손잡이는 창이 닫힐 때 끝난다.
    doc.dispatch('click', doc.getElementById('drCreate'));
    await settle();
    const overlay = lastOverlay();
    overlay.querySelector('[data-field="target"]').value = 'orders.city';
    refuseColumn = 'orders.city';
    await submit(overlay);
    assert.deepEqual(writes.map(w => w.column), ['*', 'orders.city']);
    assert.equal(errors().length, 1);

    refuseColumn = null;
    writes = [];
    await submit(overlay);
    assert.deepEqual(writes, [{ op: 'add', kind: 'VALUE_PENALTY', column: 'orders.city' }]);
    assert.equal(saved(), 1);
});

test('기본 강도를 쓴 뒤 목록을 못 읽으면 창이 남고, 다시 저장할 때 읽은 것을 따른다', async () => {
    const overlay = await open([rule(1, '*', '8', false), rule(2, 'region', null)], 2);
    failReads = 1;
    await submit(overlay);
    assert.equal(saved(), 0);
    assert.equal(errors().length, 1);

    await submit(overlay);
    assert.deepEqual(writes, [edit('*', { enabled: true })], 'the base strength is written once');
    assert.equal(saved(), 1);
});
