// Purpose: invariant — an Eval Case page leads to the Trace of what it shows, inside the app: the [Trace] at the end of the
// Predicted SQL card opens the workflow detail of the shown result, and each square of the judgement history opens the Trace of
// that run (its i-tip says so). A run with no Workflow (it ended before the Agent ran) is a plain square, and a person Trace is
// closed to gets no Trace handle at all (web_quvi drew these for the same people the Trace screen opens to).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, reopen, evalCase, savedResult } from './eval-cases-page.mjs';

const ID = 7;
const history = [
    { runId: 3, bucket: 'FAIL', workflowId: 'wf-3', runStartedAt: '2026-12-01T09:00:00', branchName: 'main', versionNumber: 4 },
    { runId: 4, bucket: 'PASS', workflowId: null, runStartedAt: '2026-12-02T09:00:00', branchName: 'main', versionNumber: 4 }
];
const { doc, EvalCases } = await casesPage({
    address: '/admin/eval/cases/' + ID,
    tests: [evalCase(ID, ID)],
    latest: [savedResult(ID, 4, { workflowId: 'wf-4' })],
    history
});

test('예측 SQL 칸 끝의 [Trace] 는 보이는 결과의 발화 상세로 간다', () => {
    const slot = doc.getElementById('evalCaseTraceSlot');
    assert.deepEqual(slot.querySelectorAll('a').map(a => [a.getAttribute('href'), a.textContent]), [['/admin/trace/workflows/wf-4', 'Trace']]);
});

test('판정 이력의 칸은 그 run 의 Trace 로 가고, Workflow 가 없는 run 은 누를 수 없는 칸이다', () => {
    const cells = doc.querySelectorAll('.eval__strip-cell');
    assert.deepEqual(cells.map(c => [c.localName, c.getAttribute('href')]), [['a', '/admin/trace/workflows/wf-3'], ['span', null]]);
});

test('Trace 가 닫힌 사람에게는 [Trace] 도 이력 칸의 링크도 없다', async () => {
    const { GATES } = await import('../admin/registry.js');
    const { useRoles } = await import('../admin/core/roles.js');
    const trace = GATES.TRACE;
    GATES.TRACE = ['SYSTEM_ADMIN'];
    useRoles(['UNIVERSE_ADMIN']);
    try {
        await reopen(EvalCases, '/admin/eval/cases/' + ID);
        assert.equal(doc.getElementById('evalCaseTraceSlot').innerHTML, '');
        assert.equal(doc.querySelectorAll('.eval__strip-cell').length, 2);
        assert.equal(doc.querySelectorAll('a.eval__strip-cell').length, 0);
    } finally {
        GATES.TRACE = trace;
    }
});
