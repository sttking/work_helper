/**
 * Query Guard 화면의 길 — web_quvi 화면이 부르던 `/api/query-guard/*`(와 DB Source 이름의 `/api/db-connections`)를 주소·method·본문
 * 그대로 받아 operator tool 로 보내고, web_quvi 의 REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼 fetchJson 을
 * 부르고(query-guard/core/query-guard-helpers.js) 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 ReadResources area queryGuard 의 view(창으로 잘린 몸은 이어 읽는다), 쓰기는 EditResources area queryGuard 의 op 다 — 쓰기는
 * 부를 때마다 호스트와 서버가 사람에게 묻고, 사람이 물리면 그 말로 reject 한다. 도구가 거절하면 그 말을 message 로 단 Error 다.
 *
 * web_quvi 화면의 Bench·실측(trial-run)·사이클 시작/중지와 Guard Rule 편집은 앱에 없다 — 오래 돌거나 고객 DB 를 치는 일과 규칙을
 * 고치는 일은 채팅에서 agent 가 같은 도구(EditResources op trialRun·loadBench·run·cancel·addRule 등)로 한다. 그 주소들은 여기서
 * 답하지 않는다.
 */
import { read, write, bodyOf, decided, SemanticLayerAPI } from './sl-api.js';
import { readFirstColumn } from '../query-guard/core/sheet-first-column.js';

var AREA = 'queryGuard';

// 화면이 보낸 빈 값은 싣지 않는다 — view 는 받지 않는 칸에 값이 있으면 거절한다(null 은 없는 것으로 친다).
function present(params) {
    var out = {};
    Object.keys(params || {}).forEach(function (k) {
        var v = params[k];
        if (v !== '' && v != null) out[k] = v;
    });
    return out;
}

function numberOrNull(v) {
    return v === '' || v == null ? null : Number(v);
}

function view(name, filters) {
    var args = { area: AREA, view: name };
    var given = present(filters);
    if (Object.keys(given).length) args.filters = given;
    return bodyOf('ReadResources', args);
}

/**
 * 영역의 버튼·저장 하나 — 사람이 카드에서 고른 뒤의 답에서 컨트롤러의 data(web_quvi REST 의 data)를 꺼낸다. 답은
 * `{ message, result }` 이고 result 가 없는 버튼(demote·requeue)은 null 이다. values 의 null 은 그대로 보낸다 — 차단 기준 저장의
 * null 은 「배포 기본값으로 되돌린다」다.
 */
function edit(op, id, values) {
    var args = { area: AREA, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditResources', args, { fork: false }).then(decided).then(function (applied) {
        if (applied && typeof applied === 'object' && Object.prototype.hasOwnProperty.call(applied, 'result')) return applied.result;
        return null;
    });
}

/** 이 배포에서 Query Guard 가 켜져 있는가 — 꺼진 배포에는 ReadResources 의 queryGuard 영역이 없어 읽기가 거절된다. */
export function queryGuardAvailable() {
    return read('ReadResources', { area: AREA }).then(function () { return true; }, function () { return false; });
}

// ===== DB Source =====

// 그 사람의 Universe 가 묶은 DB Source — web_quvi `connections` 는 부른 사람의 Universe 로 같은 목록을 읽었다.
function universeSources() {
    return SemanticLayerAPI.getUniverseId().then(function (universeId) {
        return SemanticLayerAPI.getUniverseSources(universeId);
    }).then(function (list) { return Array.isArray(list) ? list : []; });
}

// web_quvi `current-connection` 의 기본 DB Source — 「Universe 의 첫 소스가 기본 좌표」. 없으면 빈 객체(web_quvi 의 미매핑).
function currentConnection() {
    return universeSources().then(function (list) {
        var first = list.find(function (s) { return s && s.dbConnectionId != null; });
        return first ? { id: first.dbConnectionId } : {};
    });
}

// web_quvi `/api/db-connections?page=0&size=100` 의 첫 page — ReadUniverses view dbSources 가 같은 매처로 이 사람이 읽는 DB Source 를
// 다 준다. 한 번에 다 받으므로 끝 page 다(이름이 없는 id 는 이 사람이 읽을 수 없는 DB Source 다).
function connectionCatalog() {
    return bodyOf('ReadUniverses', { view: 'dbSources' }).then(function (list) {
        var content = (Array.isArray(list) ? list : []).map(function (s) {
            return { id: s.dbSourceId, label: s.label, dbType: s.dbType, connectionType: s.connectionType };
        });
        return { content: content, last: true, totalElements: content.length };
    });
}

// web_quvi `connection-setting/{id}` 의 한 행 — 영역의 값은 이 Universe 가 묶은 DB Source 마다 한 행이다.
function connectionSetting(id) {
    return bodyOf('ReadResources', { area: AREA }).then(function (body) {
        var rows = body && Array.isArray(body.value) ? body.value : [];
        var row = rows.find(function (r) { return r && String(r.dbConnectionId) === String(id); });
        if (!row) throw new Error('ReadResources ' + AREA + ' has no row for DB Source ' + id);
        return row;
    });
}

// ===== 파일 — web_quvi 는 서버가 첫 열을 읽었다(QueryGuardController#readFirstColumnSqls). 앱은 frame 안에서 같은 규칙으로 읽는다.

function fileWords(e) {
    var code = e && e.code;
    if (code === 'xls') return I18n.t('query_guard.file.xlsNotRead');
    if (code === 'csvUnclosedQuote') return I18n.t('error.CSV_UNCLOSED_QUOTE', e.row);
    if (code === 'unsupported') return I18n.t('error.UNSUPPORTED_SHEET_FORMAT');
    if (code === 'unreadable') return I18n.t('error.UNREADABLE_WORKBOOK');
    return e && e.message ? e.message : String(e);
}

function sheetRows(file) {
    return readFirstColumn(file).catch(function (e) { throw new Error(fileWords(e)); }).then(function (rows) {
        if (!rows.length) throw new Error(I18n.t('error.NO_SQL_IN_FILE'));
        return rows;
    });
}

// 한 건이면 도구가 단건 등록을 불러 그 모양({ id, state, outcome })으로 답한다 — 화면은 일괄의 모양을 읽는다.
var OUTCOME_FIELD = { CREATED: 'created', PROMOTED: 'promoted', ALREADY_SAFE: 'alreadySafe' };

function bulkInject(form) {
    var connId = numberOrNull(form.get('dbConnectionId'));
    return sheetRows(form.get('file')).then(function (rows) {
        return edit('inject', null, { dbConnectionId: connId, sqls: rows.map(function (r) { return r.sql; }) }).then(function (res) {
            if (rows.length === 1 && res && res.outcome) {
                var out = { injectedIds: [res.id], skipped: [], created: 0, promoted: 0, alreadySafe: 0, duplicateInFile: 0 };
                if (OUTCOME_FIELD[res.outcome]) out[OUTCOME_FIELD[res.outcome]] = 1;
                return out;
            }
            // 도구는 시트의 행 번호를 싣지 않아 걸러진 것을 보낸 목록 자리(1부터)로 센다 — 시트의 행으로 되돌린다.
            var skipped = ((res && res.skipped) || []).map(function (s) {
                var row = rows[Number(s.line) - 1];
                return Object.assign({}, s, { line: row ? row.line : s.line });
            });
            return Object.assign({}, res, { skipped: skipped });
        });
    });
}

// ===== 주소 → 도구 =====

function jsonBody(opts) {
    var raw = opts && opts.body;
    if (raw == null || raw === '' || typeof raw !== 'string') return raw || {};
    return JSON.parse(raw);
}

function route(method, path, q, body) {
    var m;
    if (method === 'GET') {
        if (path === '/api/db-connections') return connectionCatalog();
        if (path === '/api/query-guard/current-connection') return currentConnection();
        if (path === '/api/query-guard/connections') return universeSources();
        if (path === '/api/query-guard/pool/summary') return view('poolSummary', { dbConnectionId: numberOrNull(q.get('dbConnectionId')) });
        if (path === '/api/query-guard/sql') {
            return view('sqls', { state: q.get('state'), dbConnectionId: numberOrNull(q.get('dbConnectionId')), sort: q.get('sort'),
                page: numberOrNull(q.get('page')), size: numberOrNull(q.get('size')) });
        }
        if ((m = /^\/api\/query-guard\/sql\/(\d+)$/.exec(path))) return view('sql', { sqlId: Number(m[1]) });
        if ((m = /^\/api\/query-guard\/connection-setting\/(\d+)$/.exec(path))) return connectionSetting(Number(m[1]));
        if (path === '/api/query-guard/schedule') return view('schedule');
        if (path === '/api/query-guard/schedule/cycles') {
            return view('cycles', { page: numberOrNull(q.get('page')), size: numberOrNull(q.get('size')) });
        }
        // 도구는 사이클의 요약과 단계를 한 view 로 준다 — web_quvi 는 둘을 따로 읽었다.
        if ((m = /^\/api\/query-guard\/schedule\/cycles\/([^/]+)$/.exec(path))) {
            return view('cycle', { runId: decodeURIComponent(m[1]) }).then(function (c) { return c ? c.summary : null; });
        }
        if ((m = /^\/api\/query-guard\/schedule\/runs\/(\d+)\/detail$/.exec(path))) return view('step', { stepId: Number(m[1]) });
        if ((m = /^\/api\/query-guard\/schedule\/runs\/([^/]+)$/.exec(path))) {
            return view('cycle', { runId: decodeURIComponent(m[1]) }).then(function (c) { return c ? c.steps : null; });
        }
        if (path === '/api/query-guard/gate/logs') {
            return view('gateLogs', { dbConnectionId: numberOrNull(q.get('dbConnectionId')), verdict: q.get('verdict'), sort: q.get('sort'),
                page: numberOrNull(q.get('page')), size: numberOrNull(q.get('size')) });
        }
    } else if (method === 'POST') {
        if (path === '/api/query-guard/sql/inject') {
            return edit('inject', null, { dbConnectionId: body.dbConnectionId, sqls: [body.sql] });
        }
        if (path === '/api/query-guard/sql/inject/bulk') return bulkInject(body);
        if (path === '/api/query-guard/sql/bulk/delete') return edit('delete', null, { sqlIds: body.ids || [] });
        if ((m = /^\/api\/query-guard\/sql\/(\d+)\/delete$/.exec(path))) return edit('delete', null, { sqlIds: [Number(m[1])] });
        if ((m = /^\/api\/query-guard\/sql\/(\d+)\/(demote|requeue)$/.exec(path))) return edit(m[2], m[1], present({ note: body.note }));
        if (path === '/api/query-guard/similarity/search') {
            return view('similarity', { dbConnectionId: body.dbConnectionId, sql: body.sql, k: body.k, threshold: body.threshold });
        }
        if ((m = /^\/api\/query-guard\/connection-setting\/(\d+)$/.exec(path))) return edit('update', m[1], body);
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + path));
}

/**
 * web_quvi fetchJson 의 자리 — `url` 은 web_quvi 화면이 부르던 주소, `opts` 는 그 fetch 의 것(method·body). → web_quvi REST 의
 * `data`. 파일 본문(FormData)은 그대로 받는다.
 */
export function queryGuardRequest(url, opts) {
    var at = String(url).indexOf('?');
    var path = at >= 0 ? String(url).slice(0, at) : String(url);
    var q = new URLSearchParams(at >= 0 ? String(url).slice(at + 1) : '');
    var method = String((opts && opts.method) || 'GET').toUpperCase();
    return Promise.resolve().then(function () {
        return route(method, path, q, method === 'POST' ? jsonBody(opts) : null);
    }).catch(function (e) {
        // 말 없는 거절에 sl-api 는 「<도구> failed」를 단다 — web_quvi 는 사유 없는 실패를 화면 문장(API 오류)으로 말했다.
        if (e && UNSAID.test(e.message || '')) throw new Error(I18n.t('query_guard.common.apiError'));
        throw e;
    });
}

var UNSAID = /^(ReadResources|EditResources|ReadUniverses|ReadVersions) failed$/;
