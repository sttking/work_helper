/**
 * MCP Servers 화면의 길 — web_quvi 화면이 부르던 `/api/admin/mcp-servers/*` 를 주소·method·본문 그대로 받아 도구로 보내고, web_quvi
 * REST 가 주던 `data` 모양(quvi-data 의 ServerView·VersionDetail 등)으로 돌려준다. 화면 사본은 web_quvi 처럼 apiGet·apiPost 를 부르고
 * 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 목록(OAuth callback 주소 포함)·상세(MCP Server Version 마다의 정의 전부 포함)·쓰기는 ReadResources·EditResources area mcpServers 이고,
 * 저장 전 시험(연결·server.json 읽어 보기·본문 미리보기)은 그 area 의 op test 다 — 에이전트가 쓰는 도구 그대로다. 쓰기는 부를 때마다
 * 호스트와 서버가 사람에게 묻고, 사람이 물리면 그 말로 reject 한다. 비밀(OAuth client secret, Webhook 비밀 헤더 값)은 이 문서를 지나지
 * 않는다 — 화면이 받은 값은 버리고 표식(`{ secret: true }`)만 보내 카드에서 사람이 친다. Tool Policy·Universe 목록은 MCP Gateway 의
 * 길(core/mcp-gateway-api.js)이다.
 */
import { write, bodyOf, decided } from './sl-api.js';
import { apiGet as gatewayGet } from './mcp-gateway-api.js';

var AREA = 'mcpServers';
var SECRET = { secret: true };
// 상세 한 번에 판이 부르는 셋(상세·쓰는 곳·tool)이 함께 실려 온다 — 상세를 읽은 바로 뒤의 쓰는 곳·tool 은 그 읽기를 쓴다. 쓰기는 비운다.
var DETAIL_FRESH_MS = 3000;

var approvalRequired = null;
var detailCache = new Map();

function head(h, status) {
    if (!h) return null;
    return {
        revision: h.revision, kind: h.kind, status: status, version: h.version == null ? null : h.version,
        memo: h.memo == null ? null : h.memo, requestedBy: h.requestedBy == null ? null : h.requestedBy,
        requestedAt: h.requestedAt == null ? null : h.requestedAt,
        decidedBy: null, decidedAt: null, decisionNote: null, untracked: false, mine: !!h.mine
    };
}

/** 영역의 행 → quvi-data ServerView. 영역에 없는 것(updatedAt)은 null 이다. */
export function serverView(row, approval) {
    var webhook = row.kind === 'webhook';
    return {
        id: Number(row.id),
        alias: row.alias,
        name: row.name,
        title: row.title == null ? null : row.title,
        description: row.description,
        endpoint: webhook ? row.url : row.endpoint,
        authMode: webhook ? null : (row.authMode || 'NONE'),
        oauthIssuer: row.oauthIssuer || null,
        oauthClientId: row.oauthClientId || null,
        oauthScopes: row.oauthScopes || null,
        oauthClientSecretSet: !!row.oauthClientSecretSet,
        enabled: !!row.enabled,
        updatedAt: null,
        state: row.state,
        active: head(row.inUse, 'ACTIVE'),
        pending: head(row.pending, 'PENDING'),
        serverJson: row.serverJson == null ? null : row.serverJson,
        approvalRequired: !!approval,
        webhook: webhook,
        webhookDefinition: webhook ? { name: row.name, description: row.description, url: row.url,
            headers: row.headers || [], bodyTemplate: row.bodyTemplate } : null,
        storedSecretHeaders: row.secretHeadersStored || []
    };
}

function catalogValue() {
    return bodyOf('ReadResources', { area: AREA }).then(function (body) {
        var value = (body && body.value) || {};
        approvalRequired = !!value.approvalRequired;
        return value;
    });
}

function approval() {
    return approvalRequired === null ? catalogValue().then(function () { return approvalRequired; }) : Promise.resolve(approvalRequired);
}

function catalog() {
    return catalogValue().then(function (value) {
        return { approvalRequired: !!value.approvalRequired, oauthCallbackUrl: value.oauthCallbackUrl || null,
            servers: (value.servers || []).map(function (row) { return serverView(row, value.approvalRequired); }) };
    });
}

function detailOf(id, fresh) {
    var key = String(id);
    var kept = detailCache.get(key);
    if (!fresh && kept && Date.now() - kept.at < DETAIL_FRESH_MS) return kept.promise;
    var promise = bodyOf('ReadResources', { area: AREA, id: key }).then(function (body) { return body.detail; });
    detailCache.set(key, { at: Date.now(), promise: promise });
    promise.catch(function () { detailCache.delete(key); });
    return promise;
}

function detail(id) {
    return Promise.all([detailOf(id, true), approval()]).then(function (both) { return serverView(both[0], both[1]); });
}

// 영역의 이력 한 줄 → quvi-data VersionDetail `{ head, serverJson, alias, authMode, oauth…, webhook }`.
function versionDetail(v) {
    return {
        head: {
            revision: v.revision, kind: v.kind, status: v.status, version: v.version == null ? null : v.version,
            memo: v.memo == null ? null : v.memo, requestedBy: v.requestedBy == null ? null : v.requestedBy,
            requestedAt: v.requestedAt == null ? null : v.requestedAt, decidedBy: v.decidedBy == null ? null : v.decidedBy,
            decidedAt: v.decidedAt == null ? null : v.decidedAt, decisionNote: v.note == null ? null : v.note,
            untracked: !!v.untracked, mine: !!v.mine
        },
        serverJson: v.serverJson == null ? null : v.serverJson,
        alias: v.alias,
        authMode: v.authMode == null ? null : v.authMode,
        oauthIssuer: v.oauthIssuer == null ? null : v.oauthIssuer,
        oauthClientId: v.oauthClientId == null ? null : v.oauthClientId,
        oauthScopes: v.oauthScopes == null ? null : v.oauthScopes,
        webhook: v.webhook == null ? null : v.webhook
    };
}

// 판은 상세와 이력을 함께 부른다 — 같은 한 번의 읽기를 쓴다.
function versions(id) {
    return detailOf(id).then(function (d) { return (d.versions || []).map(versionDetail); });
}

function usages(id) {
    return detailOf(id).then(function (d) { return d.usages || []; });
}

function tools(id) {
    return detailOf(id).then(function (d) {
        var t = d.tools || {};
        return { registered: t.registered || 0, skipped: t.skipped || [] };
    });
}

// ===== 쓰기 =====

/** EditResources 한 번 — 사람이 카드에서 고른 뒤의 영역 결과(apply 가 돌려준 것). 시험(op test)은 카드 없이 바로 답한다. */
function edit(op, id, values, test) {
    var args = { area: AREA, op: op };
    if (test) args.test = test;
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    detailCache.clear();
    return write('EditResources', args, { fork: false }).then(function (out) {
        if (op === 'test') return out && out.result;
        var applied = decided(out);
        return applied && typeof applied === 'object' && Object.prototype.hasOwnProperty.call(applied, 'result') ? applied.result : applied;
    });
}

// 화면이 보낸 빈 칸은 싣지 않는다 — 영역은 빈 글을 「지운다」로 읽는다.
function given(values, keys) {
    var out = {};
    keys.forEach(function (k) {
        var v = values[k];
        if (v !== undefined && v !== null && v !== '') out[k] = v;
    });
    return out;
}

var MCP_FIELDS = ['serverJson', 'name', 'version', 'description', 'endpoint', 'alias', 'authMode', 'oauthIssuer', 'oauthClientId',
    'oauthScopes', 'memo'];
var MCP_UPDATE_FIELDS = ['serverJson', 'alias', 'authMode', 'oauthIssuer', 'oauthClientId', 'oauthScopes', 'memo'];

// web_quvi 의 Webhook 요청 본문 `{ alias, memo, webhook: { name, description, url, bodyTemplate, headers } }` → 영역의 칸. 비밀 헤더는
// 이름과 표식만 간다 — 값은 MCP Server Version 에 실리지 않는다.
function webhookValues(body) {
    var w = body.webhook || {};
    var values = given({ alias: body.alias, memo: body.memo, name: w.name, description: w.description, url: w.url,
        bodyTemplate: w.bodyTemplate }, ['alias', 'memo', 'name', 'description', 'url', 'bodyTemplate']);
    values.headers = (w.headers || []).filter(function (h) { return h && h.name; }).map(function (h) {
        return h.secret ? { name: h.name, secret: true } : { name: h.name, value: h.value == null ? '' : h.value };
    });
    return values;
}

// 지웠으면(거둔 등록·승인된 삭제) 영역은 `{ id, deleted }` 를 준다 — web_quvi 는 null 이었다.
function viewOrGone(row) {
    if (!row || row.deleted) return null;
    return approval().then(function (a) { return serverView(row, a); });
}

function register(body) {
    var values = body.webhook ? Object.assign({ kind: 'webhook' }, webhookValues(body))
        : Object.assign({ kind: 'mcpServer' }, given(body, MCP_FIELDS));
    return edit('add', null, values).then(viewOrGone);
}

function update(id, body) {
    var values = body.webhook ? webhookValues(body) : given(body, MCP_UPDATE_FIELDS);
    return edit('update', id, values).then(viewOrGone);
}

/**
 * 지난 MCP Server Version 으로 되돌리기 — 영역에는 그 단추가 없어 그 Version 의 정의를 새 MCP Server Version 으로 요청한다(update).
 * 승인 흐름과 남는 정의는 web_quvi 의 되돌리기와 같고, 이력에 「어느 것에서 되돌렸나」 표시가 서지 않는다.
 */
function restore(id, revision) {
    return versions(id).then(function (list) {
        var v = list.find(function (x) { return x.head && x.head.revision === revision; });
        if (!v) throw new Error('r' + revision + ' is not in the MCP Server Version history');
        var body = v.webhook
            ? { alias: v.alias, webhook: v.webhook }
            : { serverJson: v.serverJson, alias: v.alias, authMode: v.authMode || 'NONE', oauthIssuer: v.oauthIssuer,
                oauthClientId: v.oauthClientId, oauthScopes: v.oauthScopes };
        return update(id, body);
    });
}

// 저장 전 값의 연결 시험 — 영역은 server.json 이나 Endpoint·Alias·이름만 받는다(시험은 OAuth 자격 없이 붙는다).
function testDraft(body) {
    return edit('test', null, given(body, ['serverJson', 'name', 'endpoint', 'alias']), 'connection');
}

function refresh(id) {
    return edit('run', id).then(function (r) {
        if (!r || r.refreshed === false) throw new Error((r && r.error) || 'tools/list failed');
        var t = r.tools || {};
        return { registered: t.registered || 0, skipped: t.skipped || [] };
    });
}

// 비밀 헤더 하나에 카드 한 장 — 영역은 한 번에 하나를 받는다. 앞의 것이 물려지면 뒤의 것도 묻지 않는다.
function webhookSecrets(id, body) {
    return (body.secrets || []).reduce(function (prev, s) {
        return prev.then(function () { return edit('update', id, { secretHeaderName: s.name, secretHeaderValue: SECRET }); });
    }, Promise.resolve()).then(function () { return null; });
}

function preview(body) {
    return edit('test', null, { serverJson: body.serverJson || '' }, 'serverJson');
}

function webhookPreview(body) {
    return edit('test', null, { bodyTemplate: body.bodyTemplate || '' }, 'webhookPreview').then(function (r) {
        return { body: r && r.body != null ? r.body : null, error: r && r.error ? r.error : null };
    });
}

// ===== 주소 → 도구 =====

function route(method, path, body) {
    var bare = path.split('?')[0];
    if (bare === '/universes' || bare.indexOf('/mcp-gateway/') === 0) {
        return method === 'GET' ? gatewayGet(path) : Promise.reject(new Error('No tool for POST ' + path));
    }
    var m;
    if (method === 'GET') {
        if (bare === '/mcp-servers') return catalog();
        if ((m = /^\/mcp-servers\/(\d+)$/.exec(bare))) return detail(m[1]);
        if ((m = /^\/mcp-servers\/(\d+)\/versions$/.exec(bare))) return versions(m[1]);
        if ((m = /^\/mcp-servers\/(\d+)\/webhook-usages$/.exec(bare))) return usages(m[1]);
        if ((m = /^\/mcp-servers\/(\d+)\/tools$/.exec(bare))) return tools(m[1]);
    } else {
        var b = body || {};
        if (bare === '/mcp-servers') return register(b);
        if (bare === '/mcp-servers/server-json/preview') return preview(b);
        if (bare === '/mcp-servers/test') return testDraft(b);
        if (bare === '/mcp-servers/webhook-preview') return webhookPreview(b);
        if ((m = /^\/mcp-servers\/(\d+)$/.exec(bare))) return update(m[1], b);
        if ((m = /^\/mcp-servers\/(\d+)\/versions\/(\d+)\/approve$/.exec(bare))) {
            return edit('approve', m[1], { revision: Number(m[2]) }).then(viewOrGone);
        }
        if ((m = /^\/mcp-servers\/(\d+)\/versions\/(\d+)\/reject$/.exec(bare))) {
            return edit('reject', m[1], given({ revision: Number(m[2]), note: b.note }, ['revision', 'note'])).then(viewOrGone);
        }
        if ((m = /^\/mcp-servers\/(\d+)\/versions\/(\d+)\/restore$/.exec(bare))) return restore(m[1], Number(m[2]));
        if ((m = /^\/mcp-servers\/(\d+)\/enabled$/.exec(bare))) return edit(b.enabled ? 'enable' : 'disable', m[1]).then(viewOrGone);
        if ((m = /^\/mcp-servers\/(\d+)\/delete$/.exec(bare))) return edit('delete', m[1]).then(viewOrGone);
        if ((m = /^\/mcp-servers\/(\d+)\/oauth-secret$/.exec(bare))) {
            return edit('update', m[1], { oauthClientSecret: SECRET }).then(function () { return null; });
        }
        if ((m = /^\/mcp-servers\/(\d+)\/webhook-secrets$/.exec(bare))) return webhookSecrets(m[1], b);
        if ((m = /^\/mcp-servers\/(\d+)\/test$/.exec(bare))) return edit('test', m[1], null, 'connection');
        if ((m = /^\/mcp-servers\/(\d+)\/webhook-test$/.exec(bare))) return edit('send', m[1]);
        if ((m = /^\/mcp-servers\/(\d+)\/refresh$/.exec(bare))) return refresh(m[1]);
    }
    return Promise.reject(new Error('No tool for ' + method + ' ' + path));
}

/** web_quvi ops-common `apiGet` — path 는 `/api/admin` 뒤의 것. */
export function apiGet(path) {
    return route('GET', path);
}

/** web_quvi ops-common `apiPost`. */
export function apiPost(path, body) {
    return route('POST', path, body);
}
