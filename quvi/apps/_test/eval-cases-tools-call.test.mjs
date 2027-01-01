// Purpose: boundary — Eval Cases 화면이 web_quvi 의 REST 대신 호스트에 부르는 도구와 그 인자. 읽기는 모두 에이전트도 쓰는 ReadEval 의
// view 다. 목록·navigator 색인은 view cases 에 web_quvi 주소의 낱값 그대로(`ofRun` 은 서버가 `run` 과 같은 좁히기로 읽던 것 — 도구는
// `runId` 하나, 번호 범위 `evalCaseIds` 는 `evalCaseRange`), 분류는 view classify {axis}, 바뀐 묶음·Element 는 view reach, 최신 결과는 view
// latestResults, 고른 run 은 view runCases {runId, viewVersionId} 와 view runResults {runId, after, size}, Effort Preset 켬은 ReadVersions
// {area:'settings'}, Eval Profile 목록은 ReadEval {area:'evalProfiles'}. Universe·versionId 는 싣지 않는다 — 도구는 연결의
// Universe·Version 을 읽는다. 쓰는 도구는 부르지 않는다 — 쓰기는 채팅에서 에이전트가 한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase, savedResult, classification, reopen, settle } from './eval-cases-page.mjs';

const tests = Array.from({ length: 25 }, (_, i) => evalCase(11 + i, 1 + i));
const { doc, EvalCases } = await casesPage({
    address: '/admin/eval/cases?q=sales&searchIn=both&evalCaseIds=1-30&by=duplicates&group=g1&changed=1&table=orders&column=amount&ofRun=7&page=2',
    tests, latest: [savedResult(11, 5)], settings: { effortPresetEnabled: true }, profiles: [{ id: 'p1', name: 'p1', attributes: { dept: '01' } }],
    classify: classification('HOMOGENEOUS', { g1: tests.map(t => t.id) }),
    version: { branches: [{ versionId: 205, branchName: 'fix-sales', status: 'ACTIVE' }], pinned: 205 }, versionId: 205,
    runCases: { rows: [{ viewEvalCaseId: 11, viewDisplayNo: 1, now: { resultId: 1107 } }] },
    runResults: { results: [savedResult(11, 7, { id: 1107 })], hasMore: false, lastResultId: 1107 }
});
const calls = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const evalCalls = view => calls('ReadEval').filter(a => a.view === view);

test('목록은 주소의 거르기를 ReadEval cases 의 인자로 그대로 싣고, page 는 화면이 자른다 — ofRun 은 runId 다', () => {
    assert.deepEqual(evalCalls('cases')[0], { view: 'cases', q: 'sales', searchIn: 'both', evalCaseRange: '1-30', by: 'duplicates', table: 'orders',
        column: 'amount', runId: 7, group: ['g1'], changed: true });
    const frag = doc.querySelector('#evalListContainer .eval__list-fragment');
    assert.equal(frag.dataset.currentPage, '1');
    assert.equal(frag.dataset.totalPages, '2');
    assert.equal(frag.dataset.totalElements, '25');
    assert.deepEqual(doc.querySelectorAll('#evalListContainer .data-grid__row').map(r => r.dataset.evalCaseId), ['31', '32', '33', '34', '35']);
});

test('navigator 의 색인은 검색·번호·run 만 싣는다 — 묶음은 색인을 묶는 쪽이다. 분류는 축 하나, 바뀐 묶음·Element 는 닿는 범위 도구다', () => {
    assert.ok(evalCalls('cases').some(a => JSON.stringify(a) === JSON.stringify({ view: 'cases', q: 'sales', searchIn: 'both', evalCaseRange: '1-30', runId: 7 })));
    // 거르기가 바뀔 때마다 navigator 가 재료를 다시 맞춘다(web_quvi 와 같다) — 몇 번이든 같은 인자다.
    const once = list => [...new Set(list.map(a => JSON.stringify(a)))].map(a => JSON.parse(a));
    assert.deepEqual(once(evalCalls('classify')), [{ view: 'classify', axis: 'HOMOGENEOUS' }]);
    assert.deepEqual(once(evalCalls('reach')), [{ view: 'reach' }, { view: 'reach', table: 'orders', column: 'amount' }]);
    assert.ok(calls('ReadVersions').some(a => a.area === 'settings'));
});

test('최신 결과는 ReadEval latestResults 하나다 — view 만(연결의 Version)', () => {
    assert.deepEqual(evalCalls('latestResults'), [{ view: 'latestResults' }]);
});

test('주소의 run 은 그 run 의 결과를 지금 Branch 의 Eval Case 에 짝지어 얹는다 — runCases 의 viewVersionId 는 version 줄의 Branch', async () => {
    host.calls.length = 0;
    await reopen(EvalCases, '/admin/eval/cases?run=7');
    assert.deepEqual(evalCalls('runCases'), [{ view: 'runCases', runId: 7, viewVersionId: 205 }]);
    assert.deepEqual(evalCalls('runResults'), [{ view: 'runResults', runId: 7, after: 0, size: 20 }]);
    assert.deepEqual(evalCalls('latestResults'), [], '고른 run 을 보는 동안 최신 결과로 덮지 않는다');
    assert.equal(doc.getElementById('evalPinnedNotice').hidden, false);
    assert.match(doc.getElementById('eval-status-slot-11').innerHTML, /eval_main\.verdict\.pass/);
});

test('Eval Profile 목록은 ReadEval 의 설정 영역 evalProfiles 다', async () => {
    host.calls.length = 0;
    doc.getElementById('evalProfilesBtn').click();
    await settle();
    assert.deepEqual(calls('ReadEval'), [{ area: 'evalProfiles' }]);
    assert.match(doc.body.innerHTML, /dept = 01/);
    doc.querySelector('.modal [data-act="close"]').click();
});

test('쓰는 도구를 부르지 않는다', () => {
    for (const write of ['EditEval', 'SuggestAddEvalCase', 'SuggestEditEvalCase', 'SuggestDeleteEvalCase', 'EditVersions']) {
        assert.equal(host.calls.filter(c => c.name === write).length, 0, write);
    }
});
