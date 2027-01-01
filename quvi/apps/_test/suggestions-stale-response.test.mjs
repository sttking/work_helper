// Purpose: incident — 2026-10-29 Suggestions 화면은 조건을 바꿀 때마다 목록과 수를 새로 읽으면서 앞 조건의 읽기를 버리지 않아, 늦게
// 온 앞 조건의 응답이 지금 조건의 목록·수를 덮었다(#2551). 주소와 걸린 조건은 지금 것인데 표와 행은 다른 조건의 것이 됐다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 이고, 뒤로 가기는 앱 안 주소(pop)다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, openAt } from './suggestions-page.mjs';

const { doc, Suggestions } = await suggestionsPage();
const { frameHistory } = await import('../admin/core/frame-history.js');

// 응답은 테스트가 풀 때까지 붙잡아 둔다 — 어느 읽기가 먼저 끝날지를 테스트가 정한다.
let pending = [];
reads((name, args) => new Promise((resolve, reject) => pending.push({ name, args, resolve, reject })));

async function open() {
    pending = [];
    frameHistory.replaceState(null, '', '/admin/suggestions');
    Suggestions.open();
    await host.settle();
    // 주소를 바꾸고 뒤로 가기처럼 다시 읽게 한다 — 조건 줄을 누른 것과 같은 refresh 길이다.
    return async address => { frameHistory.replaceState(null, '', address); Suggestions.pop(); await host.settle(); };
}

function take(status, kind) {
    const name = kind === 'counts' ? 'CountSuggestions' : 'ListSuggestionQueue';
    const i = pending.findIndex(r => r.name === name && (r.args.status || 'PENDING') === status);
    assert.ok(i >= 0, `${status} ${kind}: ${pending.map(r => r.name + JSON.stringify(r.args)).join(', ')}`);
    return pending.splice(i, 1)[0];
}

function listPage(status, total) {
    return { content: [{ id: `s-${status}`, status, kind: 'EVAL_CASE', action: 'ADD', source: 'MCP', place: `place-${status}`,
        signals: [] }], totalElements: total, totalPages: 1, number: 0 };
}

test('앞 조건의 목록·수가 지금 조건의 응답보다 늦게 와도 지금 조건의 목록과 수가 남는다', async () => {
    const navigate = await open();
    await navigate('/admin/suggestions?status=APPLIED');

    take('APPLIED', 'list').resolve(listPage('APPLIED', 7));
    take('APPLIED', 'counts').resolve({ cells: { 'EVAL_CASE:ADD': 7 }, byStatus: {}, bySource: {} });
    await host.settle();
    take('PENDING', 'list').resolve(listPage('PENDING', 3));
    take('PENDING', 'counts').resolve({ cells: { 'EVAL_CASE:ADD': 3 }, byStatus: {}, bySource: {} });
    await host.settle();

    const list = doc.getElementById('sgList').innerHTML;
    assert.ok(list.includes('place-APPLIED'), list);
    assert.ok(!list.includes('place-PENDING'), list);
    assert.equal(doc.querySelector('#sgTotal').textContent, '7');
    assert.equal(doc.querySelector('.sgx__corner b').textContent, '7');
});

test('앞 조건의 읽기가 늦게 실패해도 지금 조건의 목록과 수를 지우지 않는다', async () => {
    const navigate = await open();
    await navigate('/admin/suggestions?status=APPLIED');

    take('APPLIED', 'list').resolve(listPage('APPLIED', 7));
    take('APPLIED', 'counts').resolve({ cells: { 'EVAL_CASE:ADD': 7 }, byStatus: {}, bySource: {} });
    await host.settle();
    take('PENDING', 'list').resolve(host.toolError('503'));
    take('PENDING', 'counts').resolve(host.toolError('503'));
    await host.settle();

    assert.ok(doc.getElementById('sgList').innerHTML.includes('place-APPLIED'));
    assert.equal(doc.querySelector('#sgTotal').textContent, '7');
    assert.equal(doc.querySelector('.sgx__corner b').textContent, '7');
});

test('Batch 보기로 바꾼 뒤 늦게 온 목록 응답은 Batch 머리를 덮지 않는다', async () => {
    const navigate = await open();
    await navigate('/admin/suggestions?view=batch');

    const batches = pending.findIndex(r => r.name === 'ListSuggestionBatches');
    assert.ok(batches >= 0, pending.map(r => r.name).join(', '));
    pending.splice(batches, 1)[0].resolve({ batches: { content: [], totalElements: 0, totalPages: 0, number: 0 }, looseTotal: 0 });
    await host.settle();
    take('PENDING', 'list').resolve(listPage('PENDING', 3));
    await host.settle();

    const list = doc.getElementById('sgList').innerHTML;
    assert.ok(!list.includes('place-PENDING'), list);
    assert.ok(list.includes('suggestions.list.empty'), list);
});
