// Purpose: invariant — Decoding Rule 목록의 「안 보냄」 거르기는 quvi-data 가 규칙마다 준 보내지 않는 까닭(leftOut)이 있는 규칙만 고른다. 화면이
// 다시 판정하지 않으므로 「규칙 안 보냄」 배지의 까닭도, Column Profile 이 없거나 일부만이라 보내지 않는 것도 같은 하나에 든다. 끈 규칙은 「끔」
// 으로 가고 「안 보냄」에 들지 않는다. 끈 줄은 손잡이(켬·편집) 밖의 칸이 흐려지고, 건수 0 인 거르기는 흐려진다. 목록을 못 읽으면 건수 칸은
// 비지 않고 기다림(–)으로 남는다 — 비면 칩이 줄어 뒤의 [새로고침]·[+ 새 규칙] 이 옮겨 간다.
// web_quvi decoding-rule-not-sent-filter 의 사본 — 거르기 줄은 앱의 index.html, 읽기는 fake host 의 ListDecodingRuleRows 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const BRANCH = 20;
// 주소로 들어온 거르기도 받는다
const { doc } = await panelPage({ panel: 'decoding-rules-content', address: '/admin/agent?status=notSent', roles: ['SL_EDITOR'],
    branch: { versionId: BRANCH, branchName: 'edit-1' } });

const rule = (id, column, over) => ({
    id, versionId: BRANCH, nodeType: 'SQL_AGENT', kind: 'VALUE_PENALTY', site: 'VALUE', targetKey: column, enabled: true,
    target: column === '*' ? null : { universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: column },
    semanticName: column === '*' ? null : 'orders.' + column, physicalName: column === '*' ? null : 'sales.orders.' + column,
    params: { strength: '3', operator: 'user1', schedule: 'manual' }, leftOut: null, ...over
});
const rules = [
    rule(1, '*'),
    rule(2, 'region', { leftOut: 'NAME_CLASH' }),
    rule(3, 'city', { leftOut: 'NO_PROFILE' }),
    rule(4, 'code', { leftOut: 'INCOMPLETE' }),
    rule(5, 'zone', { enabled: false }),
    rule(6, 'kind'),
    rule(7, 'grade', { leftOut: 'VALUE_CAP', params: { strength: '10', operator: 'user1', schedule: 'manual' } })
];

let listFails = false;
host.reads.ListDecodingRuleRows = () => (listFails ? host.toolError('down') : { rules: rules.map(r => ({ ...r })) });
host.tools.EditDecodingRules = args => ({ success: true, data: { column: args.column } });

const { mountDecodingRules } = await import('../admin/agent/decoding-rules.js');
await mountDecodingRules();
await settle();

const listed = () => doc.querySelectorAll('#drBody tr[data-id]').map(tr => tr.getAttribute('data-id'));
const filterButton = value => doc.querySelector(`#drFilter [data-filter="${value}"]`);
const count = value => filterButton(value).querySelector('[data-filter-count]').textContent;

test('주소의 status=notSent 로 들어오면 quvi 가 보내지 않는다고 한 켜진 규칙만 보인다', () => {
    assert.equal(filterButton('notSent').getAttribute('aria-checked'), 'true');
    assert.deepEqual(listed().sort(), ['2', '3', '4', '7']);
});

test('다른 칸이 말하지 않는 까닭으로 보내지 않는 규칙은 그 까닭을 단 「규칙 안 보냄」 배지가 선다', () => {
    const row = doc.querySelector('tr[data-id="7"]').innerHTML;
    assert.ok(row.includes('data-tooltip="curation.dr.leftOut.VALUE_CAP">curation.dr.collected.notSent'), row);
});

test('거르기 건수 — 안 보냄은 leftOut 이 있는 규칙 수이고 끈 규칙은 끔으로만 센다. 0 인 거르기는 흐려진다', () => {
    assert.equal(count(''), '7');
    assert.equal(count('notSent'), '4');
    assert.equal(count('off'), '1');
    assert.equal(count('failed'), '0');
    for (const value of ['', 'notSent', 'off']) assert.ok(!filterButton(value).classList.contains('dr-filter--empty'), value);
    for (const value of ['failed', 'partial']) assert.ok(filterButton(value).classList.contains('dr-filter--empty'), value);
});

test('끈 규칙 줄은 흐린 줄로 서고 켬 스위치·편집 단추는 그대로 있다', async () => {
    await doc.dispatch('click', filterButton(''));
    await settle();
    const off = doc.querySelector('tr[data-id="5"]');
    assert.ok(off.classList.contains('dr-row--off'));
    assert.ok(off.querySelector('[data-toggle="5"]') && off.querySelector('[data-open="5"]'));
    for (const id of ['1', '2', '6']) assert.ok(!doc.querySelector(`tr[data-id="${id}"]`).classList.contains('dr-row--off'), id);
    assert.ok(doc.querySelector('tr[data-id="1"]').classList.contains('dr-row--default'));
});

test('기본 강도 줄을 끄면 그 줄도 같은 꼴로 흐려진다', async () => {
    const toggle = doc.querySelector('[data-toggle="1"]');
    toggle.checked = false;
    await doc.dispatch('change', toggle);
    await settle();
    const row = doc.querySelector('tr[data-id="1"]');
    assert.ok(row.classList.contains('dr-row--off') && row.classList.contains('dr-row--default'));
});

test('목록을 못 읽으면 거르기 건수는 0 도 빈 칸도 아닌 기다림(–)이다', async () => {
    listFails = true;
    await doc.dispatch('click', doc.querySelector('#drRefresh'));
    await settle();
    listFails = false;
    for (const value of ['', 'notSent', 'off', 'failed', 'partial']) assert.equal(count(value), '–', value);
    for (const value of ['', 'failed']) assert.ok(!filterButton(value).classList.contains('dr-filter--empty'), value);
});
