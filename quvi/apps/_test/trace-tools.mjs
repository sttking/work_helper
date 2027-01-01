// The tools the Trace and Slow Log screens read, as the host answers them: ListWorkflows (Workflow rows and the Session, summary and
// message views), GetWorkflowTrace (the Workflow detail's views) and GetLog (the Slow Log's view). A test states what a view
// answers in the screen's own shapes — a page of rows, a detail, a text — and this module wraps it the way the tool does
// (`{ success, data: { view, body } }`, a Workflow row in the tool's row vocabulary), so the screens read what they read in the app.
import { host } from './fake-host.mjs';

const FALLBACK_VIEW = { ListWorkflows: 'workflows', GetWorkflowTrace: 'trace', GetLog: 'lines' };
const handlers = { ListWorkflows: {}, GetWorkflowTrace: {}, GetLog: {} };

function dispatcher(tool) {
    return (args) => {
        const view = args.view || FALLBACK_VIEW[tool];
        const handle = handlers[tool][view];
        if (!handle) return host.toolError(`${tool} view ${view} is not stubbed`);
        return handle(args);
    };
}

function install(tool, view, handle) {
    handlers[tool][view] = handle;
    host.tools[tool] = dispatcher(tool);
}

// Whatever the test's handler answers: a refusal or a pending call stands as it is, a promise is wrapped once it settles.
function wrapped(out, wrap) {
    if (out && typeof out.then === 'function') return out.then(value => wrapped(value, wrap));
    return out === host.pending() || (out && out.raw) ? out : wrap(out);
}

/** A body view's answer — `answer` is the body (or a function of the call's arguments), or a refusal as it is. */
function bodyView(view, answer) {
    return (args) => wrapped(typeof answer === 'function' ? answer(args) : answer,
        body => ({ success: true, data: { view, body } }));
}

/** A Workflow row of the screen's shape → the tool's row (the reverse of what core/trace-api.js maps). */
export function toolRow(w) {
    const row = {
        workflowId: w.workflowId, userId: w.userId, workflowType: w.workflowType, startedAt: w.workflowStart, endedAt: w.workflowEnd,
        status: w.workflowStatus, signals: w.signals || [], question: w.inputQuestion
    };
    if (w.failure) row.failure = w.failure;
    if (w.hasVoc) row.hasVoc = true;
    if (w.children && w.children.length) row.subRuns = w.children.map(toolRow);
    return row;
}

/** One page of Workflow rows as the tool answers it; `page` is `tracePageOf(...)`'s shape. */
export function workflowsAnswer(page) {
    return { success: true, data: { page: page.page, limit: page.size, returnedCount: page.content.length,
        totalElements: page.totalElements, sort: page.sort, startFrom: null, startTo: null, hasSignal: false,
        workflows: page.content.map(toolRow), note: 'n' } };
}

export const traceTools = {
    /** `answer(args)` is a screen-shaped page (`tracePageOf`) or a refusal. */
    workflows(answer) {
        install('ListWorkflows', 'workflows',
            (args) => wrapped(typeof answer === 'function' ? answer(args) : answer, workflowsAnswer));
    },
    sessions(answer) { install('ListWorkflows', 'sessions', bodyView('sessions', answer)); },
    summary(answer) { install('ListWorkflows', 'summary', bodyView('summary', answer)); },
    session(answer) { install('ListWorkflows', 'session', bodyView('session', answer)); },
    messages(answer) { install('ListWorkflows', 'messages', bodyView('messages', answer)); },
    timeline(answer) { install('GetWorkflowTrace', 'timeline', bodyView('timeline', answer)); },
    result(answer) { install('GetWorkflowTrace', 'result', bodyView('result', answer)); },
    state(answer) { install('GetWorkflowTrace', 'state', bodyView('state', answer)); },
    record(answer) { install('GetWorkflowTrace', 'record', bodyView('record', answer)); },
    llmCall(answer) { install('GetWorkflowTrace', 'llmCall', bodyView('llmCall', answer)); },
    vocs(answer) { install('GetWorkflowTrace', 'vocs', bodyView('vocs', answer)); },
    slowEvents(answer) { install('GetLog', 'slowEvents', bodyView('slowEvents', answer)); },
    /** The view is no longer answered — the host refuses it. */
    remove(tool, view) { delete handlers[tool][view]; }
};
