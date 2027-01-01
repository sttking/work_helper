// Purpose: incident — 2026-12-06 코드 리뷰(#9424): agent 나 API 가 15분처럼 고르기 칸에 없는 분 수로 저장한 event 조건을 열면
// 칸이 첫 값(1분)을 보여 주고, 간격을 건드리지 않고 저장해도 1분으로 바뀌었다. 저장된 분 수는 칸에 보태져 그대로 서야 한다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call(ReadQuFeed)로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mcpEventsPage } from './mcp-events-page.mjs';

const base = { state: 'ACTIVE', enabled: true, parameters: [], sql: 'select 1', description: 'd', notifyOn: 'BECOMES_MET', payload: 'COUNT' };
const conditions = [
    { ...base, id: 'c15', name: 'every_15', everyMinutes: 15 },
    { ...base, id: 'c10', name: 'every_10', everyMinutes: 10 }
];
const { doc } = await mcpEventsPage({ conditions: () => ({ approvalRequired: false, sources: [], conditions }) });
const settle = () => new Promise(r => setTimeout(r, 10));

async function openEdit(id) {
    const row = doc.getElementById('meCondBody').querySelector(`tr[data-id="${id}"]`);
    row.querySelector('[data-act="edit"]').click(); // 모달이 닫힐 때까지 끝나지 않으니 기다리지 않는다
    await settle();
    const overlay = doc.body.children[doc.body.children.length - 1];
    return { overlay, interval: overlay.querySelector('[data-field="interval"]') };
}
const optionValues = select => select.querySelectorAll('option').map(o => o.getAttribute('value'));

test('고르기 칸에 없는 분 수로 저장된 조건은 그 분 수가 칸에 서고 고른 값이 된다', async () => {
    const m = await openEdit('c15');
    assert.deepEqual(optionValues(m.interval), ['1', '5', '10', '15', '30', '60', 'cron']);
    assert.equal(m.interval.value, '15');
    m.overlay.remove();
});

test('고르기 칸에 있는 분 수면 칸은 그대로다', async () => {
    const m = await openEdit('c10');
    assert.deepEqual(optionValues(m.interval), ['1', '5', '10', '30', '60', 'cron']);
    assert.equal(m.interval.value, '10');
    m.overlay.remove();
});
