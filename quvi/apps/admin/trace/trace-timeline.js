/**
 * 발화 상세의 모양 짓기 — web_quvi 가 서버에서 하던 dto/trace 의 WorkflowTraceDto·WorkflowProfileDto·TraceResultDto·TraceTimeline 을
 * 같은 규칙·같은 표기로. 판독(시도의 주인 node·받은 표·버린 호출·실패 지점)은 quvi-data 가 정해 보내고 여기서는 시간축에 놓기만
 * 한다 — 기록을 다시 해석하지 않는다.
 *
 * 계약: 시각은 quvi-data 가 보낸 zone 없는 ISO 벽시계 글이고, 막대 위치는 모두 그 턴의 경과 시간에 대한 비율이다. 병렬로 돈 node 는
 * 막대가 겹친다 — 겹침이 곧 병렬이라는 사실이라 펴서 늘어놓지 않는다. turn 뒤 node(턴이 답한 뒤 그 턴을 읽은 호출)는 시간축·경과·
 * 토큰 합계에 들어가지 않는다.
 */
import { TraceQuestion, TraceFailure, formatDuration, millisBetween } from './trace-dto.js';

var TICK_STEPS = [100, 200, 500, 1000, 2000, 5000, 10000, 20000, 30000, 60000, 120000, 300000, 600000];
var MAX_TICKS = 6;

export var Kind = { NODE: 'NODE', RECORD: 'RECORD', LLM: 'LLM', SQL: 'SQL' };

// 없는 key 는 표기가 없는 것이다 — I18n.t 는 없는 key 에 key 를 돌려준다.
function label(key) {
    var text = I18n.has(key) ? I18n.t(key) : '';
    return text.trim() === '' ? null : text;
}

function count(n) {
    return Number(n || 0).toLocaleString('en-US');
}

function blank(s) {
    return s == null || String(s).trim() === '';
}

// Jackson 의 asLong(0)·asInt(0) — 수가 아니면 0.
function num(v) {
    var n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() !== '' ? Number(v) : NaN;
    return isFinite(n) ? Math.trunc(n) : 0;
}

function isNumber(v) {
    return typeof v === 'number' && isFinite(v);
}

function parseJson(text) {
    try {
        return JSON.parse(text);
    } catch (e) {
        return undefined;
    }
}

function isObject(v) {
    return v !== null && typeof v === 'object' && !Array.isArray(v);
}

// ===== WorkflowProfileDto — quvi-data 가 Workflow 끝에 굳혀 둔 구간별 소요시간 =====

// quvi-data 의 StageTiming 이름 → 화면 표기(web.trace.stage.*). 모르는 이름은 원문 그대로 보인다(계측이 늘어도 안 깨짐).
var STAGES = ['promptBuild', 'sqlAnalyze', 'resultPostprocess', 'resultPersist'];

function bucket(node) {
    var b = isObject(node) ? node : {};
    var total = num(b.total_time_ms);
    var avg = num(b.avg_time_ms);
    return { calls: num(b.calls), totalTimeMs: total, avgTimeMs: avg, totalText: formatDuration(total), avgText: formatDuration(avg) };
}

function stage(node) {
    var b = isObject(node) ? node : {};
    var name = b.name == null ? '' : String(b.name);
    return {
        label: STAGES.indexOf(name) >= 0 ? I18n.t('web.trace.stage.' + name) : name,
        calls: num(b.calls),
        totalText: formatDuration(num(b.total_time_ms)),
        avgText: formatDuration(num(b.avg_time_ms))
    };
}

// 시도가 끝난 시각 — node 시각과 같은 시계다. 도입 전 기록이거나 읽을 수 없으면 null.
function localDateTime(text) {
    if (blank(text)) return null;
    return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?$/.test(String(text)) ? String(text) : null;
}

function attempt(index, a) {
    var o = isObject(a) ? a : {};
    var exec = isNumber(o.execTimeMs) ? Math.trunc(o.execTimeMs) : null;
    var error = o.errorMessage == null ? null : String(o.errorMessage);
    return {
        index: index,
        sql: o.sql == null ? null : String(o.sql),
        execTimeMs: exec,
        execTimeText: exec != null ? formatDuration(exec) : null,
        rowCount: isNumber(o.rowCount) ? Math.trunc(o.rowCount) : null,
        errorMessage: error,
        endedAt: localDateTime(o.endedAt),
        success: error == null || error.trim() === ''
    };
}

function parseAttempts(json) {
    if (blank(json)) return [];
    var list = parseJson(json);
    // 깨진 기록은 시도 없이 — web_quvi 는 운영 log 에 남기고 빈 목록이었다.
    if (!Array.isArray(list)) return [];
    return list.map(function (a, i) { return attempt(i + 1, a); });
}

/** profile 이 없거나 깨졌으면 null — 화면은 요약 블록을 통째로 감춘다(기록 없는 과거 발화와 같다). */
export function parseProfile(profileJson, sqlAttemptsJson) {
    if (blank(profileJson)) return null;
    var root = parseJson(profileJson);
    if (root === undefined) return null;
    var r = isObject(root) ? root : {};
    var wallClockMs = isNumber(r.wall_clock_ms) ? Math.trunc(r.wall_clock_ms) : null;
    var nodesTotalMs = num(r.nodes_total_ms);
    // 앱 내부는 한 번씩만 센 기록일 때만 — node 시간을 그냥 더하던 때의 기록은 경과 시간을 넘기도 해 믿을 수 없다.
    var appMs = r.app_ms_counted_once === true ? num(r.app_ms) : null;
    var appBreakdown = Array.isArray(r.app_breakdown) ? r.app_breakdown.map(stage) : [];
    return {
        wallClockMs: wallClockMs,
        nodesTotalMs: nodesTotalMs,
        llm: bucket(r.llm),
        sqlExec: bucket(r.sql_exec),
        appMs: appMs,
        appBreakdown: appBreakdown,
        sqlAttempts: parseAttempts(sqlAttemptsJson),
        // 크게 뜨는 단 하나의 숫자는 실제 경과 시간이다 — node 합은 후처리 node 가 병렬로 돌아 경과 시간을 넘는다. 아직 안 끝나
        // wall clock 이 없을 때만 합으로 내려간다.
        totalText: formatDuration(wallClockMs != null ? wallClockMs : nodesTotalMs),
        appText: appMs != null ? formatDuration(appMs) : null,
        hasDetail: appBreakdown.length > 0
    };
}

// ===== WorkflowTraceDto — quvi-data 의 판독에 화면용 값(토큰 표기)만 얹는다 =====

function generation(g) {
    var raw = g.tokenUsage;
    var usage = blank(raw) ? null : parseJson(raw);
    if (!isObject(usage)) usage = null;
    var display = null;
    if (usage) {
        display = I18n.t('web.trace.tokens', count(num(usage.inputTokens)), count(num(usage.outputTokens)));
    } else if (!blank(raw)) {
        // 토큰 수로 읽히지 않는 기록은 0 으로 꾸미지 않고 적힌 그대로 — 수치 칸도 비어 있다.
        display = raw;
    }
    return {
        id: g.id,
        model: g.model == null ? null : g.model,
        tokenUsage: raw == null ? null : raw,
        tokenDisplay: display,
        inputTokens: usage ? num(usage.inputTokens) : null,
        outputTokens: usage ? num(usage.outputTokens) : null,
        generationStart: g.generationStart == null ? null : g.generationStart,
        generationEnd: g.generationEnd == null ? null : g.generationEnd,
        hasPrompt: !!g.hasPrompt,
        hasOutput: !!g.hasOutput,
        failureCategory: g.failureCategory == null ? null : g.failureCategory
    };
}

function node(n) {
    return {
        nodeId: n.nodeId,
        nodeName: n.nodeName == null ? null : n.nodeName,
        nodeStatus: n.nodeStatus == null ? null : n.nodeStatus,
        nodeStart: n.nodeStart == null ? null : n.nodeStart,
        nodeEnd: n.nodeEnd == null ? null : n.nodeEnd,
        hasState: !!n.hasState,
        afterTurn: !!n.afterTurn,
        generations: (n.generations || []).map(generation)
    };
}

function reading(r) {
    if (!r) return null;
    return {
        discardedCallIds: r.discardedCallIds || [],
        attempts: r.attempts || [],
        failedAt: r.failedAt || null,
        subRunOwners: r.subRunOwners || {},
        answerItem: r.answerItem == null ? null : r.answerItem
    };
}

// 「node: 생각 수준」 을 잇는 한 줄. 기록이 없으면 null.
function nodeEffortsText(efforts) {
    if (!efforts || efforts.length === 0) return null;
    var modelDefault = I18n.t('web.trace.nodeEffort.modelDefault');
    return efforts.map(function (e) {
        var effort = blank(e.effort) ? modelDefault : e.effort;
        return e.byPreset ? e.node + ': ' + effort : I18n.t('web.trace.nodeEffort.own', e.node, effort);
    }).join(' · ');
}

/** GetWorkflowTrace timeline view 의 결과 → 상세 화면이 그리는 발화 하나. */
export function workflowOf(wire) {
    var efforts = wire.nodeEfforts == null ? null : wire.nodeEfforts;
    return {
        workflowId: wire.workflowId,
        inputQuestion: wire.inputQuestion == null ? null : wire.inputQuestion,
        question: TraceQuestion.parse(wire.inputQuestion == null ? null : wire.inputQuestion),
        workflowStart: wire.workflowStart == null ? null : wire.workflowStart,
        workflowEnd: wire.workflowEnd == null ? null : wire.workflowEnd,
        workflowStatus: wire.workflowStatus == null ? null : wire.workflowStatus,
        workflowType: wire.workflowType == null ? null : wire.workflowType,
        effortPreset: wire.effortPreset == null ? null : wire.effortPreset,
        clientIp: wire.clientIp == null ? null : wire.clientIp,
        channel: wire.channel == null ? null : wire.channel,
        nodeSkips: wire.nodeSkips == null ? null : wire.nodeSkips,
        records: wire.records || [],
        nodeEfforts: efforts,
        nodeEffortsText: nodeEffortsText(efforts),
        // 단계를 고르고도 아무 node 의 생각 수준도 바뀌지 않은 turn — 모든 node 가 자기 effort 로 돌았다.
        effortPresetChangedNoNode: efforts != null && !efforts.some(function (e) { return e.byPreset; }),
        profile: parseProfile(wire.profile, wire.sqlAttempts),
        nodes: (wire.nodes || []).map(node),
        reading: reading(wire.reading),
        failure: wire.failure || null,
        parentWorkflowId: wire.parent ? wire.parent.workflowId : null,
        children: wire.children || [],
        supportOf: wire.supportOf || null,
        aboutCalls: (wire.supportCalls || []).map(function (c) {
            return { workflowId: c.workflowId, nodeName: c.nodeName == null ? null : c.nodeName,
                workflowStatus: c.workflowStatus == null ? null : c.workflowStatus, workflowStart: c.workflowStart == null ? null : c.workflowStart };
        })
    };
}

// ===== TraceResultDto — 그 발화가 실제로 내놓은 것 =====

// 채팅의 항목 실패 칩과 같은 갈래 — 두 화면이 같은 실패를 같은 말로 부른다. code 이름은 칩에 서지 않고, 여기 없는 code 는 '실패'.
var FAILURE_KINDS = {
    guard_rule_refused: 'guardRule',
    predicted_timeout: 'queryGuard',
    unknown_table: 'outsideSemanticLayer',
    unknown_column: 'outsideSemanticLayer',
    access_rejected: 'accessRule',
    access_column_denied: 'accessRule',
    statement_refused: 'statementRule',
    SQL_EXECUTION_ERROR: 'dbError'
};

/** 실패 code 의 칩 갈래(trace.detail.sql.failure.*). */
export function failureKind(code) {
    return code == null ? 'other' : Object.prototype.hasOwnProperty.call(FAILURE_KINDS, code) ? FAILURE_KINDS[code] : 'other';
}

/** 라벨 단계가 못 돈 컬럼은 원래 이름으로 선다 — 빈 머리글을 만들지 않는다. */
export function columnDisplay(c) {
    return blank(c.label) ? c.name : c.label;
}

/**
 * 결과 항목 하나. 계약: `rowCount` 는 저장된 행이 없는 항목(실패·실행 안 한 문장)에서 null 이고, `rows` 는 미리보기라 길이가
 * 다르다 — "N rows" 가 세는 것은 언제나 rowCount 다. `index` 는 시도 번호다(목록 위치가 아니다).
 */
function resultItem(i) {
    var rows = i.rows || [];
    var rowCount = i.rowCount == null ? null : i.rowCount;
    return {
        index: i.index,
        sql: i.sql == null ? null : i.sql,
        documentIndex: !!i.documentIndex,
        loadName: i.loadName == null ? null : i.loadName,
        error: i.error || null,
        rowCount: rowCount,
        columns: i.columns || [],
        rows: rows,
        failed: i.error != null,
        // 실행은 됐는데 빈 표 — 사용자가 "데이터가 없습니다" 를 받은 자리다.
        emptyResult: rowCount != null && rowCount === 0,
        truncated: rowCount != null && rowCount > rows.length
    };
}

/** GetWorkflowTrace result view 의 result(없으면 null) → `{ finalAnswer, sqls, hasAnswer }`. */
export function resultOf(raw) {
    if (!raw) return null;
    return {
        finalAnswer: raw.finalAnswer == null ? null : raw.finalAnswer,
        sqls: (raw.sqls || []).map(resultItem),
        hasAnswer: !blank(raw.finalAnswer)
    };
}

// ===== TraceTimeline =====

function ms(from, to) {
    return millisBetween(from, to);
}

function minTime(a, b) {
    return a == null ? b : b == null || ms(a, b) >= 0 ? a : b;
}

function maxTime(a, b) {
    return a == null ? b : b == null || ms(b, a) >= 0 ? a : b;
}

function pct(v, total) {
    return (v * 100 / total).toFixed(3) + '%';
}

function makeAxis(origin, total, turnEnd) {
    return {
        origin: origin,
        total: total,
        offset: function (t) {
            return origin == null ? 0 : Math.max(0, Math.min(total, ms(origin, t)));
        },
        // 턴 종료로부터 얼마 뒤에 시작했는가. 턴이 안 끝났거나 턴 종료보다 먼저 시작했으면 null.
        afterTurnOffset: function (start) {
            return turnEnd == null || start == null || ms(turnEnd, start) < 0 ? null : ms(turnEnd, start);
        }
    };
}

/** 시간축의 한 줄 — node 하나(회차 하나), 그 아래 LLM 호출·SQL 시도, 또는 turn 의 기록. */
export class Row {
    constructor(f, axis) {
        this.id = f.id;
        this.kind = f.kind;
        /** node 이름. 호출·시도는 null(순번으로 부른다). */
        this.name = f.name == null ? null : f.name;
        this.index = f.index;
        this.status = f.status;
        /** 턴 시작부터의 시작 위치·길이. 시간축에 놓을 수 없으면 null. turn 뒤 줄은 턴 종료로부터의 오프셋이다. */
        this.startMs = f.startMs == null ? null : f.startMs;
        this.durationMs = f.durationMs == null ? null : f.durationMs;
        this.inputTokens = f.inputTokens == null ? null : f.inputTokens;
        this.outputTokens = f.outputTokens == null ? null : f.outputTokens;
        this.node = f.node || null;
        this.generation = f.generation || null;
        this.attempt = f.attempt || null;
        this.afterTurn = !!f.afterTurn;
        // node 의 LLM 호출·SQL 시도는 줄로 세우지 않는다 — node 막대 위 구간과 node 판의 탭으로 보인다.
        this.calls = [];
        this.attempts = [];
        /** 이 SQL 시도를 품은 node. 시간축에 못 놓은 시도면 null — 그때는 시도가 제 줄을 갖는다. */
        this.owner = null;
        this.record = null;
        /** 같은 node 안에서 응답 오류로 버리고 다시 부른 LLM 호출. */
        this.discarded = false;
        /** 오류로 끝난 node 의 마지막 LLM 호출. */
        this.endedInError = false;
        /** 이 시도가 사용자에게 내놓은 표 — SQL 시도 행에만, 판독이 짚은 결과 항목. */
        this.result = null;
        /** 그 표가 답의 표인지 중간 조회 n 인지 — 이름을 붙일 수 없으면 null. */
        this.receivedLabel = null;
        this.total = axis ? axis.total : 1;
    }

    get failed() { return this.status === 'err'; }

    /** node 이름 옆의 한 줄 설명(trace.node.<이름>). 기록된 이름에 변형이 붙어 오기도 해(`sqlAgent - DirectAnswer`) 앞 토막으로 찾는다. */
    get description() {
        if (!this.node || this.name == null) return null;
        return label('trace.node.' + this.name.split(' - ')[0].trim());
    }

    get placed() { return !this.afterTurn && this.startMs != null && this.durationMs != null; }

    /** turn 이 끝난 뒤 한 번에 쓴 검색 기록 — 검색이 돈 시각·소요가 남지 않는다. */
    get retrievalRecord() { return !!this.record && this.record.kind === 'RETRIEVAL'; }

    /** 실행 왕복 전에 걸러진 SQL 시도(compile·dry-run·게이트 차단·소스 분기 거부). */
    get notRun() { return !!this.attempt && this.attempt.execTimeMs == null; }

    get left() { return pct(this.startMs == null ? 0 : this.startMs, this.total); }

    // 0ms 막대도 자리는 보여야 한다 — 실패 표시가 거기 앉는다.
    get width() {
        return Math.max(this.durationMs == null ? 0 : this.durationMs * 100 / this.total, 0.25).toFixed(3) + '%';
    }

    get startText() { return this.startMs == null ? null : '+' + formatDuration(this.startMs); }

    get durationText() { return this.durationMs == null ? null : formatDuration(this.durationMs); }

    /** 이 행(단계면 그 아래 LLM 호출 합)의 토큰 수. 없으면 null. */
    get tokensText() {
        var sum = 0;
        var any = false;
        (this.kind === Kind.LLM ? [this] : this.calls).forEach(function (r) {
            if (r.inputTokens != null || r.outputTokens != null) {
                any = true;
                sum += (r.inputTokens || 0) + (r.outputTokens || 0);
            }
        });
        return any ? count(sum) : null;
    }

    get retryCount() { return Math.max(0, this.calls.length - 1); }

    get allCallsFailed() { return this.calls.length > 1 && this.lastCall.endedInError; }

    get failedCall() { return this.discarded || this.endedInError; }

    /** 실패한 LLM 호출이 무엇으로 끝났는지의 표기. 분류가 기록되지 않은 호출은 null. */
    outcomeLabel() { return this.generation ? TraceFailure.labelOf(this.generation.failureCategory) : null; }

    get anyCallOutcome() { return this.calls.some(function (c) { return c.generation.failureCategory != null; }); }

    /** 모든 LLM 호출이 같은 분류로 끝났으면 그 표기. 하나라도 분류가 없거나 서로 다르면 null. */
    sharedOutcomeLabel() {
        var categories = [];
        this.calls.forEach(function (c) {
            if (categories.indexOf(c.generation.failureCategory) < 0) categories.push(c.generation.failureCategory);
        });
        return categories.length === 1 ? TraceFailure.labelOf(categories[0]) : null;
    }

    get lastCall() { return this.calls.length === 0 ? null : this.calls[this.calls.length - 1]; }

    get anyPrompt() { return this.calls.some(function (c) { return c.generation.hasPrompt; }); }

    get anyOutput() { return this.calls.some(function (c) { return c.generation.hasOutput; }); }

    get failedAttemptCount() { return this.attempts.filter(function (a) { return a.failed; }).length; }

    get received() { return this.result != null || this.attempts.some(function (a) { return a.result != null; }); }

    /** 이 행을 고를 때 처음 열리는 판 탭. 보일 본문이 하나도 없으면 null. */
    get firstTab() {
        if (this.record) return 'record';
        if (!this.node) return this.attempt ? 'sql' : null;
        // 판을 여는 사람이 먼저 찾는 것은 그 단계가 낸 것이다 — Node 상태는 다음 node 로 넘긴 값 전부라 개발자가 아니면 거의
        // 읽지 않으므로 맨 끝이다.
        if (this.anyOutput) return 'output';
        if (this.anyPrompt) return 'prompt';
        if (this.attempts.length) return 'sql';
        return this.node.hasState ? 'state' : null;
    }

    /** 이 행으로 가는 손잡이가 고를 줄 — SQL 시도면 그 시도를 품은 node 다. */
    get jumpId() { return this.owner ? this.owner.id : this.id; }
}

function nodeRowOnly(id, index, n, axis) {
    var start;
    var dur;
    if (n.afterTurn) {
        // 턴 종료보다 먼저 시작한 호출은 오프셋이 없다 — 아직 안 끝난 것은 길이가 없다.
        start = axis.afterTurnOffset(n.nodeStart);
        dur = n.nodeStart == null || n.nodeEnd == null ? null : ms(n.nodeStart, n.nodeEnd);
    } else {
        start = n.nodeStart == null ? null : axis.offset(n.nodeStart);
        // 아직 안 끝난 node 는 턴 끝까지 걸친다.
        dur = start == null ? null : (n.nodeEnd == null ? axis.total : axis.offset(n.nodeEnd)) - start;
    }
    var status = n.nodeStatus === 'completed' ? 'ok' : n.nodeStatus === 'error' ? 'err' : 'neutral';
    return new Row({ id: id, kind: Kind.NODE, name: n.nodeName, index: index, status: status, startMs: start, durationMs: dur,
        node: n, afterTurn: n.afterTurn }, axis);
}

function generationRow(id, index, g, axis, afterTurn) {
    var start = afterTurn || g.generationStart == null ? null : axis.offset(g.generationStart);
    var dur = afterTurn
        ? (g.generationStart == null || g.generationEnd == null ? null : ms(g.generationStart, g.generationEnd))
        : start == null || g.generationEnd == null ? null : axis.offset(g.generationEnd) - start;
    return new Row({ id: id, kind: Kind.LLM, index: index, status: 'ok', startMs: start, durationMs: dur,
        inputTokens: g.inputTokens, outputTokens: g.outputTokens, generation: g, afterTurn: afterTurn }, axis);
}

/**
 * placed 가 false 면 시간축에 놓지 않는다(끝난 시각이 기록되기 전의 시도). 그래도 실행 시간은 보인다 — 위치만 모를 뿐 길이는
 * 기록에 있다.
 */
function attemptRow(id, index, a, axis, placed) {
    var start = null;
    var dur = placed ? null : a.execTimeMs;
    if (placed) {
        var endAt = axis.offset(a.endedAt);
        start = Math.max(0, endAt - (a.execTimeMs == null ? 0 : a.execTimeMs));
        dur = endAt - start;
    }
    return new Row({ id: id, kind: Kind.SQL, index: index, status: a.success ? 'ok' : 'err', startMs: start, durationMs: dur,
        attempt: a }, axis);
}

function recordRow(id, index, record) {
    var row = new Row({ id: id, kind: Kind.RECORD, name: label('trace.record.' + record.kind) || record.kind, index: index,
        status: 'neutral' }, null);
    row.record = record;
    return row;
}

// 번호는 시작 순으로 매긴다 — 기록이 오는 순서대로 매기면 시작 순으로 선 시도 칩이 1·3·2 로 읽힌다.
function byStart(generations) {
    return generations.map(function (g, i) { return { g: g, i: i }; }).sort(function (a, b) {
        var x = a.g.generationStart;
        var y = b.g.generationStart;
        if (x == null || y == null) return x == null && y == null ? a.i - b.i : x == null ? 1 : -1;
        var d = ms(y, x);
        return d !== 0 ? d : a.i - b.i;
    }).map(function (e) { return e.g; });
}

function nodeRow(id, index, n, axis) {
    var row = nodeRowOnly(id, index, n, axis);
    byStart(n.generations).forEach(function (g, i) {
        row.calls.push(generationRow(id + '-g' + (i + 1), i + 1, g, axis, n.afterTurn));
    });
    return row;
}

// node 종류 이름(SQL_AGENT)을 Trace 가 쓰는 node 이름(sqlAgent)으로.
function camel(type) {
    return String(type).toLowerCase().replace(/_(.)/g, function (m, c) { return c.toUpperCase(); }).replace(/_/g, '');
}

function tickList(total) {
    var step = TICK_STEPS[TICK_STEPS.length - 1];
    for (var i = 0; i < TICK_STEPS.length; i++) {
        if (Math.floor(total / TICK_STEPS[i]) <= MAX_TICKS) {
            step = TICK_STEPS[i];
            break;
        }
    }
    var out = [];
    for (var v = 0; v <= total; v += step) out.push({ left: pct(v, total), label: v === 0 ? '0' : formatDuration(v) });
    return out;
}

export class TraceTimeline {
    /**
     * @param workflow workflowOf(…) 의 발화
     * @param result resultOf(…) — null 이면(결과를 안 남긴 turn·못 읽은 경우) 어느 행에도 표가 붙지 않는다
     */
    constructor(workflow, result) {
        var nodes = workflow.nodes || [];
        var attempts = workflow.profile ? workflow.profile.sqlAttempts : [];
        var read = workflow.reading || { discardedCallIds: [], attempts: [], failedAt: null, subRunOwners: {}, answerItem: null };

        var origin = workflow.workflowStart;
        var end = workflow.workflowEnd;
        nodes.forEach(function (n) {
            if (n.afterTurn) return;
            origin = minTime(origin, n.nodeStart);
            end = maxTime(end, n.nodeEnd);
            n.generations.forEach(function (g) { end = maxTime(end, g.generationEnd); });
        });
        attempts.forEach(function (a) { end = maxTime(end, a.endedAt); });
        var total = origin != null && end != null ? Math.max(1, ms(origin, end)) : 1;
        this.axis = makeAxis(origin, total, workflow.workflowEnd);
        this.totalMs = total;
        this.ticks = tickList(total);
        this.subRunOwners = read.subRunOwners;
        this.subRuns = [];

        // 조립됐지만 돌지 않은 node 와 그 사유, 기록 순. 표기가 없는 사유는 code 그대로 — 비워 두면 사유가 없는 것으로 읽힌다.
        var skips = workflow.nodeSkips;
        this.skips = skips ? Object.keys(skips).map(function (type) {
            return { node: camel(type), reason: label('trace.run.skip.' + skips[type]) || skips[type] };
        }) : [];

        var axis = this.axis;
        var nodeRows = nodes.map(function (n, i) { return nodeRow('n' + i, i, n, axis); });
        var nodeRowById = {};
        nodeRows.forEach(function (r) { nodeRowById[r.node.nodeId] = r; });

        // 시도의 주인 node 는 판독이 정한다 — 끝난 시각이 없는 옛 시도는 시간축 밖에 제 줄로 남는다.
        var readingOf = {};
        read.attempts.forEach(function (a) { readingOf[a.index] = a; });
        var unplaced = [];
        var byIndex = {};
        attempts.forEach(function (a, i) {
            var index = i + 1;
            var r = readingOf[index];
            var parent = a.endedAt == null || !r ? null : nodeRowById[r.nodeId] || null;
            var row = attemptRow((parent ? parent.id : 'sql') + '-s' + index, index, a, axis, parent != null);
            if (parent) {
                parent.attempts.push(row);
                row.owner = parent;
            } else {
                unplaced.push(row);
            }
            byIndex[index] = row;
        });
        nodeRows.forEach(function (r) {
            r.attempts = r.attempts.map(function (c, i) { return { c: c, i: i }; }).sort(function (a, b) {
                var x = a.c.startMs == null ? Infinity : a.c.startMs;
                var y = b.c.startMs == null ? Infinity : b.c.startMs;
                return x !== y ? (x < y ? -1 : 1) : a.i - b.i;
            }).map(function (e) { return e.c; });
        });

        nodeRows.forEach(function (r) {
            r.calls.forEach(function (call) { call.discarded = read.discardedCallIds.indexOf(call.generation.id) >= 0; });
            // 버린 시도 뒤의 마지막 호출도 node 를 오류로 끝냈으면 같은 실패다 — 꼬리표 없이 두면 성공한 시도로 읽힌다.
            if (r.failed && r.calls.length) r.lastCall.endedInError = true;
        });

        this.rows = nodeRows;
        this.unplacedAttempts = unplaced;
        // 실행 단계가 아닌 그 turn 의 조립·검색·끝 체크포인트 — 기록 시각 순, 기본으로 숨긴다. 막대가 없다: 그 시각은 기록을 쓴 때다.
        this.records = (workflow.records || []).map(function (rec, i) { return recordRow('r' + i, i, rec); });

        // 사용자가 받은 표는 판독이 짚은 시도 행에 붙고, 못 붙은 항목은 버리지 않고 따로 남는다.
        var ownerOfItem = {};
        read.attempts.forEach(function (a) {
            if (a.receivedItem != null && byIndex[a.index]) ownerOfItem[a.receivedItem] = byIndex[a.index];
        });
        var items = result ? result.sqls : [];
        var labels = receivedLabels(items, read.answerItem);
        this.receivedRows = [];
        this.looseResults = [];
        items.forEach(function (item) {
            var owner = ownerOfItem[item.index];
            if (!owner) {
                this.looseResults.push(item);
            } else {
                owner.result = item;
                owner.receivedLabel = Object.prototype.hasOwnProperty.call(labels, item.index) ? labels[item.index] : null;
                this.receivedRows.push(owner);
            }
        }, this);

        var input = 0;
        var output = 0;
        var models = [];
        nodeRows.filter(function (r) { return !r.afterTurn; }).forEach(function (r) {
            r.calls.forEach(function (c) {
                input += c.inputTokens || 0;
                output += c.outputTokens || 0;
                if (c.generation.model != null && models.indexOf(c.generation.model) < 0) models.push(c.generation.model);
            });
        });
        this.inputTokens = input;
        this.outputTokens = output;
        this.models = models;

        this.failureParent = read.failedAt ? nodeRowById[read.failedAt.nodeId] || null : null;
        this.failure = !this.failureParent || read.failedAt.attemptIndex == null ? null : byIndex[read.failedAt.attemptIndex] || null;
        var selected = pickSelected(this.failureParent, nodeRows, unplaced);
        this.selectedId = selected ? selected.id : null;
    }

    get stepCount() { return this.rows.length; }

    get inputTokensText() { return count(this.inputTokens); }

    get outputTokensText() { return count(this.outputTokens); }

    get hasTokens() { return this.inputTokens + this.outputTokens > 0; }

    /** 턴의 단계 — 시간축에 막대로 서는 행. */
    get turnRows() { return this.rows.filter(function (r) { return !r.afterTurn; }); }

    /** turn 뒤 node — 종료 선 아래에 막대 없이 서는 행. */
    get afterTurnRows() { return this.rows.filter(function (r) { return r.afterTurn; }); }

    get allRows() { return this.rows.concat(this.unplacedAttempts, this.records); }

    /**
     * 하위 발화의 node 를 이 턴의 시간축에 얹는다 — 두 턴의 시각은 모두 절대 시각이라 같은 축에 그대로 놓인다. 어느 node 아래에
     * 붙는지는 quvi-data 의 판독이 정해 보낸다. 판독에 없는 하위는 얹지 않는다.
     */
    attachSubRun(child) {
        var spawnNodeId = this.subRunOwners[child.workflowId];
        var parent = spawnNodeId == null ? null : this.rows.find(function (r) {
            return r.kind === Kind.NODE && r.node.nodeId === spawnNodeId;
        });
        if (!parent) return;
        var prefix = 'w' + this.subRuns.length;
        var axis = this.axis;
        var rows = [];
        (child.nodes || []).forEach(function (n, index) {
            if (!n.afterTurn) rows.push(nodeRow(prefix + '-n' + index, index, n, axis));
        });
        this.subRuns.push({ workflowId: child.workflowId, question: child.inputQuestion, status: child.workflowStatus,
            parentRowId: parent.id, rows: rows });
    }

    subRunsOf(rowId) {
        return this.subRuns.filter(function (s) { return s.parentRowId === rowId; });
    }
}

// 채팅의 데이터 판 탭과 같은 이름 — 항목이 둘 이상이고 quvi-data 가 답의 표를 짚었을 때만 서고, 나머지는 시도 순서대로
// '중간 조회 n' 이다. 이름이 없는 항목은 맵에 없다.
function receivedLabels(items, answerItem) {
    if (items.length < 2 || answerItem == null || !items.some(function (i) { return i.index === answerItem; })) return {};
    var labels = {};
    labels[answerItem] = I18n.t('trace.detail.received.answer');
    var n = 0;
    items.forEach(function (i) {
        if (i.index !== answerItem) labels[i.index] = I18n.t('trace.detail.received.mid', ++n);
    });
    return labels;
}

// 처음 고르는 것: 실패한 단계, 없으면 SQL 을 시도한 첫 단계 — 운영자가 열어 볼 자리가 거기다.
function pickSelected(failureParent, nodeRows, unplaced) {
    if (failureParent) return failureParent;
    var selected = nodeRows.find(function (r) { return r.attempts.length > 0 && r.kind === Kind.NODE; })
        || nodeRows.find(function (r) { return r.kind === Kind.NODE && !r.afterTurn; })
        || nodeRows[0] || null;
    if (!selected && unplaced.length) selected = unplaced[0];
    return selected;
}
