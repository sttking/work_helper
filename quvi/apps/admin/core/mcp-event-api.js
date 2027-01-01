/**
 * MCP Event 화면의 길 — web_quvi 화면이 부르던 `/api/mcp-event/*` 를 주소·본문 그대로 받아 operator tool 로 보내고, web_quvi 의 REST 가
 * 주던 `data` 모양으로 돌려준다. 화면(operations/mcp-events.js)과 그 폴더(operations/list-folders.js)는 web_quvi 처럼 createApi(base)
 * 의 get·post 를 부르고 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 ReadQuFeed area eventConditions(조건·DB Source·승인 여부·저장된 SQL 의 DB Source, view folders)와 eventSubscriptions(구독·
 * 받는 곳), 쓰기는 EditQuFeed 의 같은 area op 다 — 쓰기는 부를 때마다 서버가 사람에게 묻고, 사람이 물리면 그 말로 reject 한다. 미리보기와
 * 조건 시험은 op test(preview·query)라 묻지 않고 곧바로 돈다. 도구가 거절하면 그 말을 message 로 단 Error 다.
 */
import { read, write, bodyOf, decided } from './sl-api.js';
import { screenData } from './curation-api.js';

var CONDITIONS = 'eventConditions';
var SUBSCRIPTIONS = 'eventSubscriptions';
// 조건의 정의 칸 — 시험·미리보기가 받는 것이고, 요청(add·update)은 여기에 memo 를 더한다. 켬/끔은 고침 요청에 싣지 않는다.
var DEFINITION = ['name', 'description', 'sql', 'universeSourceId', 'parameters', 'everyMinutes', 'cron', 'notifyOn', 'keyColumn',
    'payload', 'enabled'];

function pick(body, keys) {
    var out = {};
    keys.forEach(function (k) {
        if (body && body[k] !== undefined) out[k] = body[k];
    });
    return out;
}

function areaValue(area) {
    return bodyOf('ReadQuFeed', { area: area }).then(function (body) {
        if (!body || !Object.prototype.hasOwnProperty.call(body, 'value')) throw new Error('ReadQuFeed ' + area + ' returned no value');
        return body.value || {};
    });
}

/** 영역의 op 하나 — 사람이 고른 뒤의 답 `{ message, result, … }`. 사람이 물렸으면 그 말로 reject 한다. */
function edit(area, op, id, values) {
    var args = { area: area, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditQuFeed', args, { fork: false }).then(decided).then(function (applied) {
        return applied && typeof applied === 'object' ? applied : {};
    });
}

function resultOf(applied) {
    return Object.prototype.hasOwnProperty.call(applied, 'result') ? applied.result : null;
}

// 화면의 시험 버튼 — 저장하는 것이 없어 카드 없이 돈다. 조건 시험이 돌지 못했으면(SQL 오류 등) web_quvi 의 REST 처럼 그 까닭으로 reject.
function test(name, body) {
    var args = { area: CONDITIONS, op: 'test', test: name, values: pick(body, DEFINITION) };
    return write('EditQuFeed', args, { fork: false }).then(decided).then(function (out) {
        var result = out && out.result;
        if (result && result.ran === false) throw new Error(result.failure || 'The condition did not run.');
        return result;
    });
}

// view folders 의 `{ folders: [{ id, name, itemIds }] }` → web_quvi 폴더 API 의 `{ folders: [{ id, name }], assign: { 항목 → 폴더 } }`.
function folderState(body) {
    var assign = {};
    var folders = ((body && body.folders) || []).map(function (f) {
        (f.itemIds || []).forEach(function (itemId) { assign[itemId] = f.id; });
        return { id: f.id, name: f.name };
    });
    return { folders: folders, assign: assign };
}

// web_quvi `/saved-sql` 의 한 줄 — 본문·주인·때는 채팅 화면의 ListSavedSql 이 주고(영역의 savedSql 은 한 줄로 잘린 본문이다), 돌 DB
// Source 는 영역의 savedSql 이 준다. 둘 다 같은 사람이 보는 저장된 SQL 목록이다.
function savedSql() {
    return Promise.all([screenData('ListSavedSql', {}), areaValue(CONDITIONS)]).then(function (both) {
        var sources = new Map(((both[1] && both[1].savedSql) || []).map(function (s) { return [String(s.id), s.universeSourceId]; }));
        return ((both[0] && both[0].items) || []).map(function (s) {
            var source = sources.get(String(s.id));
            return {
                id: s.id, title: s.title, sql: s.sql, universeSourceId: source == null ? null : source, shared: !!s.shared, mine: !!s.mine,
                ownerName: s.sharedBy || null, createdAt: s.createdAt || null, updatedAt: s.updatedAt || null
            };
        });
    });
}

function folders(method, path, body) {
    var m;
    if (method === 'GET' && path === '') {
        return bodyOf('ReadQuFeed', { area: CONDITIONS, view: 'folders' }).then(folderState);
    }
    if (method !== 'POST') return null;
    if (path === '') return edit(CONDITIONS, 'createFolder', null, { name: body.name }).then(function (a) { return folderState(resultOf(a)); });
    if (path === '/assign') {
        var values = { itemIds: [body.itemId] };
        if (body.folderId) values.folderId = body.folderId;
        return edit(CONDITIONS, 'placeInFolder', null, values).then(function (a) {
            if (a.refused && a.refused.length) throw new Error(a.refusedReason || a.message || 'Not placed.');
            return folderState(resultOf(a));
        });
    }
    if ((m = /^\/([^/]+)\/delete$/.exec(path))) {
        return edit(CONDITIONS, 'deleteFolder', decodeURIComponent(m[1])).then(function (a) { return folderState(resultOf(a)); });
    }
    if ((m = /^\/([^/]+)$/.exec(path))) {
        return edit(CONDITIONS, 'renameFolder', decodeURIComponent(m[1]), { name: body.name })
            .then(function (a) { return folderState(resultOf(a)); });
    }
    return null;
}

function route(method, path, body) {
    var m;
    if (path.indexOf('/folders') === 0) return folders(method, path.slice('/folders'.length), body);
    if (method === 'GET') {
        if (path === '/conditions') return areaValue(CONDITIONS);
        if (path === '/subscriptions') return areaValue(SUBSCRIPTIONS).then(function (v) { return v.subscriptions || []; });
        if (path === '/recipients') return areaValue(SUBSCRIPTIONS).then(function (v) { return v.recipients || []; });
        if (path === '/saved-sql') return savedSql();
        return null;
    }
    if (method !== 'POST') return null;
    if (path === '/preview') return test('preview', body);
    if (path === '/test') return test('query', body);
    if (path === '/conditions') return edit(CONDITIONS, 'add', null, pick(body, DEFINITION.concat(['memo']))).then(resultOf);
    if ((m = /^\/conditions\/([^/]+)\/enabled$/.exec(path))) {
        return edit(CONDITIONS, body.enabled ? 'enable' : 'disable', decodeURIComponent(m[1])).then(resultOf);
    }
    if ((m = /^\/conditions\/([^/]+)\/delete$/.exec(path))) return edit(CONDITIONS, 'delete', decodeURIComponent(m[1])).then(resultOf);
    if ((m = /^\/conditions\/([^/]+)\/revisions\/(\d+)\/(approve|reject)$/.exec(path))) {
        var decision = { revision: Number(m[2]) };
        if (m[3] === 'reject' && body.note) decision.note = body.note;
        return edit(CONDITIONS, m[3], decodeURIComponent(m[1]), decision).then(resultOf);
    }
    if ((m = /^\/conditions\/([^/]+)$/.exec(path))) {
        var asked = pick(body, DEFINITION.filter(function (k) { return k !== 'enabled'; }).concat(['memo']));
        return edit(CONDITIONS, 'update', decodeURIComponent(m[1]), asked).then(resultOf);
    }
    if (path === '/subscriptions') {
        return edit(SUBSCRIPTIONS, 'add', null, { conditionId: body.conditionId, arguments: body.arguments || {}, recipient: body.recipient })
            .then(resultOf);
    }
    if ((m = /^\/subscriptions\/([^/]+)\/delete$/.exec(path))) return edit(SUBSCRIPTIONS, 'delete', decodeURIComponent(m[1])).then(resultOf);
    return null;
}

function call(method, base, path, body) {
    var at = (base + path).replace(/^\/api\/mcp-event/, '');
    return Promise.resolve().then(function () {
        var answer = route(method, at, body || {});
        if (answer === null) throw new Error('No tool answers ' + method + ' /api/mcp-event' + at);
        return answer;
    });
}

/** web_quvi ops-common 의 createApi 와 같은 손잡이 — base 는 `/api/mcp-event` 와 그 아래(`/api/mcp-event/folders`). */
export function createApi(base) {
    return {
        get: function (path) { return call('GET', base, path); },
        post: function (path, body) { return call('POST', base, path, body); }
    };
}

/** 이 배포에서 MCP Event 가 켜져 있는가 — 꺼진 배포의 ReadQuFeed 는 영역 목록에 eventConditions 를 싣지 않는다. */
export function mcpEventAvailable() {
    return read('ReadQuFeed', {}).then(function (out) {
        var areas = (out && out.data && out.data.areas) || [];
        return areas.some(function (a) { return a && a.area === CONDITIONS; });
    }, function () { return false; });
}
