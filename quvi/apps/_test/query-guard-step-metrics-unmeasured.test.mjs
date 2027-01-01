// Purpose: invariant — 재검증·승격 건수 0 은 "다 재고 바뀐 것이 없다"와 "하나도 못 쟀다"를 같은 모양으로 그리지 않는다.
// 서버가 실은 실측 건수·실측 없이 넘긴 건수를 칩으로 그리고, 하나도 못 잰 재검증의 제외 0 은 정상 색으로 칠하지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 칩 그리기는 조회가 없어 도구가 답할 것이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { domUtils } from './query-guard-tools.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (k, ...a) => [k, ...a].join('|') };
globalThis.DOMUtils = domUtils();

const { renderStepMetricsChips } =
    await import('../admin/query-guard/shared/query-guard-step-metrics.js');

const render = (step, m) => renderStepMetricsChips(step, JSON.stringify([{ dbConnectionId: 1, ...m }]));

test('revalidate: 하나도 못 잰 제외 0 은 정상 색이 아니고, 넘긴 건수가 경고색으로 보인다', () => {
    const html = render('revalidate', { demoted: 0, measured: 0, skipped: 5, stopped: false });
    assert.doesNotMatch(html, /pill--green">query_guard\.metrics\.demoted/);
    assert.match(html, /pill--neutral">query_guard\.metrics\.measured 0</);
    assert.match(html, /pill--amber">query_guard\.metrics\.skipped 5</);
});

test('revalidate: 다 재고 제외 0 이면 정상 색이고 넘김 칩은 없다', () => {
    const html = render('revalidate', { demoted: 0, measured: 5, skipped: 0, stopped: false });
    assert.match(html, /pill--green">query_guard\.metrics\.demoted 0</);
    assert.match(html, /query_guard\.metrics\.measured 5</);
    assert.doesNotMatch(html, /metrics\.skipped/);
});

test('promote_candidate: 실측·넘김 건수를 같이 그린다', () => {
    const html = render('promote_candidate', { promoted: 0, measured: 0, skipped: 3, stopped: false });
    assert.match(html, /query_guard\.metrics\.measured 0</);
    assert.match(html, /pill--amber">query_guard\.metrics\.skipped 3</);
});
