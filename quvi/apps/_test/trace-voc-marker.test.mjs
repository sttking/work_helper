// Purpose: invariant — web_quvi TraceVocMarkerTest, moved with the screen: a turn's VOC marker stands in Trace's list and
// session detail when the tool says a VOC was left on it (a row's `hasVoc`, a session's `vocWorkflowIds`), and where VOCs cannot
// be read — a deployment without chat, or a person who does not read them, where the tool leaves the mark out — only the marker is
// missing; the list and the session still stand and no error is shown. The list marks only the rows of the page it drew.
// Rule: VOC-I13
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, tracePageOf, alerts } from './trace-page.mjs';

const turn = (id, extra = {}) => ({ workflowId: id, workflowType: 'CHAT', userId: 'user1', workflowStart: '2026-12-01T10:00:00',
    workflowEnd: '2026-12-01T10:00:03', workflowStatus: 'completed', inputQuestion: 'q ' + id, signals: [],
    children: id === 'wf-1' ? [{ workflowId: 'wf-1a', workflowStatus: 'completed', signals: [] }] : [], ...extra });
let marked = ['wf-2'];
traceTools.workflows(() => tracePageOf([turn('wf-1', { hasVoc: marked.includes('wf-1') }), turn('wf-2', { hasVoc: marked.includes('wf-2') })]));
traceTools.summary(() => ({ since: '10m', from: '2026-12-01T10:00:00', turns: 2, errors: 0, signals: 0 }));
let vocWorkflowIds = ['wf-1'];
traceTools.session(() => ({ session: { sessionId: 's-1', userId: 'user1', sessionStatus: 'active' },
    workflows: [turn('wf-1'), turn('wf-2')], ...(vocWorkflowIds ? { vocWorkflowIds } : {}) }));
traceTools.messages(() => []);

const doc = await tracePage('/admin/trace?view=workflow');
const { TraceList } = await import('../admin/trace/trace-list.js');
const { TraceSession } = await import('../admin/trace/trace-session.js');
const { frameHistory } = await import('../admin/core/frame-history.js');

const vocRows = root => doc.querySelectorAll(`#${root} tbody tr`)
    .filter(tr => tr.querySelector('.status-badge--voc'))
    .map(tr => tr.querySelector('a').getAttribute('href').split('?')[0].split('/').pop());

test('신고가 달린 발화에 VOC 배지가 서고, 목록은 표시를 행에서 받는다 — 따로 묻지 않는다', async () => {
    await TraceList.open();
    assert.deepEqual(vocRows('history-content'), ['wf-2']);
    assert.deepEqual(host.calls.filter(c => c.name === 'ListWorkflows').map(c => c.arguments.view || 'workflows').sort(),
        ['summary', 'workflows']);
    // 신호가 없고 신고만 있는 칸에는 '-' 가 서지 않는다.
    const cell = doc.querySelectorAll('#history-content tbody tr').at(-1).querySelector('.trace-signals');
    assert.equal(cell.textContent, 'VOC');
});

test('Session 상세는 신고가 달린 발화를 상세와 함께 받는다 — 한 대화의 발화 수에 상한이 없다', async () => {
    frameHistory.pushState(null, '', '/admin/trace/sessions/s-1');
    await TraceSession.open();
    assert.deepEqual(vocRows('history-session-content'), ['wf-1']);
});

test('신고를 못 읽는 배포·사람(도구가 표시를 싣지 않는다)에서는 표시만 비고, 목록과 Session 은 뜨며 오류를 띄우지 않는다', async () => {
    marked = [];
    vocWorkflowIds = null;
    alerts.length = 0;
    frameHistory.pushState(null, '', '/admin/trace?view=workflow');
    await TraceList.open();
    assert.equal(doc.querySelectorAll('#history-content tbody tr').length, 3);
    assert.deepEqual(vocRows('history-content'), []);
    frameHistory.pushState(null, '', '/admin/trace/sessions/s-1');
    await TraceSession.open();
    assert.equal(doc.querySelectorAll('#history-session-content tbody tr').length, 2);
    assert.deepEqual(vocRows('history-session-content'), []);
    assert.deepEqual(alerts, []);
});
