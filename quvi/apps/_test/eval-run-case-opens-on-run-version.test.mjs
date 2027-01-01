// Purpose: invariant — web_quvi eval-run-case-opens-on-run-version 이식(#10822). Eval Run 은 끝난 기록이라 그 행의 번호·질문은
// 지금 Branch 와 상관없이 그 run 의 Version 의 Eval Case 로 넘어간다(그 Version 에 행이 없으면 결과가 지금 가리키는 행으로). 어느 Version
// 에도 행이 없을 때만 링크가 없고 그렇다고 말한다. 지금 Version 에 이 run 의 Eval Case 가 없어 두 단추가 꺼지면, 그 까닭을 두 Version 의
// 이름으로 화면에 적는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage, settle } from './eval-page.mjs';

// 지금 Branch 는 main(100) — run 은 Branch work(71) 에서 돌았고, 그 Eval Case 들은 main 에 없다.
const onRunVersion = { evalCaseId: 31, displayNo: 3, viewEvalCaseId: null, viewDisplayNo: null, openVersionId: 71, openDisplayNo: 3,
    question: 'q3', now: { bucket: 'PASS' } };
const repointed = { evalCaseId: null, displayNo: null, viewEvalCaseId: null, viewDisplayNo: null, openVersionId: 72, openDisplayNo: 5,
    question: 'q5', now: { bucket: 'FAIL' } };
const gone = { evalCaseId: null, displayNo: null, viewEvalCaseId: null, viewDisplayNo: null, baseDisplayNo: 8, openVersionId: null,
    openDisplayNo: null, question: 'q8', now: { bucket: 'FAIL' } };
let rows = [onRunVersion, repointed, gone];
const { doc } = await runPage({
    summary: { id: 7, status: 'COMPLETED', totalCount: 3, passCount: 1, failCount: 2, versionId: 71, branchName: 'work' },
    cases: () => ({ runVersionId: 71, rows })
});

function rowOf(question) {
    return doc.getElementById('evalRunBody').querySelectorAll('tr')
        .find(tr => tr.querySelector('.eval__question').textContent.includes(question));
}

test('지금 Branch 에 없는 Eval Case 도 번호와 질문이 그 run 의 Version 의 Eval Case 로 넘어간다', () => {
    const tr = rowOf('q3');
    const links = tr.querySelectorAll('a').map(a => a.getAttribute('href'));
    assert.deepEqual(links, ['/admin/eval/cases/3?run=7&version=71', '/admin/eval/cases/3?run=7&version=71']);
});

test('run 의 Version 에서 행이 사라졌으면 결과가 지금 가리키는 행으로 넘어가고, 번호도 그 행의 것이다', () => {
    const link = rowOf('q5').querySelector('a.row-link');
    assert.equal(link.getAttribute('href'), '/admin/eval/cases/5?run=7&version=72');
    assert.equal(link.textContent, '#5');
});

test('어느 Version 에도 행이 없을 때만 링크가 없고, 열 수 없다고 말한다', () => {
    const tr = rowOf('q8');
    assert.equal(tr.querySelectorAll('a').length, 0);
    assert.ok(tr.querySelector('[data-tooltip="eval_run.page.caseGone"]'));
});

test('지금 Version 에 이 run 의 Eval Case 가 없으면 꺼진 두 단추 곁에 두 Version 의 이름으로 까닭이 선다', () => {
    const note = doc.getElementById('evalRunNotOnVersion');
    assert.equal(note.hidden, false);
    assert.equal(note.querySelector('.alert__message').textContent, 'eval_run.page.notOnVersionNote work main');
});

test('지금 Version 에 하나라도 있으면 그 줄은 걷힌다', async () => {
    rows = [Object.assign({}, onRunVersion, { viewEvalCaseId: 11, viewDisplayNo: 3 })];
    const { VersionBar } = await import('../admin/version/version-bar.js');
    await VersionBar.refresh();
    await settle();

    assert.equal(doc.getElementById('evalRunNotOnVersion').hidden, true);
});
