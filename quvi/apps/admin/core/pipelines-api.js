/**
 * Pipelines 화면의 길 — web_quvi 화면이 `createApi('/api/admin')` 로 부르던 `/pipelines/*`(와 고르기 칸의 `/db-sources`·`/universes`)를
 * path·본문 그대로 받아 operator tool 로 보내고, web_quvi 의 REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼
 * apiGet·apiPost 를 부르고 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 ReadPipelines(목록·한 Pipeline·view runs·run·quarantine·objects), 쓰기는 EditPipelines 의 op 다 — 쓰기는 부를 때마다 호스트와
 * 서버가 사람에게 묻고, 사람이 물리면 그 말로 reject 한다. 도구가 거절하면 그 말을 message 로 단 Error 다. 원천 미리보기는 화면만
 * 부르는 PreviewPipeline 이다 — EditPipelines 의 시험은 agent 의 것이라 레코드를 싣지 않는다. 고르기 칸의 DB Source 는
 * ReadResources area dbSources·dbSourceWrites, Universe 는 ReadUniverses view universes.
 *
 * 계약: 도구가 싣지 않는 칸(격리 레코드의 원문 — 고객 데이터)은 지어 채우지 않고 비워 둔다 — 화면은 없는 칸을 '—' 로
 * 그린다. 저장은 도구가 받는 칸({@link savedFields})만 보낸다 — 받지 않는 칸을 보내면 도구가 저장 전체를 거절한다. 원천 인증 키는
 * 앱을 지나지 않는다: 화면은 「카드에서 넣는다」만 고르고 값은 사람이 카드에 친다.
 *
 * web_quvi 의 파일 올리기(`/{id}/files`, multipart)는 받는 도구가 없어 여기서 답하지 않는다 — 화면에서 그 단추를 뺐다.
 */
import { write, bodyOf, decided } from './sl-api.js';
import { screenData } from './curation-api.js';

// 키를 싣는 자리 — 이 셋이 아니면(NONE·빈 값) 원천 키를 보내지 않고, 도구는 그때 sourceKey 를 넘기면 거절한다.
var KEY_PLACES = ['QUERY', 'HEADER', 'PATH'];
var SECRET = { secret: true };

// 저장이 받는 칸 — 목록을 읽을 때마다 도구가 그 읽기에 실어 주는 fields 의 이름으로 갈아 둔다.
var taken = null;

function num(v) {
    return v == null || v === '' ? v : Number(v);
}

// 도구는 id 를 글로 싣는다(EditPipelines 의 id 가 글이다) — web_quvi 화면은 Long 을 숫자로 받아 `===` 로 견준다.
function runShape(r) {
    if (!r || typeof r !== 'object') return r;
    var out = Object.assign({}, r, { id: num(r.id) });
    if (r.replayOfRunId != null) out.replayOfRunId = num(r.replayOfRunId);
    if (r.upstreamRunId != null) out.upstreamRunId = num(r.upstreamRunId);
    return out;
}

function objectShape(o) {
    return Object.assign({}, o, { id: num(o.id), pipelineId: o.pipelineId == null ? null : num(o.pipelineId),
        dbSourceId: num(o.dbSourceId) });
}

function rowShape(p) {
    var out = Object.assign({}, p, { id: num(p.id) });
    if (p.lastRun) out.lastRun = runShape(p.lastRun);
    if (p.upstreamPipelineId != null) out.upstreamPipelineId = num(p.upstreamPipelineId);
    return out;
}

// 빈 조건은 싣지 않는다 — view 는 받지 않는 칸에 값이 있으면 거절한다(null 은 없는 것으로 친다).
function view(name, filters) {
    var args = { view: name };
    var given = {};
    Object.keys(filters || {}).forEach(function (k) {
        var v = filters[k];
        if (v !== '' && v != null) given[k] = v;
    });
    if (Object.keys(given).length) args.filters = given;
    return bodyOf('ReadPipelines', args);
}

function remember(body) {
    if (body && Array.isArray(body.fields)) {
        taken = new Set(body.fields.map(function (f) { return f && f.name; }).filter(Boolean));
    }
    return body;
}

function list() {
    return bodyOf('ReadPipelines', {}).then(remember).then(function (body) {
        return ((body && body.value) || []).map(rowShape);
    });
}

/**
 * 저장(EditPipelines op add·update)이 받는 칸의 이름 — 목록의 읽기가 실어 준 것, 아직 읽지 않았으면 한 번 읽는다. 화면은 받지 않는
 * 칸을 창에 세우지 않는다(세우면 사람이 고친 것이 말없이 버려진다).
 */
export function savedFields() {
    if (taken) return Promise.resolve(taken);
    return bodyOf('ReadPipelines', {}).then(remember).then(function () { return taken || new Set(); });
}

function detail(id) {
    return bodyOf('ReadPipelines', { id: String(id) }).then(function (body) {
        var d = (body && body.detail) || {};
        var out = rowShape(d);
        out.runs = (d.runs || []).map(runShape);
        out.objects = (d.objects || []).map(objectShape);
        // 한 Pipeline 의 읽기는 마지막 실행을 줄여 싣는다(격리·걸러짐 수 없이) — 그 실행 하나를 view run 으로 온전히 읽는다.
        var last = out.lastRun;
        if (!last || last.id == null || Object.prototype.hasOwnProperty.call(last, 'rowsFetched')) return out;
        return view('run', { pipelineId: Number(id), runId: last.id }).then(function (full) {
            if (full && typeof full === 'object') out.lastRun = runShape(Object.assign({}, last, full));
            return out;
        }, function () { return out; });
    });
}

function runsOf(id, q) {
    var filters = { pipelineId: Number(id), state: q.get('state'), from: q.get('from'), to: q.get('to'),
        page: num(q.get('page')), size: num(q.get('size')) };
    return view('runs', filters).then(function (page) {
        return Object.assign({}, page, { items: ((page && page.items) || []).map(runShape) });
    });
}

function objects() {
    return view('objects').then(function (body) {
        return ((body && body.items) || []).map(objectShape);
    });
}

// web_quvi `/db-sources?includeInactive=true` 의 줄 — 목록·켬은 area dbSources, 쓰기 켬은 area dbSourceWrites 가 같은 DB Source 마다 싣는다.
function dbSources() {
    return Promise.all([bodyOf('ReadResources', { area: 'dbSources' }), bodyOf('ReadResources', { area: 'dbSourceWrites' })])
        .then(function (bodies) {
            var writes = new Map(((bodies[1] && bodies[1].value) || []).map(function (w) { return [String(w.id), w.enabled === true]; }));
            return ((bodies[0] && bodies[0].value) || []).map(function (s) {
                return { id: num(s.id), label: s.label, dbType: s.dbType, connectionType: s.connectionType, active: s.active !== false,
                    writesEnabled: writes.get(String(s.id)) === true };
            });
        });
}

function universes() {
    return bodyOf('ReadUniverses', { view: 'universes' }).then(function (rows) { return Array.isArray(rows) ? rows : []; });
}

// ===== 쓰기 =====

/** EditPipelines 의 op 하나 — 사람이 카드에서 고른 뒤의 답에서 그 op 의 결과를 꺼낸다. */
function edit(op, id, values) {
    var args = { op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditPipelines', args, { fork: false }).then(decided).then(function (applied) {
        if (applied && typeof applied === 'object' && Object.prototype.hasOwnProperty.call(applied, 'result')) return applied.result;
        return applied == null ? null : applied;
    });
}

function sendsKey(body) {
    var http = body && body.sourceKind === 'HTTP' && body.definition && body.definition.http;
    return !!http && KEY_PLACES.indexOf(http.keyIn) >= 0;
}

/**
 * 화면의 저장 본문 → 도구가 받는 칸. 받지 않는 칸은 싣지 않는다(update 면 저장된 값이 그대로 남는다). 원천 키는 화면이 `true`
 * (카드에서 넣는다)를 고르고 정의가 키를 보낼 때만 비밀 표시로 — 값은 사람이 카드에 친다.
 */
function saveValues(body, fields, dropNull) {
    var values = {};
    Object.keys(body || {}).forEach(function (k) {
        if (k === 'sourceKey' || !fields.has(k)) return;
        if (dropNull && body[k] == null) return;
        values[k] = body[k];
    });
    if (body && body.sourceKey === true && fields.has('sourceKey') && sendsKey(body)) values.sourceKey = SECRET;
    return values;
}

function save(id, body) {
    return savedFields().then(function (fields) {
        return edit(id == null ? 'add' : 'update', id, saveValues(body, fields, id == null));
    }).then(function (row) { return row && typeof row === 'object' ? rowShape(row) : row; });
}

// 미리보기는 친 그대로의 정의로 돈다 — 키는 싣지 않는다(저장된 키를 서버가 쓴다).
function preview(body) {
    var args = { definition: Object.assign({}, body.definition) };
    delete args.definition.sourceKey;
    if (body.pipelineId != null) args.pipelineId = Number(body.pipelineId);
    if (body.stream) args.stream = body.stream;
    return screenData('PreviewPipeline', args);
}

function started(r) {
    return { runId: r && r.runId != null ? num(r.runId) : null };
}

// ===== 주소 → 도구 =====

function route(method, path, q, body) {
    var m;
    if (method === 'GET') {
        if (path === '/pipelines') return list();
        if (path === '/pipelines/objects') return objects();
        if ((m = /^\/pipelines\/(\d+)$/.exec(path))) return detail(m[1]);
        if ((m = /^\/pipelines\/(\d+)\/runs$/.exec(path))) return runsOf(m[1], q);
        if ((m = /^\/pipelines\/(\d+)\/runs\/(\d+)$/.exec(path))) {
            return view('run', { pipelineId: Number(m[1]), runId: Number(m[2]) }).then(runShape);
        }
        if ((m = /^\/pipelines\/(\d+)\/runs\/(\d+)\/quarantine$/.exec(path))) {
            return view('quarantine', { pipelineId: Number(m[1]), runId: Number(m[2]), stream: q.get('stream') })
                .then(function (rows) { return Array.isArray(rows) ? rows : []; });
        }
        if (path === '/db-sources') return dbSources();
        if (path === '/universes') return universes();
    } else if (method === 'POST') {
        if (path === '/pipelines') return save(null, body);
        if (path === '/pipelines/preview') return preview(body);
        if ((m = /^\/pipelines\/objects\/(\d+)\/(delete|remove|release)$/.exec(path))) {
            return edit({ delete: 'dropObject', remove: 'removeObject', release: 'releaseObject' }[m[2]], m[1]);
        }
        if ((m = /^\/pipelines\/(\d+)$/.exec(path))) return save(m[1], body);
        if ((m = /^\/pipelines\/(\d+)\/enabled$/.exec(path))) {
            return edit(q.get('enabled') === 'true' ? 'enable' : 'disable', m[1]).then(function (row) {
                return row && typeof row === 'object' ? rowShape(row) : row;
            });
        }
        if ((m = /^\/pipelines\/(\d+)\/delete$/.exec(path))) return edit('delete', m[1]).then(function () { return null; });
        if ((m = /^\/pipelines\/(\d+)\/run$/.exec(path))) return edit('run', m[1]).then(started);
        if ((m = /^\/pipelines\/(\d+)\/runs\/(\d+)\/replay$/.exec(path))) {
            var replay = { runId: m[2] };
            if (body && body.stream) replay.stream = body.stream;
            return edit('replay', m[1], replay).then(started);
        }
        if ((m = /^\/pipelines\/(\d+)\/backfill$/.exec(path))) {
            return edit('backfill', m[1], { from: body && body.from, to: body && body.to }).then(started);
        }
        if ((m = /^\/pipelines\/(\d+)\/reset$/.exec(path))) return edit('reset', m[1], { stream: body && body.stream }).then(started);
        if ((m = /^\/pipelines\/(\d+)\/streams\/([^/]+)\/revert$/.exec(path))) {
            return edit('revert', m[1], { stream: decodeURIComponent(m[2]) }).then(function (row) {
                return row && typeof row === 'object' ? rowShape(row) : row;
            });
        }
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + path));
}

function request(method, url, body) {
    var at = String(url).indexOf('?');
    var path = at >= 0 ? String(url).slice(0, at) : String(url);
    var q = new URLSearchParams(at >= 0 ? String(url).slice(at + 1) : '');
    return Promise.resolve().then(function () { return route(method, path, q, body); });
}

/** web_quvi `createApi('/api/admin').get` 의 자리 — `path` 는 web_quvi 화면이 부르던 것(`/pipelines/3/runs?page=0`). → REST 의 `data`. */
export function apiGet(path) {
    return request('GET', path, null);
}

/** web_quvi `createApi('/api/admin').post` 의 자리 — `body` 는 그 화면이 JSON 으로 보내던 객체. → REST 의 `data`. */
export function apiPost(path, body) {
    return request('POST', path, body || {});
}
