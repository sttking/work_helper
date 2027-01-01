// The workflow detail on the test DOM, and the wire it reads: what GetWorkflowTrace's views (and ListWorkflows') answer, built
// the way web_quvi's TraceDetail*Test built WorkflowTraceDto — times are milliseconds after T0, tokens a tokenUsage JSON.
import { host } from './fake-host.mjs';
import { tracePage } from './trace-page.mjs';
import { traceTools } from './trace-tools.mjs';

export const T0 = '2026-01-01T10:00:00';

/** The wall-clock text `ms` milliseconds after T0 (zone-less ISO, as quvi-data sends it). */
export function at(ms) {
    const d = new Date(Date.UTC(2026, 0, 1, 10, 0, 0) + ms);
    return d.toISOString().replace('Z', '');
}

export function gen(id, from, to, extra = {}) {
    return { id, model: 'm', tokenUsage: null, generationStart: at(from), generationEnd: to == null ? null : at(to), hasPrompt: true,
        hasOutput: true, failureCategory: null, ...extra };
}

export function tokens(input, output) {
    return JSON.stringify({ inputTokens: input, outputTokens: output });
}

export function node(id, name, from, to, generations = [], extra = {}) {
    return { nodeId: id, nodeName: name, nodeStatus: 'completed', nodeStart: at(from), nodeEnd: to == null ? null : at(to),
        hasState: false, afterTurn: false, generations, ...extra };
}

/** One GetWorkflowTrace timeline answer — a completed 'hi' turn of `totalMs` unless told otherwise. */
export function wire(extra = {}, totalMs = 1000) {
    return { workflowId: 'wf-1', inputQuestion: 'hi', workflowStart: T0, workflowEnd: at(totalMs), workflowStatus: 'completed',
        workflowType: 'QUVIBOT', profile: null, sqlAttempts: null, nodes: [], reading: null, failure: null, parent: null, children: [],
        supportOf: null, supportCalls: [], effortPreset: null, clientIp: null, channel: null, nodeSkips: null, records: [],
        nodeEfforts: null, ...extra };
}

/** sqlAttempts text — each `{ sql, execTimeMs, rowCount, errorMessage, endedAt(ms) }`. */
export function attempts(...list) {
    return JSON.stringify(list.map(a => ({ execTimeMs: null, rowCount: null, errorMessage: null, ...a,
        endedAt: a.endedAt == null ? undefined : at(a.endedAt) })));
}

// The page goes up when the test file imports this — the fake host's channel must open outside any one test, or it closes when
// that test ends.
const page = await tracePage('/admin/trace/workflows/wf-1');
// 눈금 맞추기·아코디언이 inline style 을 고친다 — MiniDocument 의 요소에는 style 이 없다.
Object.defineProperty(Object.getPrototypeOf(page.createElement('div')), 'style', {
    get() { return (this._style ||= {}); },
    configurable: true
});

/**
 * Puts the detail up at `address` with the tools answering from `answers` (`workflow` is the timeline view's answer, or a function
 * of the asked id; `result`/`report` default to none; `vocs` to none) and opens it. Returns the document and the detail root.
 */
export async function openDetail(answers, { address = '/admin/trace/workflows/wf-1', lang = 'ko' } = {}) {
    const doc = page;
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    const { useLanguage } = await import('../admin/shared/i18n.js');
    useLanguage(lang);
    const w = answers.workflow;
    traceTools.timeline(args => (typeof w === 'function' ? w(args) : w));
    // 결과와 보고서는 한 view 가 싣는다 — 없는 쪽은 null 이다.
    traceTools.result(args => (typeof answers.result === 'function' ? answers.result(args) : {
        result: answers.result && Object.keys(answers.result).length ? answers.result : null,
        report: answers.report && Object.keys(answers.report).length ? answers.report : null }));
    // `vocs: null` is a deployment with the browser channel off — the view is not there.
    if (answers.vocs === null) traceTools.remove('GetWorkflowTrace', 'vocs');
    else traceTools.vocs(answers.vocs === undefined ? () => [] : args => {
        const out = answers.vocs(args);
        return out && out.vocs ? out.vocs : out;
    });
    if (answers.nodeState) traceTools.state(answers.nodeState);
    if (answers.record) traceTools.record(answers.record);
    if (answers.generation) traceTools.llmCall(answers.generation);
    const { TraceDetail } = await import('../admin/trace/trace-detail.js');
    await TraceDetail.open();
    await host.settle();
    return { doc, root: doc.getElementById('history-workflow-content') };
}
