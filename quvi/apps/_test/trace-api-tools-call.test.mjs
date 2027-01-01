// Purpose: boundary — the Trace screens reach quvi-data through the host's `tools/call` of the tools an agent uses, never REST:
// ListWorkflows (the Workflow list and the Session list, detail and messages, and the window counts), GetWorkflowTrace (the
// Workflow detail's views) and GetLog (the Slow Log's view). Each read sends the REST endpoint's query parameters and path
// variables as the tool's arguments (only what web_quvi's QuviTraceApiClient sends: blank values and the axis's absent clauses
// left out) and returns what web_quvi read — a page object, a bare list, a text. A refusal rejects with the server's words. The
// error-spike dot reads ListWorkflows' errorSpike view and opens its envelope. The Workflow detail's result and report come
// from one read, null where the turn has none; a Node state or record from its one field; a Generation by field only when asked.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools, workflowsAnswer } from './trace-tools.mjs';

await host.connect();
const { TraceAPI } = await import('../admin/core/trace-api.js');

const last = () => host.calls.at(-1);
const ROW = { workflowId: 'wf-1', workflowType: 'NL2SQL', userId: 'user1', workflowStart: '2026-12-16T09:00:00',
    workflowEnd: '2026-12-16T09:00:40', workflowStatus: 'error', inputQuestion: '잔액', signals: ['no_data'],
    failure: { category: 'SQL_EXECUTION', message: 'no column', errorId: 'e-1' }, parentWorkflowId: null, hasVoc: true,
    children: [{ workflowId: 'wf-c', workflowType: 'NL2SQL', userId: 'user1', workflowStart: '2026-12-16T09:00:05',
        workflowEnd: null, workflowStatus: 'active', inputQuestion: '하위', signals: [], failure: null, parentWorkflowId: 'wf-1',
        hasVoc: false, children: [] }] };
const PAGE = { content: [ROW], page: 1, size: 20, totalElements: 21, sort: 'time,desc' };
const filter = {
    userId: ' ', question: '잔액', startFrom: '2026-12-10T00:00:00', startTo: '2026-12-16T23:59:59', status: '', workflowType: 'REPORT',
    hasSignal: true, universeId: 3, exactUser: true, channel: 'CHAT', group: 'g1'
};

test('Workflow 목록은 발화 축의 조건을 싣고 도구의 행을 화면의 행으로 받는다 — 빈 칸·계정 없는 계정 일치·Universe 는 싣지 않는다', async () => {
    traceTools.workflows(PAGE);
    const got = await TraceAPI.workflows(filter, 'user,asc', 1, 20);
    assert.deepEqual(last(), { name: 'ListWorkflows', arguments: { page: 1, limit: 20, questionChars: 4000, question: '잔액',
        startFrom: '2026-12-10T00:00:00', startTo: '2026-12-16T23:59:59', workflowType: 'REPORT', hasSignal: true, channel: 'CHAT',
        group: 'g1', sort: 'user,asc' } });
    assert.deepEqual(got, { content: [ROW], page: 1, size: 20, totalElements: 21, sort: 'time,desc', windowCut: false });
    await TraceAPI.workflows(Object.assign({}, filter, { userId: 'user1', hasSignal: false }), null, 0, 20);
    assert.equal(last().arguments.exactUser, true);
    assert.equal(last().arguments.hasSignal, undefined);
    assert.equal(last().arguments.sort, undefined);
});

test('Workflow 목록: 시작이 없는 조건은 도구의 가장 긴 창으로 읽고(잘렸으면 알린다), 쪽 크기는 도구의 상한 안이다', async () => {
    host.tools.ListWorkflows = () => {
        const out = workflowsAnswer(PAGE);
        out.data.windowCut = 'cut';
        return out;
    };
    const got = await TraceAPI.workflows({ startTo: '2026-12-16T23:59:59' }, null, 0, 500);
    assert.equal(last().arguments.startFrom, '2000-01-01T00:00:00');
    assert.equal(last().arguments.limit, 100);
    assert.equal(got.windowCut, true);
});

test('Workflow 목록: Workflow 의 상태가 아닌 값(옛 링크)은 조건이 아니고, Support Call 은 어느 목록 화면에도 서지 않는다', async () => {
    traceTools.workflows(PAGE);
    await TraceAPI.workflows({ status: 'closed', startFrom: '2026-12-10T00:00:00' }, null, 0, 20);
    assert.equal(last().arguments.status, undefined);
    await TraceAPI.workflows({ status: 'ERROR', startFrom: '2026-12-10T00:00:00' }, null, 0, 20);
    assert.equal(last().arguments.status, 'error');

    const calls = host.calls.length;
    const none = await TraceAPI.workflows({ workflowType: 'SUPPORT_CALL' }, null, 0, 20);
    assert.deepEqual(none.content, []);
    assert.equal(host.calls.length, calls, '묻지 않고 비운다');
});

test('Session 목록은 session 축의 조건만 싣고 쪽 객체 그대로 받는다', async () => {
    traceTools.sessions({ content: [{ sessionId: 's-1' }], page: 0, size: 20, totalElements: 1, sort: 'ended,desc' });
    const got = await TraceAPI.sessions(Object.assign({}, filter, { userId: 'user1', status: 'closed' }), 'ended,desc', 0, 20);
    assert.deepEqual(last().arguments, { view: 'sessions', page: 0, limit: 20, userId: 'user1', question: '잔액',
        startFrom: '2026-12-10T00:00:00', startTo: '2026-12-16T23:59:59', status: 'closed', sort: 'ended,desc' });
    assert.deepEqual(got, { content: [{ sessionId: 's-1' }], page: 0, size: 20, totalElements: 1, sort: 'ended,desc' });
});

test('요약·Session 상세·대화 기록은 경로 변수·query 를 같은 이름으로 싣는다 — 상세는 신고가 달린 발화 id 도 받는다', async () => {
    traceTools.summary({ since: '10m', turns: 1, errors: 0, signals: 0 });
    await TraceAPI.summary(null);
    assert.deepEqual(last().arguments, { view: 'summary' });
    await TraceAPI.summary('45m');
    assert.deepEqual(last().arguments, { view: 'summary', since: '45m' });
    traceTools.session({ session: { sessionId: 's-1' }, workflows: [], vocWorkflowIds: ['wf-1'] });
    assert.deepEqual(await TraceAPI.sessionDetail('s-1'), { session: { sessionId: 's-1' }, workflows: [], vocWorkflowIds: ['wf-1'] });
    assert.deepEqual(last().arguments, { view: 'session', sessionId: 's-1' });
    traceTools.session({ session: { sessionId: 's-1' }, workflows: [] });
    assert.deepEqual((await TraceAPI.sessionDetail('s-1')).vocWorkflowIds, [], '신고를 못 읽는 배포는 이 칸이 빠진다');
    traceTools.messages([{ messageId: 1 }]);
    assert.deepEqual(await TraceAPI.sessionMessages('s-1'), [{ messageId: 1 }]);
    assert.deepEqual(last().arguments, { view: 'messages', sessionId: 's-1' });
});

test('긴 몸은 조각(bodyText)으로 오고 nextOffset 을 따라 이어 읽는다', async () => {
    const whole = JSON.stringify([{ messageId: 1, message: 'x'.repeat(30) }]);
    host.tools.ListWorkflows = (args) => args.offset
        ? { success: true, data: { view: 'messages', totalChars: whole.length, offset: args.offset, nextOffset: null, bodyText: whole.slice(args.offset) } }
        : { success: true, data: { view: 'messages', totalChars: whole.length, offset: 0, nextOffset: 20, bodyText: whole.slice(0, 20) } };
    assert.deepEqual(await TraceAPI.sessionMessages('s-1'), [{ messageId: 1, message: 'x'.repeat(30) }]);
    assert.deepEqual(last().arguments, { view: 'messages', sessionId: 's-1', offset: 20 });
});

test('실패 몰림은 ListWorkflows 의 errorSpike 보기 — 봉투를 열고, 성공이 아니면 reject 한다', async () => {
    host.tools.ListWorkflows = () => ({ success: true, data: { errors: 7, alerting: true, window: '5m', threshold: 5 } });
    assert.deepEqual(await TraceAPI.errorSpike(), { errors: 7, alerting: true, window: '5m', threshold: 5 });
    assert.deepEqual(last(), { name: 'ListWorkflows', arguments: { view: 'errorSpike' } });
    host.tools.ListWorkflows = () => ({ success: false, error: { code: 'NOT_AUTHORIZED' } });
    await assert.rejects(TraceAPI.errorSpike());
});

test('Slow Log 는 GetLog 의 slowEvents 보기를 기록된 소스마다 불러 시각 내림차순으로 합친다 — ERROR 면 kind 를 싣는다', async () => {
    const sources = [{ name: 'quvi', transport: 'SELF', lines: 40 }, { name: 'web_quvi', transport: 'PUSH', lines: 3 }];
    const ev = (source, time) => ({ source, time, kind: 'SLOW QUERY', raw: 'r' });
    traceTools.slowEvents(args => ({ sources, events: args.sourceName === 'quvi'
        ? [ev('quvi', '2026-12-16 09:00:03.000'), ev('quvi', '2026-12-16 09:00:01.000')]
        : [ev('web_quvi', '2026-12-16 09:00:02.000'), ev('web_quvi', null)] }));
    const got = await TraceAPI.slowEvents('3', false);
    assert.deepEqual(got.events.map(e => e.time), ['2026-12-16 09:00:03.000', '2026-12-16 09:00:02.000', '2026-12-16 09:00:01.000']);
    assert.deepEqual(got.sources, sources);
    const asked = host.calls.filter(c => c.name === 'GetLog').map(c => c.arguments);
    assert.deepEqual(asked.map(a => a.sourceName).sort(), ['quvi', 'web_quvi']);
    assert.deepEqual(asked.find(a => a.sourceName === 'quvi'), { view: 'slowEvents', sourceName: 'quvi', limit: 3 });
    await TraceAPI.slowEvents(500, true);
    assert.equal(last().arguments.kind, 'ERROR');
    assert.equal(last().arguments.limit, 500);
});

test('도구의 거절은 그 말을 단 Error 로, 호스트가 부르지 못한 것(선언 안 된 도구)도 reject 로 온다', async () => {
    traceTools.workflows(() => host.toolError('범위 밖의 발화입니다'));
    await assert.rejects(TraceAPI.workflows({}, null, 0, 20), /범위 밖의 발화입니다/);
    traceTools.remove('ListWorkflows', 'messages');
    await assert.rejects(TraceAPI.sessionMessages('s-1'));
});

test('발화 상세는 workflowId 로 읽고 — 결과·보고서는 한 번에 읽어 없으면 null, node 상태·기록은 그 한 칸, Generation 은 한 호출 하나와 필드별일 때만 byField', async () => {
    const timeline = { workflowId: 'wf-1', nodes: [] };
    traceTools.timeline(timeline);
    assert.deepEqual(await TraceAPI.workflow('wf-1'), timeline);
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'timeline' } });

    traceTools.result({ result: null, report: null });
    assert.equal(await TraceAPI.workflowResult('wf-1'), null);
    assert.equal(await TraceAPI.workflowReport('wf-1'), null);
    traceTools.result({ result: { finalAnswer: 'a', sqls: [] }, report: { reportId: 3, title: 't' } });
    const before = host.calls.length;
    const [result, report] = await Promise.all([TraceAPI.workflowResult('wf-1'), TraceAPI.workflowReport('wf-1')]);
    assert.deepEqual(result, { finalAnswer: 'a', sqls: [] });
    assert.deepEqual(report, { reportId: 3, title: 't' });
    assert.equal(host.calls.length - before, 1, '함께 부른 둘은 읽기를 나눠 쓴다');
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'result' } });

    traceTools.vocs([{ id: 1 }]);
    assert.deepEqual(await TraceAPI.workflowVocs('wf-1'), [{ id: 1 }]);
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'vocs' } });
    traceTools.state({ state: null });
    assert.equal(await TraceAPI.nodeState('wf-1', 'n-1'), null);
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'state', nodeId: 'n-1' } });
    traceTools.record({ record: '{}' });
    assert.equal(await TraceAPI.record('wf-1', 'final_state:1'), '{}');
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'record', field: 'final_state:1' } });
    traceTools.llmCall({ format: 'structured', prompt: null, fields: '{}', output: null, failure: null });
    await TraceAPI.generation('wf-1', 'g-1', true);
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'llmCall', llmCalls: ['g-1'], byField: true } });
    await TraceAPI.generation('wf-1', 'g-1', false);
    assert.deepEqual(last(), { name: 'GetWorkflowTrace', arguments: { workflowId: 'wf-1', view: 'llmCall', llmCalls: ['g-1'] } });
});
