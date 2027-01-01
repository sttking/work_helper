/**
 * web_quvi eval/eval/eval-address.js 의 사본(정렬 규칙은 앱의 shared/table-sort.js). Eval 화면의 주소와, 주소가 가리키는 것을 고르는 순수 규칙 — Eval Runs 목록·Run 페이지·Eval Cases 탐색기.
 *
 * 무엇을 보고 있는가(고른 run·견주는 base·거르기·연 Eval Case·page)는 주소에 산다. 기본값은 적지 않는다.
 * Eval Case 는 지금 version 의 화면 번호(display_no)로 짚는다 — 사람이 부르는 번호가 그것이다. 주소의 page 는 사람이 보는
 * 번호(1 부터)이고, 상태의 page 는 서버 목록과 같은 0 부터다 — 둘을 옮기는 자리는 여기 하나다.
 */

import { parseSort, formatSort } from '../shared/table-sort.js';

/** Eval Runs 표의 정렬 — 기본은 서버(quvi)의 기본 정렬과 같은 시작 시각 역순이다. 주소에는 기본이 아닐 때만 적는다. */
export var RUNS_SORT = { columns: ['run', 'time', 'version', 'pass', 'status', 'by'], defaultSort: { col: 'time', dir: 'desc' } };

var RUN_SHOWS = ['changed', 'worse', 'better', 'still', 'all', 'gone'];
var CASE_AXES = ['tables', 'duplicates', 'coverage', 'turns', 'levels', 'none'];
var AXIS_OF = { tables: 'HETEROGENEOUS', duplicates: 'HOMOGENEOUS', coverage: 'FEATURE_COVERAGE', turns: 'MULTITURN', levels: 'PASS_LEVEL' };
var STATUSES = ['success', 'grain', 'range', 'undecidable', 'fail', 'notRun'];
var SEARCH_IN = ['sql', 'both'];

function posInt(raw) {
    var n = parseInt(raw, 10);
    return n > 0 && String(n) === String(raw) ? n : null;
}

/** 주소의 page(1 부터) → 상태의 page(0 부터). 모르는 값은 첫 page. */
function pageIndex(raw) {
    var n = posInt(raw);
    return n ? n - 1 : 0;
}

function qs(p) {
    var s = p.toString();
    return s ? '?' + s : '';
}

// ===== Eval Runs =====

export function parseRunsAddress(search) {
    var p = new URLSearchParams(search || '');
    return {
        page: pageIndex(p.get('page')), version: posInt(p.get('version')), by: p.get('by') || '',
        sort: formatSort(parseSort(p.get('sort'), RUNS_SORT), RUNS_SORT.defaultSort)
    };
}

export function runsAddress(state) {
    var p = new URLSearchParams();
    if (state.version) p.set('version', String(state.version));
    if (state.by) p.set('by', state.by);
    if (state.sort) p.set('sort', state.sort);
    if (state.page > 0) p.set('page', String(state.page + 1));
    return qs(p).replace(/%2C/gi, ',');
}

// ===== Run 페이지 =====

/** base 는 run 하나(`compare`) 또는 main 의 최신 결과(`base=main`) 중 하나 — 둘 다 적혀 있으면 run 이 이긴다. */
export function parseRunAddress(pathname, search) {
    var m = /\/runs\/(\d+)\/?$/.exec(pathname || '');
    var p = new URLSearchParams(search || '');
    var compare = posInt(p.get('compare'));
    return {
        runId: m ? parseInt(m[1], 10) : null,
        compare: compare,
        base: compare ? '' : (p.get('base') === 'main' ? 'main' : ''),
        show: RUN_SHOWS.indexOf(p.get('show')) >= 0 ? p.get('show') : '',
        q: p.get('q') || ''
    };
}

export function runAddress(state) {
    var p = new URLSearchParams();
    if (state.compare) p.set('compare', String(state.compare));
    else if (state.base === 'main') p.set('base', 'main');
    if (state.show && RUN_SHOWS.indexOf(state.show) >= 0) p.set('show', state.show);
    if (state.q) p.set('q', state.q);
    return qs(p);
}

/**
 * 견줄 것이 없거나 바뀐 것이 하나도 없으면 기본은 전부다 — 빈 "바뀐 것" 으로 열면 요약에 Fail 이 찍힌 run 의 표가
 * 비어 보이고, 어디를 눌러야 실패가 나오는지 알 수 없다.
 */
export function effectiveShow(state, hasBase, rows) {
    if (state.show) return state.show;
    return hasBase && (rows || []).some(function (r) { return rowMatchesShow(r, 'changed'); }) ? 'changed' : 'all';
}

/**
 * 한 행이 그 거르기에 드는가. 행의 `change` 는 서버가 case_key 로 짝지어 정한 값이다(여기서 다시 판정하지 않는다).
 * still = 두 run 모두 Fail 이다 — Grain·Range·Undecidable 은 실패가 아니고, 바뀐 행은 나아짐·나빠짐·바뀜에 이미 센다.
 */
export function rowMatchesShow(row, show) {
    var change = row.change;
    switch (show) {
        case 'changed': return change === 'WORSE' || change === 'BETTER' || change === 'CHANGED';
        case 'worse': return change === 'WORSE';
        case 'better': return change === 'BETTER';
        case 'still': return !!row.now && !!row.before && row.now.bucket === 'FAIL' && row.before.bucket === 'FAIL';
        case 'gone': return change === 'ONLY_BEFORE';
        default: return change !== 'ONLY_BEFORE';
    }
}

export function showCounts(rows) {
    var out = {};
    RUN_SHOWS.forEach(function (s) {
        out[s] = (rows || []).filter(function (r) { return rowMatchesShow(r, s); }).length;
    });
    return out;
}

/**
 * 행 앞에 보이는 번호 — 지금 version 의 번호, 없으면 그 run 의 version 의 번호. 둘 다 없는(이 run 에 없는) 행은 기준
 * 쪽 version 의 번호다. 셋 다 없으면 null.
 */
export function rowNo(row) {
    if (row.viewDisplayNo != null) return row.viewDisplayNo;
    if (row.displayNo != null) return row.displayNo;
    return row.baseDisplayNo != null ? row.baseDisplayNo : null;
}

/** 이 run 에 없는데 번호도 질문도 남지 않아, 어느 Eval Case 인지 행만으로는 알 수 없는 행. */
export function isUnidentifiedRow(row) {
    return !row.now && rowNo(row) == null && !row.question;
}

/** 검색칸 — `#12`·`12` 는 번호, 그 밖은 질문 글. */
export function rowMatchesQuery(row, q) {
    var needle = String(q || '').trim().toLowerCase();
    if (!needle) return true;
    var no = /^#?(\d+)$/.exec(needle);
    if (no) return String(row.displayNo) === no[1] || String(row.viewDisplayNo) === no[1] || String(rowNo(row)) === no[1];
    return String(row.question || '').toLowerCase().indexOf(needle) >= 0;
}

// ===== Eval Cases 탐색기 =====

/** `/admin/eval/cases` 또는 `/admin/eval/cases/{번호}`. 거르기 이름은 옛 화면의 주소(`evalCaseIds`·`searchIn`)를 잇는다. */
export function parseCasesAddress(pathname, search) {
    var m = /\/cases\/(\d+)\/?$/.exec(pathname || '');
    var p = new URLSearchParams(search || '');
    var by = CASE_AXES.indexOf(p.get('by')) >= 0 ? p.get('by') : 'tables';
    var groups = by === 'none' ? [] : p.getAll('group').filter(Boolean);
    return {
        no: m ? parseInt(m[1], 10) : null,
        by: by,
        groups: groups,
        changed: by !== 'none' && p.get('changed') === '1',
        q: p.get('q') || '',
        searchIn: SEARCH_IN.indexOf(p.get('searchIn')) >= 0 ? p.get('searchIn') : 'question',
        evalCaseIds: p.get('evalCaseIds') || '',
        status: STATUSES.indexOf(p.get('status')) >= 0 ? p.get('status') : 'all',
        page: pageIndex(p.get('page')),
        // 옛 이름 `pin`(#2126 의 고정한 run)도 같은 자리를 연다.
        run: posInt(p.get('run')) || posInt(p.get('pin')),
        // 그 run 의 Eval Case 로만 좁히고 결과는 최신으로 본다 — 다시 실행한 케이스로 목록을 좁히는 자리다. 돌린 케이스의
        // 번호를 번호 거르기(evalCaseIds)에 옮겨 적으면 run 크기만큼 주소가 자란다; run 하나를 적고 서버가 그 케이스를 푼다.
        ofRun: posInt(p.get('ofRun')),
        table: p.get('table') && p.get('column') ? p.get('table') : '',
        column: p.get('table') && p.get('column') ? p.get('column') : '',
        // 연 Eval Case 를 읽을 Version — Eval Run 의 결과를 그 run 의 Version 에서 열 때만 적힌다. 없으면 지금 Branch 다.
        version: m ? posInt(p.get('version')) : null
    };
}

export function casesQuery(state) {
    var p = new URLSearchParams();
    if (state.by && state.by !== 'tables' && CASE_AXES.indexOf(state.by) >= 0) p.set('by', state.by);
    if (state.by !== 'none') {
        (state.groups || []).forEach(function (g) { p.append('group', g); });
        if (state.changed) p.set('changed', '1');
    }
    if (state.q) p.set('q', state.q);
    if (state.searchIn && state.searchIn !== 'question' && SEARCH_IN.indexOf(state.searchIn) >= 0) p.set('searchIn', state.searchIn);
    if (state.evalCaseIds) p.set('evalCaseIds', state.evalCaseIds);
    if (state.status && state.status !== 'all' && STATUSES.indexOf(state.status) >= 0) p.set('status', state.status);
    if (state.page > 0 && !state.no) p.set('page', String(state.page + 1));
    if (state.run) p.set('run', String(state.run));
    if (state.ofRun) p.set('ofRun', String(state.ofRun));
    if (state.table && state.column) { p.set('table', state.table); p.set('column', state.column); }
    if (state.version && state.no) p.set('version', String(state.version));
    return qs(p);
}

/** 연 Eval Case 가 있으면 그 페이지, 없으면 목록. 목록의 page 는 Eval Case 페이지 주소에 들고 가지 않는다. */
export function casesAddress(base, state) {
    var root = String(base || '').replace(/\/+$/, '');
    return root + (state.no ? '/' + state.no : '') + casesQuery(state);
}

var LIST_KEYS = ['q', 'searchIn', 'evalCaseIds', 'groups', 'changed', 'table', 'column', 'run', 'ofRun', 'by'];

/** 서버 목록을 다시 받아야 하는 차이인가 — 판정 거르기(status)는 화면이 거르고, 연 것(no)·page 는 거르기가 아니다. */
export function needsListReload(before, after) {
    return LIST_KEYS.some(function (k) { return JSON.stringify(before[k]) !== JSON.stringify(after[k]); });
}

/** 거르기가 바뀌면 목록은 첫 page 부터다. */
export function withFilter(state, patch) {
    var next = Object.assign({}, state, patch);
    if (!('page' in patch)) next.page = 0;
    return next;
}

/** 화면 page(1 부터)를 범위 안으로 — 지운 뒤 마지막 page 가 비는 자리. */
export function clampPage(page, totalPages) {
    var last = Math.max(1, totalPages || 1);
    return Math.min(Math.max(1, page || 1), last);
}

/** 페이지 바의 번호(1 부터) — 지금 page 를 가운데 두고 앞뒤 둘씩, 처음·끝은 언제나. 빈 자리는 null(…). */
export function pageWindow(page, totalPages) {
    var last = Math.max(1, totalPages || 1);
    var cur = clampPage(page, last);
    var out = [];
    for (var i = 1; i <= last; i++) {
        if (i === 1 || i === last || Math.abs(i - cur) <= 2) out.push(i);
        else if (out[out.length - 1] !== null) out.push(null);
    }
    return out;
}

export function classifyAxisOf(by) {
    return AXIS_OF[by] || null;
}

export function isBareCasesSearch(search) {
    return !new URLSearchParams(search || '').toString();
}

// ===== 판정이 흔들리는 폭 =====

/** 서버가 돈 run 끼리의 순차·연속 차이는 조건이 아니다 — ReadEval 의 조건 비교와 같다. */
function answeredBy(r) {
    var c = r.client || {};
    return JSON.stringify([r.mode === 'agentDriven', c.name, c.version, c.model, c.effort]);
}

/**
 * 같은 version·같은 설정 복사본·같은 Eval Case 묶음·같은 model·같은 Effort Preset·같은 채점 설정으로, 답한 쪽(서버, 또는 밖의
 * agent 의 같은 client)까지 같게 끝난 run 들의 Pass 수 범위.
 * 보이는 run 들에서만 센다 — 두 건 이상인 묶음이 없거나 그 묶음의 Pass 수가 한 번도 달라지지 않았으면 null. 여럿이면 가장 최근 run 이
 * 든 묶음이다.
 */
export function noiseRange(runs) {
    var groups = {};
    var order = [];
    (runs || []).forEach(function (r) {
        if (!r || r.status !== 'COMPLETED' || r.versionId == null) return;
        // Branch 는 제자리에서 고쳐져 versionId 만으로는 사이에 Eval Case 상한을 고친 run 이 섞인다 — 설정 복사본이 그 편집을 가른다.
        // 다른 Eval Case 를 고른 run 은 건수가 같아도 묶음이 다르다.
        var key = [r.versionId, r.settingsVersionId == null ? '' : r.settingsVersionId, r.caseSetDigest || '',
            r.llmModelName || '', r.effortPreset || '', r.evalSettingsDigest || '', r.totalCount, answeredBy(r)].join('\u0001');
        if (!groups[key]) { groups[key] = []; order.push(key); }
        groups[key].push(r);
    });
    for (var i = 0; i < order.length; i++) {
        var g = groups[order[i]];
        if (g.length < 2) continue;
        var passes = g.map(function (r) { return r.passCount || 0; });
        var min = Math.min.apply(null, passes), max = Math.max.apply(null, passes);
        // 폭이 0 이면 'N 건 이하 차이를 흔들림으로 보라' 가 가늠할 것이 없다. 더 오래된 묶음으로 넘어가지 않는다 — 지금
        // 보는 조건이 아닌 묶음의 폭을 대신 보여 주게 된다.
        if (min === max) return null;
        return {
            versionId: g[0].versionId, branchName: g[0].branchName || '', versionNumber: g[0].versionNumber,
            count: g.length, min: min, max: max, total: g[0].totalCount
        };
    }
    return null;
}

function lower(s) { return String(s == null ? '' : s).toLowerCase(); }

/** SQL 이 schema 를 붙여 적은 테이블(`sales.orders`)도 그 테이블이다. */
export function bareTable(name) {
    var s = lower(name).trim();
    var dot = s.lastIndexOf('.');
    return dot >= 0 ? s.slice(dot + 1) : s;
}

// ===== 옛 한 장 화면의 주소 =====

var LEGACY_AXIS = { HETEROGENEOUS: 'tables', HOMOGENEOUS: 'duplicates', FEATURE_COVERAGE: 'coverage', MULTITURN: 'turns' };

function positive(raw) {
    return raw != null && /^[1-9]\d*$/.test(raw);
}

/**
 * `/admin/eval?…` — 한 장이던 옛 화면의 주소(콘솔 대화 화면의 "Eval 에서 열기"·Suggestion 카드의 번호 링크·공유한 주소)가 열 자리.
 * web_quvi EvalViewController#evalHome 의 규칙 그대로다: `hydrateRunId`·`tab=runs&run=` 은 그 run 의 화면, `tab=runs` 는
 * Eval Runs, 그 밖은 Eval Cases 의 같은 거르기(`pin` 은 고른 run, `group`·`groups` 는 분류 축·묶음). 아무것도 없으면 집인 Eval Runs 다.
 */
export function legacyEvalAddress(search) {
    var p = new URLSearchParams(search || '');
    if (positive(p.get('hydrateRunId'))) return '/admin/eval/runs/' + p.get('hydrateRunId');
    if (p.get('tab') === 'runs') {
        if (positive(p.get('run'))) return '/admin/eval/runs/' + p.get('run');
        var page = p.get('page');
        return '/admin/eval/runs' + (positive(page) && page !== '1' ? '?page=' + page : '');
    }
    var cases = new URLSearchParams();
    var axis = p.get('group') == null ? null : LEGACY_AXIS[p.get('group')];
    if (axis) {
        if (axis !== 'tables') cases.append('by', axis);
        p.getAll('groups').filter(function (g) { return g && g.trim(); }).forEach(function (g) { cases.append('group', g); });
    }
    ['q', 'searchIn', 'evalCaseIds', 'status', 'page'].forEach(function (key) {
        var v = p.get(key);
        if (v != null && v.trim()) cases.append(key, v);
    });
    if (positive(p.get('pin'))) cases.append('run', p.get('pin'));
    var query = cases.toString();
    return query ? '/admin/eval/cases?' + query : '/admin/eval/runs';
}

/**
 * web_quvi 의 Eval Case 편집·새 Eval Case·일괄 업로드 화면의 주소(`/cases/{번호}/edit`·`/cases/new`·`/cases/upload`) — 앱에는 그 화면이
 * 없다(쓰기는 채팅에서 에이전트가 한다, #10790). 공유한 주소·책갈피가 열 자리: 편집은 그 Eval Case 의 페이지, 새 Eval Case·업로드는
 * Eval Cases 목록이다. 그 밖의 주소면 null.
 */
export function legacyCaseWriteAddress(pathname) {
    var m = /^\/admin\/eval\/cases\/(?:(\d+)\/edit|new|upload)$/.exec(pathname || '');
    if (!m) return null;
    return '/admin/eval/cases' + (positive(m[1]) ? '/' + m[1] : '');
}
