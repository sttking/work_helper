// Purpose: invariant — 담당자 없음·실행 주체 전환 거부로 그 연결만 멈춘 단계는 SUCCESS 로 끝나므로,
// 서버가 지표에 실은 haltReason 을 화면이 경고색 칩으로 그려야 한다. 안 그리면 아무것도 안 돈 밤이 정상으로 보인다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 칩 그리기는 조회가 없어 도구가 답할 것이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { domUtils } from './query-guard-tools.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (k, ...a) => [k, ...a].join('|') };
globalThis.DOMUtils = domUtils();

const { renderStepMetricsChips } =
    await import('../admin/query-guard/shared/query-guard-step-metrics.js');

const REASON = '담당자가 지정되지 않았다';

for (const [step, countKey] of [['revalidate', 'demoted'], ['promote_candidate', 'promoted']]) {
    test(`${step}: 멈춘 사유가 경고색 칩으로 그려진다 (건수 0 이어도)`, () => {
        const html = renderStepMetricsChips(step,
            JSON.stringify([{ dbConnectionId: 1, [countKey]: 0, stopped: true, haltReason: REASON }]));
        assert.match(html, /pill--amber">query_guard\.metrics\.halted 담당자가 지정되지 않았다</);
    });

    test(`${step}: 사유가 없으면 멈춤 칩이 없다`, () => {
        const html = renderStepMetricsChips(step,
            JSON.stringify([{ dbConnectionId: 1, [countKey]: 2, stopped: false }]));
        assert.doesNotMatch(html, /halted/);
    });
}

test('사유 속 HTML 은 이스케이프된다', () => {
    const html = renderStepMetricsChips('revalidate',
        JSON.stringify([{ dbConnectionId: 1, demoted: 0, haltReason: '<img src=x>' }]));
    assert.doesNotMatch(html, /<img/);
});
