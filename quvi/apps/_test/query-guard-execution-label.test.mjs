// Purpose: invariant — 실행 이력의 시간 초과 여부는 지금 임계로 다시 계산한 라벨이 정하고, 그때 기록된 timeout 은
// 그 라벨을 뒤집지 못한다. 임계를 올려 normal 이 된 실행은 판정측에서 느린 증거가 아니므로 화면도 normal 로 세운다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 배지 그리기는 조회가 없어 도구가 답할 것이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { domUtils } from './query-guard-tools.mjs';

globalThis.DOMUtils = domUtils();
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };

const { executionLabelBadge } =
    await import('../admin/query-guard/pool/verdict-badges.js');

function pill(html) {
    return html.match(/<span class="pill pill--(\w+)[^"]*">([^<]+)<\/span>/).slice(1);
}

test('timeout 으로 기록됐어도 지금 임계로 normal 이면 normal 배지다 — 기록은 곁에 덧붙일 뿐이다', () => {
    const html = executionLabelBadge('normal', true);
    assert.deepEqual(pill(html), ['green', 'normal']);
    assert.doesNotMatch(html, /pill--(red|amber)/);
    assert.match(html, /query_guard\.pool\.detail\.timeoutRecorded/);
});

test('지금 임계로 timeout 이면 기록과 무관하게 timeout 배지다', () => {
    assert.deepEqual(pill(executionLabelBadge('timeout', true)), ['red', 'timeout']);
    assert.deepEqual(pill(executionLabelBadge('timeout', false)), ['red', 'timeout']);
});

test('기록과 라벨이 같으면 덧붙이는 말이 없다', () => {
    const html = executionLabelBadge('normal', false);
    assert.deepEqual(pill(html), ['green', 'normal']);
    assert.doesNotMatch(html, /timeoutRecorded/);
    assert.doesNotMatch(executionLabelBadge('normal', null), /timeoutRecorded/);
});
