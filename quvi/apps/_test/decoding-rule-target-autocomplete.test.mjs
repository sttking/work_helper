// Purpose: invariant — Decoding Rule 편집 창에서 사람은 대상을 semantic `table.column` 으로 찾아 고르고, 저장하는 것은 그 column 이
// 싣는 Physical Column 의 위치다. 고른 칸은 그 Physical Column 을 보이고, 고르지 않으면 보내지 않는다.
// web_quvi decoding-rule-target-autocomplete 의 사본 — 앱의 쓰기는 EditDecodingRules 이고 그 도구는 대상을 semantic `Table.column` 으로 받아
// quvi-data 가 그 column 이 싣는 Physical Column 의 위치로 저장한다. 그래서 「보낸 위치」는 「보낸 column 이름이 고른 후보의 것」이다.
// 쓰기가 Branch 를 묻지 않게 판은 Branch 위에 선다(web_quvi 시험은 공용 쓰기 계층을 싣지 않았다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decoding-rules-content', roles: ['SL_EDITOR'], branch: { versionId: 20, branchName: 'edit-1' } });
// 고르기 창이 칸 밑에 자리를 잡고 커서 줄로 스크롤한다 — MiniDocument 에는 배치가 없다.
const elementProto = Object.getPrototypeOf(doc.createElement('input'));
elementProto.getBoundingClientRect ??= () => ({ left: 0, bottom: 0, width: 0 });
elementProto.scrollIntoView ??= () => {};
elementProto.focus ??= () => {};

const region = { universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: 'region_cd' };
const status = { universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: 'status_cd' };
const candidates = [
    { target: region, physicalName: 'sales.orders.region_cd', semanticName: 'orders.region', description: 'Sales region' },
    { target: status, physicalName: 'sales.orders.status_cd', semanticName: 'orders.status', description: null }
];
const created = [];
host.reads.ListDecodingRuleCandidateColumns = () => ({ columns: candidates });
host.tools.EditDecodingRules = args => {
    created.push(args);
    return { success: true, data: { column: args.column } };
};

const { mountDecodingRules } = await import('../admin/agent/decoding-rules.js');
await mountDecodingRules();
await settle();

const tick = () => new Promise(r => setTimeout(r, 0));

async function openNew() {
    // 기다리지 않는다 — 만들기 단추의 손잡이는 창이 닫힐 때 끝난다.
    doc.dispatch('click', doc.getElementById('drCreate'));
    await tick();
    const overlay = doc.body.children[doc.body.children.length - 1];
    return {
        overlay,
        hidden: () => overlay.querySelector('input[type="hidden"][data-field="target"]'),
        button: () => overlay.querySelector('[data-dr-pick]')
    };
}

async function search(m, text) {
    await doc.dispatch('click', m.button());
    const q = m.overlay.querySelector('.dr-pop [data-pick-q]');
    q.value = text;
    await doc.dispatch('input', q);
    return m.overlay.querySelector('.dr-pop [data-pick-body]');
}

test('semantic 이름으로 찾아 고르면 칸에 그 column 이 서고, 저장은 그 Physical Column 의 위치를 보낸다', async () => {
    created.length = 0;
    const m = await openNew();
    assert.equal(m.hidden().value, '', 'nothing is picked yet');
    assert.match(m.button().innerHTML, /curation\.dr\.form\.target\.pick/);

    const body = await search(m, 'orders.region');
    const row = body.querySelector('[data-pick-value="orders.region"]');
    assert.ok(row, 'the column is offered by its semantic name');
    assert.match(row.innerHTML, /Sales region/);
    await doc.dispatch('click', row);
    await tick();
    assert.equal(m.hidden().value, 'orders.region');
    assert.match(m.button().getAttribute('title') || '', /sales\.orders\.region_cd/);

    await doc.dispatch('click', m.overlay.querySelector('[data-act="submit"]'));
    await settle();
    // 기본 강도가 없으면 그것을 먼저 만든다(column `*`) — 여기서 보는 것은 column 규칙이 보낸 대상이다.
    const columnRules = created.filter(c => c.column !== '*');
    assert.equal(columnRules.length, 1);
    assert.equal(columnRules[0].column, 'orders.region', 'the picked candidate, whose Physical Column is sales.orders.region_cd');
});

test('고르지 않으면 보내지 않고 고르라고 한다', async () => {
    created.length = 0;
    const m = await openNew();
    const body = await search(m, 'orders.regio_x');
    assert.equal(body.querySelector('[data-pick-value]'), null, 'no candidate matches');
    await doc.dispatch('keydown', m.overlay.querySelector('.dr-pop [data-pick-q]'), { key: 'Escape' });

    await doc.dispatch('click', m.overlay.querySelector('[data-act="submit"]'));
    await settle();
    assert.equal(created.length, 0);
    assert.ok(doc.contains(m.overlay), 'the window stays open');
    await doc.dispatch('click', m.overlay.querySelector('[data-act="cancel"]'));
});
