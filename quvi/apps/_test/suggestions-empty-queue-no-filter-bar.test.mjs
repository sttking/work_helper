// Purpose: refactor-safety — 조건 없이 본 미판정 큐가 비면 조건·건수·정렬·검색 줄이 서지 않고 '없음' 은 안내 카드 한 곳에서만 말한다.
// 조건을 걸고 빈 것은 조건 탓이라 줄이 남아 조건을 지울 수 있다(#9270).
// 읽는 동안에도 끝난 뒤의 안내 카드 틀을 기다림 표시와 함께 세우고 조건 줄은 그리지 않는다. 그 틀은 아직 '없습니다' 라고 말하지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 호스트의 tools/call 이고, 끝나지 않는 읽기는 답하지 않는 도구다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, openAt, page, NO_COUNTS } from './suggestions-page.mjs';

const { doc, Suggestions } = await suggestionsPage();

async function open(address, hang) {
    reads(name => hang ? host.pending() : name === 'CountSuggestions' ? NO_COUNTS : page([]));
    await openAt(Suggestions, address);
}

test('조건 없이 빈 미판정 큐에는 조건 줄이 없고 안내 카드만 선다', async () => {
    await open('/admin/suggestions');
    assert.equal(doc.querySelector('.sgx-bar').hidden, true);
    assert.ok(doc.querySelector('.sugg__guide'), '안내 카드');
});

test('조건을 걸고 빈 큐에는 조건 줄이 남는다', async () => {
    await open('/admin/suggestions?q=foo');
    assert.equal(doc.querySelector('.sgx-bar').hidden, false);
    assert.equal(doc.querySelector('.sugg__guide'), null);
});

test('조건 없이 읽는 동안에는 조건 줄 대신 안내 카드 틀이 기다림 표시와 함께 선다', async () => {
    await open('/admin/suggestions', true);
    assert.equal(doc.querySelector('.sgx-bar').hidden, true);
    const card = doc.querySelector('.sugg__guide');
    assert.ok(card, '안내 카드 틀');
    assert.ok(card.innerHTML.includes('loading-status'), '카드 안 기다림 표시');
    assert.ok(!card.innerHTML.includes('suggestions.guide.title'), '읽는 동안에는 빈 큐 제목이 없다');
});

test('조건을 걸고 읽는 동안에는 조건 줄이 서고 건수 자리는 기다림 표시다', async () => {
    await open('/admin/suggestions?q=foo', true);
    assert.equal(doc.querySelector('.sgx-bar').hidden, false);
    assert.equal(doc.querySelector('.sugg__guide'), null);
    assert.ok(doc.getElementById('sgCount').innerHTML.includes('loading-status'), '건수 자리 기다림 표시');
});
