/**
 * DB Sources 화면의 길 — web_quvi 화면이 부르던 `/api/admin/db-sources…` 를 주소·본문 그대로 받아 operator tool 로 보내고, web_quvi 의
 * REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼 apiGet·apiPost 를 부르고 그 몸만 여기로 온다 — 모양이 어긋나는
 * 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 ReadResources 의 영역 dbSources·dbSourceExecuteAs·dbSourceWrites·dbSourceStatementRules·dbSourceResultRowCap(행마다 DB Source
 * 하나), 쓰기는 EditResources 의 같은 영역이다 — 쓰기는 부를 때마다 사람이 카드에서 정하고, 물리면 그 말로 reject 한다. 연결 시험(op test)
 * 만 카드 없이 곧바로 돈다. 도구가 거절하면 그 말을 message 로 단 Error 다.
 *
 * 함정: 도구는 지금 값과 같은 칸만 보낸 저장을 거절하고(보내지 않은 칸은 저장된 값을 둔다), 비밀번호는 값을 받지 않는다 — 사람이 카드에
 * 친다. 그래서 저장은 지금 저장된 행과 견줘 바뀐 칸만 보내고, 화면의 비밀번호 칸(켬/끔)은 `{"secret": true}` 가 된다.
 */
import { write, bodyOf, decided } from './sl-api.js';

var CONNECTION_FIELDS = ['dbType', 'connectionType', 'host', 'port', 'databaseName', 'schemaName', 'sid', 'dbUserId'];
var PASSWORD = 'dbUserPw';
// 저장 결과의 warning 은 영어 문장 하나다 — web_quvi 는 같은 경우를 코드(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED)로 받았다.
var CATALOG_UNQUALIFIED = 'CATALOG_UNQUALIFIED';

function areaRows(area) {
    return bodyOf('ReadResources', { area: area }).then(function (body) {
        if (!body || !Array.isArray(body.value)) throw new Error('ReadResources ' + area + ' returned no value');
        return body.value;
    });
}

function rowOf(area, id) {
    return areaRows(area).then(function (rows) {
        var row = rows.find(function (r) { return r && String(r.id) === String(id); });
        if (!row) throw new Error('ReadResources ' + area + ' has no row for DB Source ' + id);
        return row;
    });
}

function edit(area, op, id, values) {
    var args = { area: area, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditResources', args, { fork: false }).then(decided).then(function (applied) {
        return applied && typeof applied === 'object' && Object.prototype.hasOwnProperty.call(applied, 'result') ? applied.result : null;
    });
}

// 영역의 행 → web_quvi DbSourceResponseDto. id 는 web_quvi 처럼 수다. 이 소스를 쓰는 Universe 는 같은 행에 실려 온다 — 없으면 못 읽은 것(null).
function listRow(r) {
    return Object.assign({}, r, { id: Number(r.id), universeIds: Array.isArray(r.usedByUniverseIds) ? r.usedByUniverseIds : null });
}

function savedRow(r) {
    if (!r || typeof r !== 'object') return null;
    var out = listRow(r);
    delete out.warning;
    if (r.warning) out.warnings = [CATALOG_UNQUALIFIED];
    return out;
}

function blank(v) {
    return v === undefined || v === null || v === '';
}

function same(a, b) {
    return blank(a) ? blank(b) : !blank(b) && String(a) === String(b);
}

// 화면이 친 연결 칸 가운데 저장된 행과 다른 것만. 비운 칸은 null 로 보낸다(그 칸을 지운다).
function changedConnection(stored, body) {
    var values = {};
    CONNECTION_FIELDS.forEach(function (k) {
        if (!Object.prototype.hasOwnProperty.call(body, k) || same(stored[k], body[k])) return;
        values[k] = blank(body[k]) ? null : body[k];
    });
    return values;
}

function create(body) {
    var values = {};
    CONNECTION_FIELDS.forEach(function (k) { if (!blank(body[k])) values[k] = body[k]; });
    if (body[PASSWORD] === true) values[PASSWORD] = { secret: true };
    return edit('dbSources', 'add', null, values).then(savedRow);
}

// 바뀐 것이 없으면 카드를 세우지 않는다 — 도구가 거절한다. web_quvi 의 저장처럼 아무 일 없이 끝난다.
function update(id, body) {
    return rowOf('dbSources', id).then(function (stored) {
        var values = changedConnection(stored, body);
        if (body[PASSWORD] === true) values[PASSWORD] = { secret: true };
        if (!Object.keys(values).length) return null;
        return edit('dbSources', 'update', id, values).then(savedRow);
    });
}

// 시험은 저장된 행 위에 바꾼 칸을 얹어 붙는다 — 비밀번호는 저장된 것이라 싣지 않는다(도구가 거절한다).
function testConnection(id, body) {
    return rowOf('dbSources', id).then(function (stored) {
        var args = { area: 'dbSources', op: 'test', test: 'connection', id: String(id) };
        var values = changedConnection(stored, body);
        if (Object.keys(values).length) args.values = values;
        return write('EditResources', args, { fork: false });
    }).then(function (out) {
        var r = (out && out.result) || {};
        return { ok: r.connected === true, latencyMs: r.elapsedMs, message: r.connected ? r.note : r.failure, warning: r.warning };
    });
}

function executeAs(row) {
    if (row.unreadable) throw new Error(row.unreadable);
    return { enabled: row.enabled === true, roleTemplate: row.roleTemplate, lowercase: row.lowercase === true };
}

// 영역은 바꾼 칸만 받는다. 꺼진 채 두면 이름 틀은 저장의 일이 아니다 — 켜진 동안만 견준다. 저장된 값을 못 읽었으면 다 보낸다(도구가 그렇게 받는다).
function saveExecuteAs(id, body) {
    return rowOf('dbSourceExecuteAs', id).then(function (row) {
        var next = { enabled: body.enabled === true, roleTemplate: body.roleTemplate, lowercase: body.lowercase === true };
        var values = {};
        if (row.unreadable) values = next;
        else if (row.enabled !== next.enabled) values = next.enabled ? next : { enabled: false };
        else if (next.enabled) {
            if (!same(row.roleTemplate, next.roleTemplate)) values.roleTemplate = next.roleTemplate;
            if ((row.lowercase === true) !== next.lowercase) values.lowercase = next.lowercase;
        }
        if (!Object.keys(values).length) return null;
        return edit('dbSourceExecuteAs', 'update', id, values);
    });
}

function route(method, path, q, body) {
    var m;
    if (method === 'GET') {
        if (path === '/db-sources') return areaRows('dbSources').then(function (rows) { return rows.map(listRow); });
        if ((m = /^\/db-sources\/(\d+)\/execute-as$/.exec(path))) return rowOf('dbSourceExecuteAs', m[1]).then(executeAs);
        if ((m = /^\/db-sources\/(\d+)\/writes$/.exec(path))) {
            return rowOf('dbSourceWrites', m[1]).then(function (r) { return { enabled: r.enabled === true }; });
        }
        if ((m = /^\/db-sources\/(\d+)\/statement-rules$/.exec(path))) {
            return rowOf('dbSourceStatementRules', m[1]).then(function (r) { return { rules: r.rules || [] }; });
        }
        if ((m = /^\/db-sources\/(\d+)\/result-row-cap$/.exec(path))) {
            return rowOf('dbSourceResultRowCap', m[1]).then(function (r) { return { cap: r.cap == null ? null : r.cap }; });
        }
    } else if (method === 'POST') {
        if (path === '/db-sources') return create(body);
        if (path === '/db-sources/test') {
            if (!q.get('id')) throw new Error('No tool tests an unsaved DB Source');
            return testConnection(q.get('id'), body);
        }
        if ((m = /^\/db-sources\/(\d+)$/.exec(path))) return update(m[1], body);
        if ((m = /^\/db-sources\/(\d+)\/execute-as$/.exec(path))) return saveExecuteAs(m[1], body);
        if ((m = /^\/db-sources\/(\d+)\/writes$/.exec(path))) return edit('dbSourceWrites', 'update', m[1], { enabled: body.enabled === true });
        if ((m = /^\/db-sources\/(\d+)\/statement-rules$/.exec(path))) {
            return edit('dbSourceStatementRules', 'update', m[1], { rules: body.rules || [] });
        }
        if ((m = /^\/db-sources\/(\d+)\/result-row-cap$/.exec(path))) {
            return edit('dbSourceResultRowCap', 'update', m[1], { cap: body.cap == null ? null : body.cap });
        }
        if ((m = /^\/db-sources\/(\d+)\/(activate|deactivate)$/.exec(path))) {
            return edit('dbSources', m[2] === 'activate' ? 'enable' : 'disable', m[1]).then(savedRow);
        }
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + path));
}

function split(url) {
    var at = String(url).indexOf('?');
    return { path: at >= 0 ? String(url).slice(0, at) : String(url), q: new URLSearchParams(at >= 0 ? String(url).slice(at + 1) : '') };
}

/** web_quvi ops-common `apiGet` 의 자리 — `path` 는 web_quvi 화면이 부르던 `/api/admin` 아래 주소. */
export function apiGet(path) {
    var u = split(path);
    return Promise.resolve().then(function () { return route('GET', u.path, u.q); });
}

/** web_quvi ops-common `apiPost` 의 자리. */
export function apiPost(path, body) {
    var u = split(path);
    return Promise.resolve().then(function () { return route('POST', u.path, u.q, body || {}); });
}
