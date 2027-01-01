// Purpose: invariant — web_quvi 의 Eval Case 페이지(`/cases/{번호}?run=&version=`) 이식(#10822). Eval Run 의 결과는 그 run 의 Version 에서
// 열린다: 지금 Branch(main) 에 없는 Eval Case 도 그 Version 에서 읽고, 그 run 의 결과를 그 Version 의 행에 짝지어 그린다. 지금 Version 이
// 아니라 읽기만 되며, 그 줄이 어느 Version(versionPill 의 이름)인지와 어느 Eval Run 의 결과인지 화면에 적는다. 목록으로 돌아가는 링크는
// 이 화면 안에서 목록을 세우지 않고 링크대로 다시 선다(지금 Branch 의 목록).
// Rule: TI-C11
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase, savedResult } from './eval-cases-page.mjs';

const RUN_VERSION = 71;
const ON_RUN_VERSION = evalCase(904, 4);
const { doc } = await casesPage({
    address: '/admin/eval/cases/4?run=7&version=' + RUN_VERSION,
    version: { branches: [{ versionId: RUN_VERSION, branchName: 'work', status: 'ACTIVE' }] },
    tests: args => (args.versionId === RUN_VERSION ? [ON_RUN_VERSION] : []),
    runCases: args => ({ runVersionId: RUN_VERSION, rows: args.viewVersionId === RUN_VERSION
        ? [{ evalCaseId: 904, displayNo: 4, viewEvalCaseId: 904, viewDisplayNo: 4, now: { resultId: 904 * 100 + 7, bucket: 'PASS' } }] : [] }),
    runResults: { results: [savedResult(904, 7)], hasMore: false },
    detail: savedResult(904, 7),
    history: [],
    refs: { versionId: RUN_VERSION, references: {} },
    classify: { axis: 'HOMOGENEOUS', versionId: RUN_VERSION, groups: [], evalCaseIdToGroupKey: {} }
});
const reads = view => host.calls.filter(c => c.name === 'ReadEval' && c.arguments.view === view).map(c => c.arguments);

test('지금 Branch 에 없는 Eval Case 도 그 run 의 Version 에서 읽어 연다', () => {
    assert.ok(reads('cases').some(a => a.versionId === RUN_VERSION));
    assert.equal(doc.querySelector('#evalCaseView .eval__page-no').textContent, '#4');
    assert.equal(doc.querySelector('#evalCaseView .empty-state'), null);
});

test('그 run 의 결과는 그 Version 의 행에 짝지어 그린다', () => {
    assert.ok(reads('runCases').length > 0);
    assert.ok(reads('runCases').every(a => a.viewVersionId === RUN_VERSION));
    assert.equal(doc.getElementById('evalCaseNoResult').hidden, true);
});

test('지금 Version 이 아니라 읽기만 되고, 어느 Version 의 어느 Eval Run 결과인지 화면에 적는다', () => {
    const notice = doc.getElementById('evalReadOnlyNotice');
    assert.equal(notice.hidden, false);
    assert.equal(notice.querySelector('.alert__message').textContent, 'eval.readOnly.runVersion work 7');
});

test('목록으로 가는 링크는 화면 안에서 목록을 세우지 않는다 — 링크대로 다시 선다', async () => {
    let prevented = false;
    await doc.dispatch('click', doc.querySelector('#evalCaseView [data-case-back]'), { preventDefault() { prevented = true; } });
    assert.equal(prevented, false);
});
