// Purpose: invariant — 화면은 Guard Rule 이 막은 판정과 거절한 SQL 을 유사도 차단과 갈라 세운다(RULE_BLOCK · REFUSED 는
// 유사도 BLOCK 의 빨강이 아니다).
// Rule: YJ-Q049
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 서버를 부르지 않는 그리기 시험이라 주소만 앱의 frame-history 에 둔다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { atAddress, domUtils } from './query-guard-tools.mjs';

globalThis.DOMUtils = domUtils();
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('?tab=log');

const { verdictBadge, stateBadge } =
    await import('../admin/query-guard/pool/verdict-badges.js');

function color(html) {
    return html.match(/pill--(\w+)/)[1];
}

test('Guard Rule 이 막은 판정과 거절한 SQL 은 유사도 BLOCK 의 색이 아니다', () => {
    assert.equal(color(verdictBadge('BLOCK')), 'red');
    assert.notEqual(color(verdictBadge('RULE_BLOCK')), 'red');
    assert.match(verdictBadge('RULE_BLOCK'), /query_guard\.pool\.verdict\.ruleBlock/);
    assert.notEqual(color(stateBadge('REFUSED')), color(stateBadge('BLOCKED')));
});
