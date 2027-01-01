// Purpose: incident — web_quvi eval-runs-time-on-server-clock 이식. 2026-12-06 KST 가 아닌 브라우저에서 Eval Runs·콘솔 대화 화면이
// 시각을 브라우저 시간대로 적어, 같은 turn 을 서버 시계(KST)로 적는 Trace 와 몇 시간씩 어긋나 읽혔다(UX-1206-50). 운영 화면은
// 서버 시계로 적는다 — 브라우저 시간대와 상관없이.
process.env.TZ = 'America/Los_Angeles';
const { test } = await import('node:test');
const { default: assert } = await import('node:assert/strict');
const { runsPage } = await import('./eval-page.mjs');

const FORMAT = { 'common.format.date': 'yyyy. MM. dd.', 'common.format.monthDay': 'MM. dd.' };
const { doc } = await runsPage({ runList: { content: [{ id: 7, status: 'COMPLETED', totalCount: 3, passCount: 1,
    triggeredBy: 'user1', startedAt: '2020-03-04T17:06:07' }], totalElements: 1, totalPages: 1, triggeredByOptions: ['user1'] } });

test('KST 가 아닌 PC 에서도 Eval Runs 의 시작 시각은 서버가 보낸 KST 시계 그대로 적힌다', async () => {
    globalThis.I18n.t = (key, ...args) => FORMAT[key] ?? [key, ...args].join(' ');
    const { EvalRuns } = await import('../admin/eval/eval-runs.js');
    await EvalRuns.open();
    const body = doc.getElementById('evalRunsBody');
    // 17:06:07 KST 는 America/Los_Angeles 로 읽으면 전날 00:06 이다.
    assert.match(body.textContent, /2020\. 03\. 04\. 17:06:07/);
    assert.doesNotMatch(body.textContent, /00:06/);
});
