/**
 * Trace 화면의 읽기 — web_quvi QuviTraceApiClient·QuviChatDataApiClient 가 quvi-data REST 로 읽던 것을 같은 인자·같은 반환 모양으로. 길은
 * core/sl-api.js 와 같다: 호스트에 `tools/call` 을 보내고 `structuredContent` 를 풀며, 거절은 그 말을 단 Error 로 reject 한다.
 * 읽는 도구는 에이전트와 같은 operator tool 이다 — 목록은 ListWorkflows(Workflow 행·Session 쪽·Session 상세·대화 기록·요약 건수), 발화
 * 상세는 GetWorkflowTrace 의 view, Slow Log 는 GetLog 의 view slowEvents. 도구의 모양을 화면의 모양으로 맞추는 일은 여기서 한다.
 *
 * 계약: 범위(누구의 발화까지 보이는가)는 도구의 서버가 부른 사람으로 판정한다 — 여기서 거르지 않는다. 신고·대화 기록은 chat 이 꺼진
 * 배포에 없다 — 신고 표시는 행에 빠지고 대화 기록은 거절되며, 부르는 화면이 그 거절을 「없음」 으로 읽는다(web_quvi TraceService 가 chat
 * 꺼짐을 빈 목록으로 읽던 것).
 */
import { read, bodyOf } from './sl-api.js';

// 한 쪽의 행 수 상한 — 도구의 limit 상한이다. 화면 주소의 size 가 이보다 크면 이만큼으로 읽고, 쪽 수는 읽은 크기로 센다.
var MAX_PAGE_SIZE = 100;
// 질문 한 건을 자르지 않고 받는다(도구의 상한) — 목록 한 줄은 보낸 지시와 고른 요소를 가르는 표식까지 읽어야 친 말만 보인다.
var QUESTION_CHARS = 4000;
// 시작이 없는 조건(끝만 적은 [직접] 기간)은 도구가 하루 전부터로 읽는다 — 아주 이른 시각을 실어 도구의 가장 긴 창으로 읽게 한다.
var EARLIEST = '2000-01-01T00:00:00';
// Workflow 목록이 받는 상태 — 다른 축의 값이 주소에 남아 있으면(옛 링크) 그 조건은 없는 것이다. 도구는 모르는 상태를 거절한다.
var WORKFLOW_STATUSES = ['active', 'completed', 'error', 'waiting', 'canceled'];

// 빈 값은 싣지 않는다 — 빈 문자열로 실으면 quvi-data 가 "빈 문자열을 포함하는 것" 으로 거른다(web_quvi applyFilter).
function text(args, name, value) {
    if (value != null && String(value).trim() !== '') args[name] = value;
}

// 목록의 쪽 크기 — 주소의 size 를 도구의 상한 안으로.
function pageSize(size) {
    var n = Number(size);
    return n >= 1 ? Math.min(Math.floor(n), MAX_PAGE_SIZE) : 20;
}

/**
 * web_quvi applyFilter. `withWorkflowType` 은 발화 축에만 있는 절이다. universeId 는 싣지 않는다 — quvi-data 의 목록은 그 인자를 받지
 * 않는다(web_quvi 가 실어도 quvi-data 가 버렸다).
 */
function filterArgs(args, filter, withWorkflowType) {
    if (!filter) return args;
    text(args, 'userId', filter.userId);
    text(args, 'question', filter.question);
    if (filter.startFrom) args.startFrom = filter.startFrom;
    if (filter.startTo) args.startTo = filter.startTo;
    if (withWorkflowType) {
        var status = filter.status == null ? '' : String(filter.status).trim().toLowerCase();
        if (WORKFLOW_STATUSES.indexOf(status) >= 0) args.status = status;
        text(args, 'workflowType', filter.workflowType);
        if (filter.hasSignal) args.hasSignal = true;
        if (filter.exactUser && filter.userId != null && String(filter.userId).trim() !== '') args.exactUser = true;
        text(args, 'channel', filter.channel);
        text(args, 'group', filter.group);
    } else {
        // Session 의 상태는 Workflow 의 것과 다르다 — 모르는 값은 서버가 없는 조건으로 읽는다(옛 링크의 죽은 값이 목록을 비우지 않게).
        text(args, 'status', filter.status);
    }
    return args;
}

// 도구의 Workflow 행(발화 하나와 하위 발화) → 화면이 읽는 행. 하위 발화의 부모는 그 행이다.
function workflowRow(row, parentWorkflowId) {
    return {
        workflowId: row.workflowId,
        workflowType: row.workflowType == null ? null : row.workflowType,
        userId: row.userId == null ? null : row.userId,
        workflowStart: row.startedAt == null ? null : row.startedAt,
        workflowEnd: row.endedAt == null ? null : row.endedAt,
        workflowStatus: row.status == null ? null : row.status,
        inputQuestion: row.question == null ? null : row.question,
        signals: row.signals || [],
        failure: row.failure || null,
        parentWorkflowId: parentWorkflowId == null ? null : parentWorkflowId,
        children: (row.subRuns || []).map(function (child) { return workflowRow(child, row.workflowId); }),
        hasVoc: row.hasVoc === true
    };
}

// 결과·보고서를 한 view 가 싣는다 — 한 화면이 둘을 함께 부르므로 진행 중인 읽기를 나눠 쓴다.
var resultReads = {};
function resultView(workflowId) {
    if (!resultReads[workflowId]) {
        var done = function () { delete resultReads[workflowId]; };
        resultReads[workflowId] = bodyOf('GetWorkflowTrace', { workflowId: workflowId, view: 'result' });
        resultReads[workflowId].then(done, done);
    }
    return resultReads[workflowId];
}

export const TraceAPI = {
    // GET /trace/sessions → { content, page, size, totalElements, sort }. `filter.startFrom`·`startTo` 는 ISO 벽시계 글.
    sessions: function (filter, sort, page, size) {
        var args = filterArgs({ view: 'sessions', page: page, limit: pageSize(size) }, filter, false);
        text(args, 'sort', sort);
        return bodyOf('ListWorkflows', args);
    },
    /**
     * GET /trace/workflows → { content, page, size, totalElements, sort }. 행마다 `hasVoc`(신고가 달렸나)가 실린다.
     * Support Call 은 어느 목록 화면에도 서지 않는다 — 주소에 그 type 이 실려 와도 비운다(도구는 type 으로 그것을 연다).
     */
    workflows: function (filter, sort, page, size) {
        var limit = pageSize(size);
        if (filter && filter.workflowType === 'SUPPORT_CALL') {
            return Promise.resolve({ content: [], page: page, size: limit, totalElements: 0, sort: null });
        }
        var args = filterArgs({ page: page, limit: limit, questionChars: QUESTION_CHARS }, filter, true);
        if (!args.startFrom) args.startFrom = EARLIEST;
        text(args, 'sort', sort);
        return read('ListWorkflows', args).then(function (envelope) {
            var data = envelope && envelope.success ? envelope.data : null;
            if (!data) throw new Error('ListWorkflows returned no data');
            return {
                content: (data.workflows || []).map(function (row) { return workflowRow(row, null); }),
                page: data.page, size: data.limit, totalElements: data.totalElements,
                sort: data.sort == null ? null : data.sort,
                // 도구가 창을 90일로 당겼다 — 화면이 그 사실을 말한다.
                windowCut: data.windowCut != null
            };
        });
    },
    // GET /trace/summary → { since, from, turns, errors, signals }. since 가 없으면 quvi-data 의 기본 창이다.
    summary: function (since) {
        var args = { view: 'summary' };
        text(args, 'since', since);
        return bodyOf('ListWorkflows', args);
    },
    // GET /trace/sessions/{sessionId} → { session, workflows, vocWorkflowIds } — 신고가 달린 발화의 id 는 chat 이 꺼진 배포에 없다.
    sessionDetail: function (sessionId) {
        return bodyOf('ListWorkflows', { view: 'session', sessionId: sessionId }).then(function (body) {
            return { session: body.session, workflows: body.workflows || [], vocWorkflowIds: body.vocWorkflowIds || [] };
        });
    },
    // GET /chat/sessions/{sessionId}/messages → 배열 [{ messageId, role, createdAt, message, retractedAt }]
    sessionMessages: function (sessionId) {
        return bodyOf('ListWorkflows', { view: 'messages', sessionId: sessionId });
    },
    // GET /trace/error-spike → { errors, alerting, window, threshold }
    errorSpike: function () {
        return read('ListWorkflows', { view: 'errorSpike' }).then(function (envelope) {
            if (!envelope || !envelope.success || !envelope.data) throw new Error('ListWorkflows returned no data');
            return envelope.data;
        });
    },

    // ===== Statistics 탭·Slow Log =====

    /**
     * GET /analysis-evidence/overview → 그 몸 그대로. ListWorkflows 의 statistics 보기 — 몸이 길면 조각(bodyText)으로 와 이어
     * 읽는다. `filters` 는 web_quvi 가 싣던 이름 `{ from, to, userId, channel, type, excludeStarter }` 이고 빈 칸은 싣지 않는다.
     * universeId 는 받지 않는다 — 도구는 부른 사람이 선 Universe 를 센다.
     */
    statistics: function (filters) {
        var f = filters || {};
        var args = { view: 'statistics' };
        text(args, 'startFrom', f.from);
        text(args, 'startTo', f.to);
        text(args, 'userId', f.userId);
        text(args, 'channel', f.channel);
        text(args, 'type', f.type);
        if (f.excludeStarter === true || f.excludeStarter === 'true') args.excludeStarter = true;
        return bodyOf('ListWorkflows', args);
    },
    /**
     * GET /api/slow-log/recent?limit=&kind= → { events, sources }. `errors` 면 지연 신호 대신 ERROR 줄. System Admin 만 부른다. 도구는
     * 소스 하나씩 읽는다 — 기록된 소스마다 불러 시각 내림차순으로 합치고 `limit` 건에서 자른다(소스마다 `limit` 건씩 읽으므로 합친
     * 위 `limit` 건이 빠짐없이 든다). 시각이 없는 줄(형식이 어긋난 줄)은 맨 뒤다.
     */
    slowEvents: function (limit, errors) {
        function ask(source) {
            var args = { view: 'slowEvents', sourceName: source, limit: Number(limit) };
            if (errors) args.kind = 'ERROR';
            return bodyOf('GetLog', args);
        }
        // quvi 는 늘 있는 소스(자기 ring)다 — 그 응답이 기록된 소스의 이름과 줄 수를 말해 준다.
        return ask('quvi').then(function (first) {
            var others = (first.sources || []).map(function (s) { return s.name; }).filter(function (n) { return n !== 'quvi'; });
            return Promise.all(others.map(ask)).then(function (rest) {
                var events = first.events.concat.apply(first.events, rest.map(function (r) { return r.events; }));
                events.sort(function (a, b) {
                    if (a.time == null || b.time == null) return a.time == null ? (b.time == null ? 0 : 1) : -1;
                    return a.time < b.time ? 1 : a.time > b.time ? -1 : 0;
                });
                return { events: events.slice(0, Number(limit)), sources: first.sources };
            });
        });
    },

    // ── 발화 상세 ──

    // GET /trace/workflows/{workflowId} → WorkflowTraceWire 그대로. 하위 발화도 이것으로 읽는다 — web_quvi 가 후속 호출에 싣던
    // "연 발화" 표시(X-Quvi-Opened-Workflow)는 도구에 없다.
    workflow: function (workflowId) {
        return bodyOf('GetWorkflowTrace', { workflowId: workflowId, view: 'timeline' });
    },
    // GET …/{workflowId}/result → { finalAnswer, sqls } — 결과를 남기지 않은 turn 이면 null.
    workflowResult: function (workflowId) {
        return resultView(workflowId).then(function (body) { return body.result || null; });
    },
    // GET …/{workflowId}/report → { reportId, title, createdAt, updatedAt, madeHere, changedSinceSaved } — 없으면 null.
    workflowReport: function (workflowId) {
        return resultView(workflowId).then(function (body) { return body.report || null; });
    },
    // GET /chat/voc/workflows/{workflowId} → 그 발화에 달린 신고들. chat 이 꺼진 배포에는 도구가 거절한다.
    workflowVocs: function (workflowId) {
        return bodyOf('GetWorkflowTrace', { workflowId: workflowId, view: 'vocs' });
    },
    // GET …/{workflowId}/nodes/{nodeId}/state → 글 한 덩이(없으면 null).
    nodeState: function (workflowId, nodeId) {
        return bodyOf('GetWorkflowTrace', { workflowId: workflowId, view: 'state', nodeId: nodeId })
            .then(function (body) { return body.state; });
    },
    // GET …/{workflowId}/records/{field} → 글 한 덩이(없으면 null).
    record: function (workflowId, field) {
        return bodyOf('GetWorkflowTrace', { workflowId: workflowId, view: 'record', field: field })
            .then(function (body) { return body.record; });
    },
    // GET …/{workflowId}/generations/{generationId}?view= → { format, prompt, fields, output, failure }. fields 면 필드별 보기와 출력.
    generation: function (workflowId, generationId, fields) {
        var args = { workflowId: workflowId, view: 'llmCall', llmCalls: [generationId] };
        if (fields) args.byField = true;
        return bodyOf('GetWorkflowTrace', args);
    }
};
