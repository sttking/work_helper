// Purpose: invariant — web_quvi eval-nav-designated-run-index 이식. 고른 run 은 목록의 거르기다. Eval Case 목록 위 분류 메뉴와
// "보이는 것 실행" 의 대상도 같은 run 낱값으로 묻고, 그 run 의 Eval Case 만 센다 — 목록은 그 run 의 Eval Case 인데 실행 대상이
// Branch 전부를 세지 않는다.
// 앱에서는 navigator 의 색인(web_quvi `/case-index`)이 같은 거르기의 목록 도구(ReadEval cases)다. [보이는 것 실행] 단추는 앱에 없다
// (실행은 채팅에서 에이전트가 한다) — 그 대상이던 shownIds 를 본다.
// Rule: TI-C11
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase, settle } from './eval-cases-page.mjs';

const ALL = [11, 12, 13, 14].map((id, i) => evalCase(id, i + 1));
const IN_RUN_7 = new Set([12, 14]);
const { doc } = await casesPage({
    address: '/admin/eval/cases?run=7',
    tests: args => (args.runId === 7 ? ALL.filter(t => IN_RUN_7.has(t.id)) : ALL),
    runResults: { results: [], hasMore: false },
    classify: { axis: 'HETEROGENEOUS', versionId: 100, groups: [], evalCaseIdToGroupKey: {} }
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const { EvalFilters } = await import('../admin/eval/eval-filters.js');
const listReads = () => host.calls.filter(c => c.name === 'ReadEval' && c.arguments.view === 'cases').map(c => c.arguments);

test('고른 run 이 있으면 분류 메뉴와 "보이는 것 실행" 의 대상은 그 run 의 Eval Case 만 센다', async () => {
    await nav.refresh();
    assert.ok(listReads().length > 0);
    assert.ok(listReads().every(a => a.runId === 7), '색인도 목록도 고른 run 을 싣는다');
    assert.deepEqual(nav.shownIds(), [12, 14]);
    assert.match(doc.querySelector('#evalNavList .eval__nav-all .eval__nav-count').textContent, /^2$/);
});

test('run 을 걷으면 다시 전부를 센다', async () => {
    await doc.dispatch('click', doc.querySelector('#evalFilterChips [data-filter-remove="run"]'));
    await settle();
    assert.equal(EvalFilters.getAddress().run, null);
    assert.equal(listReads().at(-1).runId, undefined);
    assert.deepEqual(nav.shownIds(), [11, 12, 13, 14]);
});
