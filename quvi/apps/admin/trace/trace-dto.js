/**
 * Trace 의 화면 표기 — web_quvi dto/trace 의 파생값(TraceSignals·TraceQuestion·TraceDuration·TraceFailure·SessionMessageDto·
 * TraceService#toPage)을 같은 규칙으로. 판정은 quvi-data 가 했고 여기서는 표기만 고른다. 문장은 web_quvi 와 같은 key 를 I18n 으로 읽는다.
 *
 * 계약: 시각은 quvi-data 가 보낸 zone 없는 ISO 벽시계 글(`2026-12-16T09:30:00.123`)이다.
 */

// ===== TraceSignals — quvi-data 가 굳혀 둔 표식 코드를 배지로 =====

var NO_DATA = 'no_data';
var ERROR_ANSWER = 'error_answer';
var RETRY_PREFIX = 'retry:';
var BLOCKED = 'blocked';
var NOT_RUN_PREFIX = 'not_run:';
var ACTIVE_PREFIX = 'active:';
var EDITED = 'edited';
var NAME_MARK = '\u0000';

// 코드 → 표기 key(web.trace.signal.*). 사용자가 우리 문장을 고쳐 가져간 것(edited)은 신고보다 먼저 오는 유일한 부정 신호라 강한 색이다.
var LABEL_KEYS = { no_data: 'noData', error_answer: 'errorAnswer', blocked: 'blocked', edited: 'edited' };

function signalText(key) {
    var args = Array.prototype.slice.call(arguments, 1);
    return I18n.t.apply(null, ['web.trace.signal.' + key].concat(args));
}

// node 종류 이름(SCHEMA_LINKING)을 trace.node.* key 의 이름(schemaLinking)으로.
function nodeKey(type) {
    var out = '';
    var upper = false;
    type.toLowerCase().split('').forEach(function (c) {
        if (c === '_') {
            upper = true;
        } else {
            out += upper ? c.toUpperCase() : c;
            upper = false;
        }
    });
    return out;
}

// 안 돈 node 는 상세에 줄이 없어 실행 기록의 이름으로는 찾을 데가 없다 — 상세가 node 줄 옆에 다는 보이는 이름으로 적는다.
function visibleName(type) {
    var key = 'trace.node.' + nodeKey(type);
    var name = I18n.has(key) ? I18n.t(key) : '';
    return name.trim() === '' ? type : name;
}

function modifier(code) {
    if (code === EDITED || code === ERROR_ANSWER || code.indexOf(ACTIVE_PREFIX) === 0) return 'status-badge--error';
    if (code === NO_DATA || code === BLOCKED || code.indexOf(RETRY_PREFIX) === 0 || code.indexOf(NOT_RUN_PREFIX) === 0) {
        return 'status-badge--warning';
    }
    return 'status-badge--neutral';
}

function label(code) {
    if (code.indexOf(RETRY_PREFIX) === 0) return signalText('retried', code.slice(RETRY_PREFIX.length));
    if (code.indexOf(ACTIVE_PREFIX) === 0) return signalText('active', code.slice(ACTIVE_PREFIX.length));
    var key = LABEL_KEYS[code];
    return key ? signalText(key) : code;
}

/**
 * 배지 하나 `{ before, name, after, modifier, title }` — name 은 문구 속 길이가 정해지지 않은 값(node 이름)이라 그것만 줄이고 둘레
 * 문구는 남긴다. name·title 은 null 일 수 있다. 모르는 코드는 원문 그대로 중립 배지다 — quvi-data 가 표식을 늘려도 화면이 삼키지 않게.
 */
function badge(code) {
    if (code.indexOf(NOT_RUN_PREFIX) === 0) {
        var type = code.slice(NOT_RUN_PREFIX.length);
        // 이름 자리를 표시로 두고 문구를 앞뒤로 가른다 — 말 순서는 언어마다 다르다.
        var around = signalText('notRun', NAME_MARK).split(NAME_MARK);
        return { before: around[0].trim(), name: visibleName(type), after: around.length > 1 ? around[1].trim() : '',
            modifier: modifier(code), title: signalText('notRun.title', type) };
    }
    return { before: label(code), name: null, after: '', modifier: modifier(code), title: null };
}

export const TraceSignals = {
    badges: function (codes) {
        return (codes || []).filter(function (c) { return c != null && String(c).trim() !== ''; }).map(badge);
    },
    label: function (b) {
        return b.name == null ? b.before : (b.before + ' ' + b.name + ' ' + b.after).trim();
    }
};

// ===== TraceQuestion — 요소를 골라 보낸 보고서 수정 지시를 원문과 친 말로 =====

// chat 이 요소를 골라 보낸 지시의 모양 — 바꾸면 이미 저장된 발화가 갈리지 않는다.
var INSTRUCTION_MARK = '\n\n[지시]\n';
var BLOCK_HEAD = /^\[대상 요소(?: \d+)?\]\n/gm;
var OP_PREFIX = /^[A-Z_]+: /;
var QID = /^data-qid="([^"]+)"/;

// Java String#strip — 앞뒤의 공백 글자.
function strip(s) {
    return s.replace(/^\s+|\s+$/g, '');
}

export const TraceQuestion = {
    /** → `{ text, targets: [{ snippet, qid }] }`. 모양이 맞지 않으면(요소 없이 친 지시·다른 발화·앞만 남은 옛 기록) 원문 그대로다. */
    parse: function (raw) {
        if (raw == null) return { text: null, targets: [] };
        var op = raw.match(OP_PREFIX);
        var prefix = op ? op[0] : '';
        var body = raw.slice(prefix.length);
        var mark = body.indexOf(INSTRUCTION_MARK);
        BLOCK_HEAD.lastIndex = 0;
        var first = BLOCK_HEAD.exec(body);
        if (mark < 0 || !first || first.index !== 0) return { text: raw, targets: [] };

        var head = body.slice(0, mark);
        var blocks = [];
        var snippetStart = -1;
        var m;
        BLOCK_HEAD.lastIndex = 0;
        while ((m = BLOCK_HEAD.exec(head)) !== null) {
            if (snippetStart >= 0) blocks.push(strip(head.slice(snippetStart, m.index)));
            snippetStart = m.index + m[0].length;
        }
        blocks.push(strip(head.slice(snippetStart)));
        return {
            text: prefix + body.slice(mark + INSTRUCTION_MARK.length),
            targets: blocks.map(function (block) {
                var q = block.match(QID);
                return { snippet: block, qid: q ? q[1] : null };
            })
        };
    },
    /** 목록 한 줄의 질문 — 친 말만. */
    line: function (raw) {
        return TraceQuestion.parse(raw).text;
    }
};

// ===== TraceDuration — 목록 행의 경과 시간(상세의 소요시간과 같은 꼴) =====

// ISO 벽시계 글 → { seconds, nanos }(같은 시계 안의 차만 쓴다). 읽을 수 없으면 null.
function wallClock(value) {
    var m = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?$/.exec(String(value == null ? '' : value));
    if (!m) return null;
    var seconds = Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)) / 1000;
    var nanos = m[7] ? Number((m[7] + '000000000').slice(0, 9)) : 0;
    return { seconds: seconds, nanos: nanos };
}

// web_quvi WorkflowProfileDto.fmt. 숫자는 글로 굳혀 넘긴다 — 수로 넘기면 언어마다 자릿수 구분이 붙는다.
export function formatDuration(ms) {
    if (ms < 1000) return ms + 'ms';
    // %.1f 는 반올림이다 — ms 가 정수라 ms/100 의 반은 정확히 .5 다.
    if (ms < 60000) return I18n.t('web.duration.seconds', (Math.round(ms / 100) / 10).toFixed(1));
    if (ms < 3600000) {
        return I18n.t('web.duration.minutesSeconds', String(Math.floor(ms / 60000)), String(Math.round((ms % 60000) / 1000)));
    }
    // session 행은 시간 단위로 열려 있기도 하다 — "312분" 으로 내보내지 않는다.
    return I18n.t('web.duration.hoursMinutes', String(Math.floor(ms / 3600000)), String(Math.floor((ms % 3600000) / 60000)));
}

/** `Duration.between(start, end).toMillis()` — 둘 중 하나라도 읽을 수 없으면 null. 뒤집힌 두 시각은 음수다. */
export function millisBetween(start, end) {
    var a = wallClock(start);
    var b = wallClock(end);
    if (!a || !b) return null;
    // 나노 차를 밀리초로 내린다(버린다) — 음수도 0 쪽이 아니라 아래로 내린다(Java 의 toMillis 와 같다).
    var seconds = b.seconds - a.seconds;
    var nanos = b.nanos - a.nanos;
    if (nanos < 0) {
        seconds -= 1;
        nanos += 1e9;
    }
    return seconds * 1000 + Math.floor(nanos / 1e6);
}

/** 아직 끝나지 않았거나(end 없음) 시각이 뒤집힌 행은 null — 화면이 '-' 를 그린다. */
export function durationText(start, end) {
    var ms = millisBetween(start, end);
    return ms == null || ms < 0 ? null : formatDuration(ms);
}

// ===== TraceFailure — error 로 끝난 발화의 사유 =====

export const TraceFailure = {
    /** 분류 하나의 표기 — 모르는 분류는 코드 그대로. null 이면 null. */
    labelOf: function (category) {
        if (category == null) return null;
        var key = 'trace.failure.category.' + category;
        return I18n.has(key) ? I18n.t(key) : category;
    },
    /** 목록 배지의 title — 분류와 문구 한 줄. failure 가 없으면 null. */
    summary: function (failure) {
        if (!failure) return null;
        var label = TraceFailure.labelOf(failure.category);
        return failure.message == null || String(failure.message).trim() === '' ? label : label + ' — ' + failure.message;
    }
};

// ===== 쪽 — web_quvi TraceService#toPage 가 짓는 Spring Page =====

/**
 * quvi-data 의 쪽 한 장 `{ content, page, size, totalElements, sort }` → 화면이 읽는 `{ content, number, totalPages, totalElements, sort }`.
 * 총 수는 Spring PageImpl 처럼 고친다 — 마지막 쪽이 덜 찼으면 그 쪽까지 센 수다.
 */
export function toPage(wire) {
    var w = wire || {};
    var content = w.content || [];
    var number = w.page || 0;
    var size = Math.max(1, w.size || 0);
    var total = w.totalElements || 0;
    if (content.length > 0 && number * size + size > total) total = number * size + content.length;
    return { content: content, number: number, size: size, totalElements: total,
        totalPages: Math.ceil(total / size), sort: w.sort == null ? null : w.sort, windowCut: w.windowCut === true };
}

// ===== SessionMessageDto — 대화 말풍선 하나 =====

// 화면 어휘로 — 저장은 AGENT 지만 말풍선은 assistant 로 그린다.
function normalizeRole(role) {
    if (role == null) return null;
    if (role === 'USER') return 'user';
    if (role === 'AGENT') return 'assistant';
    return String(role).toLowerCase();
}

// 저장된 본문은 화면용 봉투(JSON)라 글 조각만 추린다 — 표는 뺀다(운영자는 SQL·결과를 실행 상세에서 본다).
function displayText(body) {
    if (body == null || String(body).trim() === '') return '';
    try {
        var envelope = JSON.parse(body);
        if (!envelope || typeof envelope !== 'object' || Array.isArray(envelope)) return body;
        var content = envelope.content;
        if (!Array.isArray(content)) return '';
        return content.filter(function (item) {
            return item && typeof item === 'object' && !Array.isArray(item) && item.data_type === 'text' && item.content != null;
        }).map(function (item) { return String(item.content); }).join('\n');
    } catch (e) {
        // 봉투가 깨졌으면 원문 그대로 — 운영자가 원인을 볼 수 있어야 한다.
        return body;
    }
}

/** 철회분도 그대로 실린다 — 운영자가 "여기서 질문을 고쳤다" 를 읽을 수 있어야 대화가 왜 끊겼는지 설명된다. */
export function sessionMessage(m) {
    return {
        messageId: m.messageId,
        role: normalizeRole(m.role),
        message: displayText(m.message),
        createdAt: m.createdAt,
        retractedAt: m.retractedAt,
        retracted: m.retractedAt != null && String(m.retractedAt).trim() !== ''
    };
}
