// Purpose: incident — 2026-10-29 Suggestions 의 수를 못 읽으면 실패를 조용히 삼키고 종류 × 동사 표와 고르는 줄을 0 으로 그려, 따로 읽힌
// 목록에 미판정 행이 보이는데 표는 미판정 0 이라고 말했다(#2551). 세지 못한 수는 0 이 아니라 모름(—)으로 그리고 남긴다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 수는 ListSuggestions 의 view counts 가 읽고, 실패는 도구의 거절이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, openAt, page, NO_COUNTS } from './suggestions-page.mjs';

let countsFail = false;
reads(name => {
    if (name === 'CountSuggestions') return countsFail ? host.toolError('503') : NO_COUNTS;
    return page([{ id: 's-1', status: 'PENDING', kind: 'EVAL_CASE', action: 'ADD', source: 'MCP', signals: [] }]);
});

const { doc, Suggestions } = await suggestionsPage();
const warned = [];
console.warn = (...args) => warned.push(args.join(' '));

async function open(fail) {
    countsFail = fail;
    warned.length = 0;
    await openAt(Suggestions, '/admin/suggestions');
}

function pendingSegment() {
    return doc.querySelectorAll('[data-sg-seg="status"]').find(b => b.dataset.sgV === 'PENDING');
}

test('수를 못 읽으면 표와 고르는 줄은 0 이 아니라 — 로 그리고, 실패를 console 에 남긴다', async () => {
    await open(true);
    assert.equal(doc.querySelector('.sgx__corner b').textContent, '—', '표의 전체 칸');
    assert.equal(pendingSegment().querySelector('b').textContent, '—', '상태 줄의 미판정 칸');
    assert.ok(doc.querySelectorAll('.sgx__cell--zero b').every(b => b.textContent === '—'), '표의 빈 칸');
    assert.ok(warned.some(line => line.includes('counts failed') && line.includes('503')), warned.join('\n'));
});

test('읽은 수가 0 이면 0 으로 그린다', async () => {
    await open(false);
    assert.equal(doc.querySelector('.sgx__corner b').textContent, '0');
    assert.equal(pendingSegment().querySelector('b').textContent, '0');
    assert.equal(warned.filter(line => line.includes('[Suggestions]')).length, 0);
});
