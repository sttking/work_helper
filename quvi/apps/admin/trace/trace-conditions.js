/**
 * Trace 목록의 주소 → 목록 질의·화면 칸·링크 — web_quvi TraceViewController#loadTracePage 와 TraceConditions 가 서버에서 하던 일을
 * 같은 규칙으로. 조건 줄의 칸은 여기 한 번 적은 것이 목록 질의·주소·칸 값에 함께 실린다 — 셋 중 하나에만 실리면 칩은 보이는데 쪽을
 * 넘기면 풀리는(또는 그 반대) 조건이 된다.
 *
 * 계약: DOM 을 읽지 않는다. 시각은 zone 없는 ISO 벽시계 글이고 "오늘" 은 서버 시계(QuviServerTime.zone)의 날짜다 — 부르는 쪽이 준다.
 */

export const PERIOD_PRESETS = [1, 7, 30, 90];
export const DEFAULT_DAYS = 7;
export const DEFAULT_SIZE = 20;
export const TRACE_PATH = '/admin/trace';

export function blankToNull(value) {
    if (value == null) return null;
    var s = String(value).trim();
    return s === '' ? null : s;
}

// Spring 이 참거짓 칸에 받는 참.
function bool(value) {
    return /^(true|on|yes|1)$/i.test(String(value == null ? '' : value).trim());
}

function integer(value) {
    var s = blankToNull(value);
    return s !== null && /^[+-]?\d+$/.test(s) ? parseInt(s, 10) : null;
}

// ===== 벽시계 =====

function pad(n, width) {
    var s = String(n);
    while (s.length < (width || 2)) s = '0' + s;
    return s;
}

/** ISO 벽시계 글 → `{ y, M, d, H, m, s, nanos }`. 읽을 수 없으면 null — web_quvi 는 400 이었다. */
export function parseDateTime(value) {
    var m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?$/.exec(blankToNull(value) || '');
    if (!m) return null;
    return { y: +m[1], M: +m[2], d: +m[3], H: +m[4], m: +m[5], s: +(m[6] || 0),
        nanos: m[7] ? Number((m[7] + '000000000').slice(0, 9)) : 0 };
}

function datePart(t) {
    return pad(t.y, 4) + '-' + pad(t.M) + '-' + pad(t.d);
}

/** `yyyy-MM-dd'T'HH:mm` — 칸과 주소의 꼴(분까지). */
export function rangeText(t) {
    return datePart(t) + 'T' + pad(t.H) + ':' + pad(t.m);
}

/** ISO_LOCAL_DATE_TIME — quvi-data 에 보내는 꼴. 나노는 세 자리씩, 0 인 꼬리는 버린다. */
export function isoText(t) {
    var out = rangeText(t) + ':' + pad(t.s);
    if (t.nanos) {
        var frac = pad(t.nanos, 9);
        while (frac.length > 3 && frac.slice(-3) === '000') frac = frac.slice(0, -3);
        out += '.' + frac;
    }
    return out;
}

/** 서버 시계의 오늘 `yyyy-MM-dd`. */
export function serverToday(zone, now) {
    var parts = {};
    new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: 'numeric', day: 'numeric' })
        .formatToParts(now || new Date()).forEach(function (p) { parts[p.type] = Number(p.value); });
    return pad(parts.year, 4) + '-' + pad(parts.month) + '-' + pad(parts.day);
}

function startOfDay(day, minusDays) {
    var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
    var d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3] - minusDays));
    return { y: d.getUTCFullYear(), M: d.getUTCMonth() + 1, d: d.getUTCDate(), H: 0, m: 0, s: 0, nanos: 0 };
}

// ===== 정렬 — web_quvi SortParam =====

/** `열,방향` → `{ key, dir }`. 모양이 아니면 정렬 없음(null). */
export function parseSort(param) {
    if (param == null) return null;
    var comma = param.indexOf(',');
    if (comma <= 0) return null;
    var dir = param.slice(comma + 1).trim().toLowerCase();
    if (dir !== 'asc' && dir !== 'desc') return null;
    return { key: param.slice(0, comma).trim(), dir: dir };
}

function sortText(sort) {
    return sort ? sort.key + ',' + sort.dir : null;
}

// ===== 주소 =====

// 쉼표·쌍점은 query 에서 그대로 써도 되는 글자다 — `sort=time,desc`·`startFrom=2026-10-01T09:30` 이 읽기 어렵게 남지 않게.
function encodeValue(value) {
    return encodeURIComponent(String(value)).replace(/%2C/gi, ',').replace(/%3A/gi, ':');
}

/** 이름 → 값의 순서 있는 목록에서 `drop` 의 칸과 빈 칸을 뺀 주소. */
export function traceUrl(query, drop) {
    var parts = [];
    query.forEach(function (pair) {
        if (pair[1] != null && (!drop || drop.indexOf(pair[0]) < 0)) parts.push(pair[0] + '=' + encodeValue(pair[1]));
    });
    return TRACE_PATH + (parts.length ? '?' + parts.join('&') : '');
}

/** Thymeleaf 의 `@{${base}(name=value)}` — 주소에 칸 하나를 덧붙인다. */
export function withParam(base, name, value) {
    return base + (base.indexOf('?') >= 0 ? '&' : '?') + name + '=' + encodeValue(value);
}

// ===== 조건 — web_quvi TraceConditions =====

/** 주소의 조건 칸. 빈 글은 null, 없는 참거짓 칸은 false 로 접는다. */
export function conditionsOf(params) {
    var get = function (name) { return params.get(name); };
    return {
        userId: blankToNull(get('userId')),
        question: blankToNull(get('question')),
        status: blankToNull(get('status')),
        workflowType: blankToNull(get('workflowType')),
        hasSignal: bool(get('hasSignal')),
        since: blankToNull(get('since')),
        universeId: integer(get('universeId')),
        exactUser: bool(get('exactUser')),
        channel: blankToNull(get('channel')),
        group: blankToNull(get('group')),
        groupLabel: blankToNull(get('groupLabel')),
        queryType: blankToNull(get('queryType')),
        excludeStarter: bool(get('excludeStarter')),
        statsTab: blankToNull(get('statsTab'))
    };
}

// Statistics 는 비워 둔 종류를 사용자 질문으로 센다 — 칸에도 그 값을 그대로 보인다. 주소에는 친 값만 싣는다.
function kind(c, tab) {
    return c.channel == null && tab === 'stats' ? 'QUESTIONS' : c.channel;
}

function putQuery(query, c) {
    query.push(['userId', c.userId], ['question', c.question], ['status', c.status], ['workflowType', c.workflowType],
        ['hasSignal', c.hasSignal ? 'true' : null], ['since', c.since], ['universeId', c.universeId],
        ['exactUser', c.exactUser ? 'true' : null], ['channel', c.channel], ['group', c.group], ['groupLabel', c.groupLabel],
        ['queryType', c.queryType], ['excludeStarter', c.excludeStarter ? 'true' : null], ['statsTab', c.statsTab]);
}

/**
 * 주소(`URLSearchParams`)에서 목록을 무엇으로 읽나 — 탭·기간·조건·정렬·쪽. 기간은 `days` 프리셋이 이기고, 없으면 실려 온
 * `startFrom`·`startTo`(다른 화면의 링크·요약의 숫자), 둘 다 없으면 7일이다. `today` 는 서버 시계의 `yyyy-MM-dd`.
 *
 * → `{ tab, custom, presetDays, from, to, conditions, sort, page, size, filter }` — filter 는 목록 도구에 실을 조건(시각은 ISO 글).
 */
export function traceRequest(params, today) {
    var view = (params.get('view') || '').toLowerCase();
    var tab = view === 'session' ? 'session' : view === 'stats' ? 'stats' : 'workflow';
    var days = integer(params.get('days'));
    var startFrom = parseDateTime(params.get('startFrom'));
    var startTo = parseDateTime(params.get('startTo'));
    var custom = days === null && (startFrom !== null || startTo !== null);
    var presetDays = days !== null && PERIOD_PRESETS.indexOf(days) >= 0 ? days : DEFAULT_DAYS;
    var from = custom ? startFrom : startOfDay(today, presetDays - 1);
    var to = custom ? startTo : null;
    // 끝은 칸에 적은 분 전체를 포함한다 — 칸과 주소는 분까지만 실어 초를 버리므로, 적힌 그대로 거르면 끝 분의 1~59초 기록이
    // 빠지고 쪽을 넘길 때마다 창이 달라진다.
    var toInclusive = to ? Object.assign({}, to, { s: 59, nanos: 0 }) : null;
    var c = conditionsOf(params);
    var page = integer(params.get('page'));
    var size = integer(params.get('size'));
    return {
        tab: tab, custom: custom, presetDays: presetDays, from: from, to: to, conditions: c,
        sort: blankToNull(params.get('sort')), page: page === null ? 0 : page, size: size === null ? DEFAULT_SIZE : size,
        filter: {
            userId: c.userId, question: c.question,
            startFrom: from ? isoText(from) : null, startTo: toInclusive ? isoText(toInclusive) : null,
            status: c.status, workflowType: c.workflowType, hasSignal: c.hasSignal, universeId: c.universeId,
            exactUser: c.exactUser, channel: kind(c, tab), group: c.group
        }
    };
}

/**
 * 그린 목록의 링크들 — 지금 조건을 그대로 싣고, 바꿀 칸 하나만 비운다(탭·기간·창·쪽). `listedSort` 는 quvi-data 가 실제로 건 정렬
 * (`열,방향`, 없으면 null)이다 — 고른 정렬만 싣고, 모르는 값을 보냈으면 quvi-data 가 기본 정렬로 돌려 그 값은 다시 실리지 않는다.
 */
export function traceLinks(req, listedSort) {
    var query = [['view', req.tab]];
    if (req.custom) {
        query.push(['startFrom', req.from ? rangeText(req.from) : null], ['startTo', req.to ? rangeText(req.to) : null]);
    } else {
        query.push(['days', req.presetDays]);
    }
    putQuery(query, req.conditions);
    query.push(['sort', req.sort === null ? null : sortText(parseSort(listedSort))]);
    // 상세의 "목록으로" 가 돌아올 주소 — 지금 조건과 쪽 그대로.
    var here = query.concat([['page', req.page > 0 ? req.page : null]]);
    return {
        listBase: traceUrl(query),
        // 머리 칸의 정렬 링크 — 정렬을 바꾸면 쪽은 처음으로.
        sortBase: traceUrl(query, ['sort']),
        // 탭을 옮기면 쪽·안쪽 탭·정렬은 처음으로 — 다른 목록의 쪽 번호와 열은 뜻이 없다.
        tabBase: traceUrl(query, ['view', 'statsTab', 'sort']),
        periodBase: traceUrl(query, ['days', 'startFrom', 'startTo']),
        sinceBase: traceUrl(query, ['since']),
        detailBack: traceUrl(here)
    };
}

/**
 * 칸에 다시 채울 값 — web_quvi TraceConditions#addTo 와 기간 칸. `summary` 는 요약을 못 받았으면 null 이다. `today` 는 Statistics
 * 가 끝 없는 기간을 오늘까지로 센다.
 */
export function traceFields(req, summary, today) {
    var c = req.conditions;
    return {
        view: req.tab,
        periodPresets: PERIOD_PRESETS,
        periodCustom: req.custom,
        filterDays: req.custom ? null : req.presetDays,
        // [직접] 을 열면 지금 보던 기간으로 차 있다 — 빈 칸으로 열면 조건이 통째로 풀린다.
        rangeFrom: req.from ? rangeText(req.from) : '',
        rangeTo: req.to ? rangeText(req.to) : '',
        statsFrom: req.from ? datePart(req.from) : null,
        statsTo: req.to ? datePart(req.to) : today,
        filterUserId: c.userId,
        filterQuestion: c.question,
        filterStatus: c.status,
        filterWorkflowType: c.workflowType,
        filterHasSignal: c.hasSignal,
        // 칸에는 친 값이 아니라 센 창을 싣는다 — 상한을 넘어 깎인 창을 친 그대로 두면 화면이 말하는 창과 센 창이 다르다.
        filterSince: summary && c.since != null ? summary.since : c.since,
        filterUniverseId: c.universeId,
        filterExactUser: c.exactUser,
        filterChannel: kind(c, req.tab),
        filterGroup: c.group,
        filterGroupLabel: c.groupLabel,
        filterQueryType: c.queryType,
        filterExcludeStarter: c.excludeStarter,
        filterStatsTab: c.statsTab
    };
}

/**
 * 실려 온 "목록으로" 주소. Trace 안의 주소만 받는다 — 밖으로 가는 값을 그대로 href 에 꽂으면 이 화면이 아무 곳으로나 보내는
 * 링크가 된다. 없거나 받지 않는 값이면 그 탭의 첫 화면이다.
 */
export function backOrDefault(back, defaultView) {
    if (back != null && (back === TRACE_PATH || back.indexOf(TRACE_PATH + '?') === 0 || back.indexOf(TRACE_PATH + '/sessions/') === 0)) {
        return back;
    }
    return TRACE_PATH + '?view=' + defaultView;
}

/** Session 상세에서 연 발화 상세의 "목록으로" — 이 화면으로, 이 화면의 "목록으로" 도 함께 싣는다. */
export function sessionDetailBack(sessionId, highlight, backHref) {
    var h = blankToNull(highlight);
    return TRACE_PATH + '/sessions/' + encodeURIComponent(sessionId) + '?'
        + (h !== null ? 'highlight=' + encodeURIComponent(h) + '&' : '') + 'back=' + encodeURIComponent(backHref);
}
