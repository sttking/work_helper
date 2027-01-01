// Purpose: incident — 2026-10 이전, 판정 근거 칸이 부등호를 늘 `<` 로 찍어 PASS 행이 `0.9412 < 0.85` 처럼 판정과
// 모순되게 보였고, 판정 배지가 BLOCK 만 비교해 BLOCK_INFRA(인프라 장애로 막은 판정)가 초록 PASS 로 샐 수 있었다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 배지 그리기는 조회가 없어 도구가 답할 것이 없다. 주소(frame-history)를
// 세우지 않는다 — 배지 모듈이 주소를 읽기 시작하면 이 파일이 import 에서 깨진다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { domUtils } from './query-guard-tools.mjs';

globalThis.DOMUtils = domUtils();
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };

const { scoreVsThreshold, verdictBadge } =
    await import('../admin/query-guard/pool/verdict-badges.js');

function op(html) {
    return html.match(/<span class="query-guard__muted">(\S+) /)[1];
}

test('점수가 임계와 같으면 부등호는 ≥ 다 — score < threshold 일 때만 < 를 찍는다', () => {
    assert.equal(op(scoreVsThreshold(0.85, 0.85)), '≥');
    assert.equal(op(scoreVsThreshold(0.9412, 0.85)), '≥');
    assert.equal(op(scoreVsThreshold(0.8, 0.85)), '&lt;');
});

test('부등호는 표시용 반올림이 아니라 원본 값으로 정한다', () => {
    // 0.8499 는 임계 자릿수(소수 둘째)로 반올림하면 0.85 와 같아 보이지만 임계 아래다.
    assert.equal(op(scoreVsThreshold(0.8499, 0.85)), '&lt;');
});

test('BLOCK_INFRA 는 BLOCK 과 같은 빨강 배지다 — 초록 PASS 로 새지 않는다', () => {
    const html = verdictBadge('BLOCK_INFRA');
    assert.match(html, /pill--red/);
    assert.doesNotMatch(html, /pill--green/);
    assert.match(html, />BLOCK_INFRA</);
    assert.match(verdictBadge('BLOCK'), /pill--red/);
    assert.match(verdictBadge('PASS'), /pill--green/);
});
