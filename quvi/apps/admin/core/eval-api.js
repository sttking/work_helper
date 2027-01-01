/**
 * Eval 화면들의 읽기 — web_quvi 가 `/admin/eval/…` 로 부르던 것을 같은 모양으로. 길은
 * core/sl-api.js 와 같다: 호스트에 `tools/call` 을 보내고 `structuredContent` 를 풀며, 거절은 그 말을 단 Error 로 reject 한다.
 *
 * 계약: 읽기는 에이전트도 쓰는 `ReadEval` 의 화면 view 다 — 몸(body)이 quvi `/api/eval/**` 가 주던 DTO 그대로다. 인자 이름은
 * 그 query 그대로이고(Eval Run 을 고르는 `run`·`ofRun` 은 `runId`, Eval Case 번호 범위 `evalCaseIds` 는 `evalCaseRange`) 빈 값은 보내지
 * 않는다. Universe 는 보내지 않는다 — 도구는 부른 사람의 Universe 를 읽는다. 쓰기는 없다 — 채팅에서 에이전트가 operator tool 로 한다.
 *
 * Eval Case 쪽 읽기(목록·결과·분류·참조·닿는 범위)는 연결이 선 Version 의 것이다 — web_quvi 가 `versionId` 로 실은 active branch 가
 * 그 자리다. Eval Run 의 결과를 그 run 의 Version 에서 연 Eval Case 페이지만 목록·결과·분류·참조에 `versionId` 를 싣는다. 목록 도구는 거른
 * Eval Case 전부를 주고 page 로 자르는 것은 화면이 한다(web_quvi 의 EvalService 가 하던 것).
 *
 * 12000 자를 넘는 몸은 도구가 잘라 준다(bodyText·nextOffset). 첫 조각이 전체 길이를 알려 주므로 나머지는 한꺼번에 불러 잇는다.
 */
import { read, bodyOf } from './sl-api.js';

// 빈 값은 보내지 않는다 — web_quvi 가 주소에 빈 조건을 싣지 않는 것과 같다.
function present(params) {
    var args = {};
    Object.keys(params || {}).forEach(function (k) {
        var v = params[k];
        if (v !== '' && v != null) args[k] = v;
    });
    return args;
}

// ReadEval 의 view 하나 — `{ body, notes }`. notes 는 도구가 몸 곁에 싣는 말이다: 빼놓은 Held-out Eval Case 의 수(heldOutNotShown)와
// 번호를 가렸다는 표시(caseNumbersNotShown). 말할 것이 없으면 빈 객체다.
// 잘려 오면 첫 조각이 한 조각의 길이(nextOffset)와 전체 길이(totalChars)를 주므로 나머지 조각은 함께 부른다.
async function screenRead(view, args) {
    var call = Object.assign({ view: view }, args);
    var first = (await read('ReadEval', call)).data || {};
    var notes = {};
    ['heldOutNotShown', 'caseNumbersNotShown'].forEach(function (k) { if (first[k]) notes[k] = first[k]; });
    if (Object.prototype.hasOwnProperty.call(first, 'body')) return { body: first.body, notes: notes };
    if (typeof first.bodyText !== 'string') throw new Error('ReadEval ' + view + ' returned no body');
    var texts = [first.bodyText];
    if (first.nextOffset != null) {
        var offsets = [];
        for (var at = first.nextOffset; at < first.totalChars; at += first.nextOffset) offsets.push(at);
        var rest = await Promise.all(offsets.map(function (offset) {
            return read('ReadEval', Object.assign({}, call, { offset: offset })).then(function (out) {
                var data = out.data || {};
                if (typeof data.bodyText !== 'string') throw new Error('ReadEval ' + view + ' stopped at ' + offset);
                return data.bodyText;
            });
        }));
        texts = texts.concat(rest);
    }
    return { body: JSON.parse(texts.join('')), notes: notes };
}

// view 의 몸. 몸이 객체면 notes 를 그 칸으로 얹는다 — 화면이 무엇을 못 보였는지 말한다. 배열이면 얹을 자리가 없어 몸만 준다.
async function screenView(view, args) {
    var out = await screenRead(view, args);
    return out.body && typeof out.body === 'object' && !Array.isArray(out.body) ? Object.assign(out.body, out.notes) : out.body;
}

var casesInFlight = {};

export const EvalAPI = {
    // GET /run-list → { content, totalElements, totalPages, sort, triggeredByOptions }
    runPage: function (params) {
        return screenView('runPage', present(params));
    },
    // GET /runs/{id}/summary → 실행 조건(settingsSnapshot)·판정별 수
    runSummary: function (runId) {
        return screenView('runSummary', { runId: Number(runId) });
    },
    // GET /runs/{id}/cases → { baseRunId, baseVersionId, flipWindow, rows } — base(run)·baseVersion·viewVersionId 는 web_quvi 의 query 그대로
    runCases: function (runId, params) {
        return screenView('runCases', Object.assign(present(params), { runId: Number(runId) }));
    },
    // GET /runs/{id}/settings-diff → { status, diff, fromVersionId, toVersionId, baseRunId, runId, baseOrigin, runOrigin }
    settingsDiff: function (runId, params) {
        return screenView('runSettingsDiff', Object.assign(present(params), { runId: Number(runId) }));
    },
    // GET /runs/{id}/preset-verdict → { runId, runPreset, rows }
    presetVerdict: function (runId) {
        return screenView('presetVerdict', { runId: Number(runId) });
    },
    // GET /runs/{id}/results?after=&size= → { results, hasMore, lastResultId } — 고른 run 의 결과를 Eval Case 에 얹는다(주소의 run=)
    runResults: function (runId, params) {
        return screenView('runResults', Object.assign(present(params), { runId: Number(runId) }));
    },
    // GET /sql (+ 거르기 낱값) → 그 Version 의 Eval Case 전부와 versionId·writable·globalEvalSettings(뺀 것이 있으면 heldOutNotShown 도).
    // web_quvi 주소의 `ofRun` 은 서버가 `run` 과 같은 좁히기로 읽었다(CaseScope) — 도구는 `runId` 하나로 받는다. `changed` 는 참일 때만.
    evalCases: function (filter) {
        var f = filter || {};
        var args = present({ q: f.q, searchIn: f.searchIn, evalCaseRange: f.evalCaseIds, by: f.by, table: f.table, column: f.column,
            runId: f.run || f.ofRun, versionId: f.versionId == null ? null : Number(f.versionId) });
        if (f.group && f.group.length) args.group = f.group.slice();
        if (f.changed) args.changed = true;
        if (args.runId != null) args.runId = Number(args.runId);
        // 목록·navigator 색인·Eval Case 페이지가 같은 거르기를 거의 같이 묻는다(web_quvi 의 `/fragments/list`·`/case-index`) — 같은 인자의
        // 읽기가 도는 동안은 그 답을 같이 기다린다. 끝난 읽기는 남기지 않는다(다음 물음은 그때의 Eval Case 를 읽는다).
        var key = JSON.stringify(args);
        if (casesInFlight[key]) return casesInFlight[key];
        var pending = screenRead('cases', args).then(function (out) {
            return Object.assign((Array.isArray(out.body) && out.body[0]) || { tests: [] }, out.notes);
        });
        casesInFlight[key] = pending;
        var done = function () { if (casesInFlight[key] === pending) delete casesInFlight[key]; };
        pending.then(done, done);
        return pending;
    },
    // GET /sql/latest-results → 케이스마다 그 Version 의 최신 결과(없으면 갈라져 나온 Version 의 것, origin baseline). 결과표는 없다.
    latestResults: function (versionId) {
        return screenView('latestResults', present({ versionId: versionId == null ? null : Number(versionId) })).then(function (data) {
            return Array.isArray(data) ? data : [];
        });
    },
    // GET /sql/results/{id} → 결과 하나 전부(결과표 포함)
    resultDetail: function (resultId) {
        return screenView('result', { resultId: Number(resultId) });
    },
    // GET /sql/eval-cases/{id}/history?limit= → run 마다의 판정
    caseHistory: function (evalCaseId, limit) {
        return screenView('caseHistory', present({ evalCaseId: Number(evalCaseId), limit: limit })).then(function (data) {
            return Array.isArray(data) ? data : [];
        });
    },
    // POST /sql/classify → { axis, versionId, groups, evalCaseIdToGroupKey }
    classify: function (axis, versionId) {
        return screenView('classify', present({ axis: axis, versionId: versionId == null ? null : Number(versionId) }));
    },
    // POST /sql/sl-references → { versionId, references: { id → refs }, drafts }
    slReferences: function (evalCaseIds, predSqls, versionId) {
        var args = { evalCaseIds: (evalCaseIds || []).map(Number) };
        if (predSqls && Object.keys(predSqls).length) args.predSqls = predSqls;
        if (versionId != null) args.versionId = Number(versionId);
        return screenView('slReferences', args);
    },
    // GET /reach/branch-change → { matchedOn, evalCaseIds }
    branchChangeReach: function () {
        return screenView('reach', {});
    },
    // GET /reach/column → { matchedOn, evalCaseIds }
    columnReach: function (table, column) {
        return screenView('reach', { table: table, column: column });
    },
    // GET /api/eval/profiles → [{ name, attributes }]. operator tool ReadEval 이 설정 영역(area evalProfiles)으로 읽는다 — 값은
    // body.value.profiles 다.
    evalProfiles: function () {
        return bodyOf('ReadEval', { area: 'evalProfiles' }).then(function (body) {
            var value = body && body.value;
            if (!value || !Array.isArray(value.profiles)) throw new Error('ReadEval evalProfiles returned no profiles');
            return value.profiles;
        });
    },
    // GET /api/admin/settings?versionId= 의 Version 쪽 값 — operator tool ReadVersions 가 설정 영역(area settings)으로 읽는다:
    // { versionId, version: { effortPresetEnabled, evalGlobal…, … }, productDefaults, noLimitWhenBlank }
    versionSettings: function () {
        return read('ReadVersions', { area: 'settings' }).then(function (envelope) {
            var data = envelope && envelope.data;
            if (!data || !data.version) throw new Error('ReadVersions settings returned no version values');
            return data;
        });
    }
};
