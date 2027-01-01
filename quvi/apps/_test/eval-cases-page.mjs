// The Eval Cases screen for tests — eval-page.mjs's globals and fake host, the screen's markup from the app's index.html,
// and the ReadEval views served the way quvi-data shapes them (`/sql` as the lists array, latest results as an array, …). A read a test
// does not give is refused (web_quvi's tests' 500). One screen per test file — the module loads once.
// 파일 이름이 `*.test.mjs` 가 아니라 `node --test` 가 직접 돌리지 않는다.
import { host } from './fake-host.mjs';
import { evalPage, serveEval, serveVersion, settle } from './eval-page.mjs';

export const CASES_ROOT = 'eval-content';

const answer = (v, args) => (typeof v === 'function' ? v(args) : v);
const refused = () => host.toolError('refused');

/** quvi-data `/sql` 의 Eval Case 한 줄 — 시험이 고칠 칸만 준다. */
export function evalCase(id, displayNo, extra = {}) {
    return Object.assign({ id, displayNo, inputQuestion: 'question ' + displayNo, goldSql: 'SELECT ' + displayNo }, extra);
}

/** quvi-data 의 저장된 결과(EvalRunResultDto) 한 줄 — 목록 경로는 결과표를 싣지 않는다. */
export function savedResult(evalCaseId, runId, extra = {}) {
    return Object.assign({ id: evalCaseId * 100 + runId, evalCaseId, runId, bucket: 'PASS', overallPassed: true, nl2sqlTimeMs: 1200 }, extra);
}

/** 분류 하나 — groups: { groupKey: [evalCaseId…] }. */
export function classification(axis, groups) {
    const evalCaseIdToGroupKey = {};
    Object.entries(groups).forEach(([key, ids]) => ids.forEach(id => { evalCaseIdToGroupKey[id] = key; }));
    return { axis, versionId: 100, groups: Object.entries(groups).map(([groupKey, evalCaseIds]) => ({ groupKey, label: groupKey, testCount: evalCaseIds.length, evalCaseIds })), evalCaseIdToGroupKey };
}

/**
 * Eval Cases 화면을 `address` 에 세우고 연다. 도구마다 값(또는 인자를 받는 함수)을 준다 — `tests` 는 ReadEval view cases 의 Eval Case 들,
 * `latest` 는 view latestResults 의 결과들, `classify` 는 view classify 의 답, `settings` 는 ReadVersions area settings 의
 * version 값. 함수가 `host.pending()` 을 돌려주면 답하지 않는다. → { doc, alerts, confirms, EvalCases }
 */
export async function casesPage({ address = '/admin/eval/cases', roles, tests = [], latest = [], classify, history, refs,
                                 detail, runCases, runResults, settings, profiles, versionId = 100, writable = true, globalEvalSettings,
                                 markup, beforeOpen, version, semanticTables } = {}) {
    const page = await evalPage({ root: CASES_ROOT, address, roles, markup });
    serveVersion(version || {});
    host.evalViews = {};
    serveEval({
        cases: async args => {
            const list = await answer(tests, args);
            // 이미 도구의 모양(lists 의 배열)이면 그대로, Eval Case 들의 배열이면 lists 한 줄로 싼다.
            if (!Array.isArray(list) || (list.length && list.every(x => Array.isArray(x && x.tests)))) return list;
            return [{ universeId: 1, versionId, writable, globalEvalSettings, tests: list }];
        },
        latestResults: async args => answer(latest, args),
        classify: args => (classify === undefined ? refused() : answer(classify, args)),
        caseHistory: args => (history === undefined ? refused() : answer(history, args)),
        slReferences: args => (refs === undefined ? refused() : answer(refs, args)),
        result: args => (detail === undefined ? refused() : answer(detail, args)),
        runCases: args => (runCases === undefined ? refused() : answer(runCases, args)),
        runResults: args => (runResults === undefined ? refused() : answer(runResults, args)),
        reach: () => ({ matchedOn: [], evalCaseIds: [] }),
        evalProfiles: () => (profiles === undefined ? refused() : { success: true, data: { body: { value: { profiles } } } })
    });
    if (semanticTables) host.reads.ListSemanticTables = () => ({ tables: semanticTables });
    const readVersions = host.tools.ReadVersions;
    host.tools.ReadVersions = args => {
        if (args.area === 'settings') {
            return settings === undefined ? refused()
                : { success: true, data: { versionId, version: settings, productDefaults: {}, noLimitWhenBlank: [] } };
        }
        return readVersions(args);
    };
    if (beforeOpen) beforeOpen(page.doc);
    const { EvalCases } = await import('../admin/eval/eval-cases.js');
    EvalCases.mount();
    const opened = EvalCases.open();
    await settle();
    await opened;
    await settle();
    return { ...page, EvalCases };
}

/** 열린 Eval Cases 화면에서 `address` 로 다시 연다(화면이 다시 설 때처럼). */
export async function reopen(EvalCases, address) {
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', address);
    const opened = EvalCases.open();
    await settle();
    await opened;
    await settle();
}

export { settle };
