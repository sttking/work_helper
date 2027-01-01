// The Eval Runs and Eval Run screens for tests — the globals web_quvi's eval tests set, the screen's markup taken from the
// app's index.html, the fake host connected and the frame's address set. Messages come back as their key and arguments joined by
// a space (web_quvi's tests' `I18n.t`). `runSummary`/`runCases`/… serve the ReadEval views the way quvi-data shapes them (the DTO as
// the view's body); a handler returning `host.pending()` never answers.
// 파일 이름이 `*.test.mjs` 가 아니라 `node --test` 가 직접 돌리지 않는다.
import fs from 'node:fs';
import { MiniDocument } from './mini-dom.mjs';
import { host } from './fake-host.mjs';

const INDEX = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');

/** index.html 에서 그 화면의 뿌리 하나 — `from` 의 `<div id=…>` 부터 다음 화면의 주석 앞까지. 화면이 선 모양으로(hidden 없이). */
export function screenMarkup(rootId) {
    const start = INDEX.indexOf('<div id="' + rootId + '"');
    if (start < 0) throw new Error(rootId + ' is not in index.html');
    const end = INDEX.indexOf('\n        <!--', start);
    return INDEX.slice(start, end).replace(/ hidden>/, '>');
}

export const RUNS_ROOT = 'evalRuns-content';
export const RUN_ROOT = 'evalRun-content';

export const key = (k, ...args) => [k, ...args].join(' ');

/**
 * 화면 하나를 `address` 에 세운다 — 전역·markup·fake host·주소. 화면 모듈은 부른 쪽이 import 해 mount·open 한다(모듈은 한 번만
 * 실린다 — 한 시험 파일에 화면 하나). `roles` 를 주면 host context 의 역할로 쓴다. → { doc, alerts, confirms }
 */
export async function evalPage({ root, address, roles, t = key, confirm = true, markup } = {}) {
    const doc = new MiniDocument();
    doc.readyState = 'complete';
    doc.visibilityState = 'visible';
    globalThis.document = doc;
    globalThis.window = globalThis;
    window.addEventListener = () => {};
    globalThis.I18n = { t, has: () => false, lang: 'en' };
    globalThis.ICONS = new Proxy({}, { get: () => '' });
    globalThis.InfoTip = { html: (text) => '<span class="info-tip">' + text + '</span>', htmlRaw: (text) => '<span class="info-tip">' + text + '</span>' };
    const alerts = [];
    globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push([message, type]) };
    const confirms = [];
    globalThis.ConfirmDialog = { show: async (message, opts) => { confirms.push([message, opts]); return confirm; }, discard: async () => true };
    Object.defineProperty(Object.getPrototypeOf(doc.createElement('div')), 'style', {
        get() { return (this._style ||= {}); },
        configurable: true
    });
    await import('../admin/shared/escape.js');
    await import('../admin/shared/dom-utils.js');
    await import('../admin/shared/server-time.js');
    await import('../admin/shared/time-text.js');
    doc.body.innerHTML = markup || screenMarkup(root);
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    await host.connect();
    return { doc, alerts, confirms };
}

/** The connection's Version, as the version bar reads it — main 하나와, 연결이 선 Version(`pinned`). */
export function serveVersion({ mainVersionId = 100, pinned = mainVersionId, history = [{ versionId: mainVersionId, version: 3 }], branches = [] } = {}) {
    const ok = body => ({ success: true, data: { body } });
    host.tools.ReadVersions = (args) => {
        if (args.view === 'main') return ok({ versionId: mainVersionId, universeId: 1 });
        if (args.view === 'activeBranch') return ok({ versionId: pinned });
        if (args.view === 'history') return ok(history);
        if (args.view === 'diff') return ok({ entries: [] });
        if (args.view === 'branches') {
            return ok({ main: { versionId: mainVersionId }, branches: branches.filter(b => !args.status || b.status === args.status) });
        }
        throw new Error('no ReadVersions view ' + args.view);
    };
    host.reads.ListSemanticTables = () => ({ tables: pinned == null ? [] : [{ tableId: 1, versionId: pinned, name: 't' }] });
    host.reads.ListExpressions = () => ({ expressions: [] });
    host.reads.ListJoins = () => ({ joins: [] });
}

/** 판정이 서는 몇 번의 event loop — 호스트와 앱 사이의 말이 멎을 때까지. */
export async function settle() {
    await host.settle();
}

const answer = (v, args) => (typeof v === 'function' ? v(args) : v);
const refused = () => host.toolError('refused');

/**
 * ReadEval 를 세운다 — view 마다 몸(quvi 의 DTO 그대로)이나 그것을 돌려주는 함수를 주면 도구의 봉투 `{ success, data: { view, body } }`
 * 로 싸서 답한다. 설정 영역은 `evalProfiles` 키다. 거절(`host.toolError`)·`host.pending()` 은 싸지 않고 그대로 간다. 주지 않은 view 는
 * 거절된다. 이미 선 ReadEval 의 view 에 더한다.
 */
export function serveEval(views) {
    const prior = host.evalViews || {};
    host.evalViews = Object.assign(prior, views);
    host.tools.ReadEval = async args => {
        const handler = args.area ? host.evalViews[args.area] : host.evalViews[args.view];
        if (handler === undefined) return refused();
        const out = await answer(handler, args);
        if (typeof out === 'symbol' || (out && (out.raw || out.rpcError))) return out;
        return args.area ? out : { success: true, data: { view: args.view, body: out } };
    };
}

/**
 * Eval Run 화면을 `/admin/eval/runs/{runId}` 에 세우고 연다. 도구마다 값(또는 인자를 받는 함수)을 준다 — 주지 않은 읽기는
 * 거절된다(web_quvi 시험의 500). → { doc, alerts, confirms, EvalRun, opened }
 */
export async function runPage({ runId = 7, address, roles, summary, cases, presetVerdict, settingsDiff, runList, confirm, markup, beforeOpen } = {}) {
    const page = await evalPage({ root: RUN_ROOT, address: address || '/admin/eval/runs/' + runId, roles, confirm, markup });
    serveVersion();
    host.evalViews = {};
    serveEval({ runSummary: summary, runCases: cases, presetVerdict, runSettingsDiff: settingsDiff, runPage: runList });
    if (beforeOpen) beforeOpen(page.doc);
    const { EvalRun } = await import('../admin/eval/eval-run-page.js');
    EvalRun.mount();
    const opened = EvalRun.open();
    await settle();
    return { ...page, EvalRun, opened };
}

/** Eval Runs 화면을 `address` 에 세우고 연다. `runList` 는 ReadEval view runPage 의 답(또는 인자를 받는 함수). */
export async function runsPage({ address = '/admin/eval/runs', roles, runList, beforeOpen, confirm, markup } = {}) {
    const page = await evalPage({ root: RUNS_ROOT, address, roles, confirm, markup });
    serveVersion();
    host.evalViews = {};
    serveEval({ runPage: runList });
    if (beforeOpen) beforeOpen(page.doc);
    const { EvalRuns } = await import('../admin/eval/eval-runs.js');
    EvalRuns.mount();
    const opened = EvalRuns.open();
    await settle();
    return { ...page, EvalRuns, opened };
}
