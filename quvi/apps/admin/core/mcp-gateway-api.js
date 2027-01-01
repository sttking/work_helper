/**
 * MCP Gateway 화면의 길 — web_quvi 화면이 `createApi('/api/admin')` 로 부르던 주소(`/mcp-gateway/…`·`/universes`)를 path·본문 그대로
 * 받아 operator tool 로 보내고, web_quvi REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼 apiGet·apiPost 를 부르고 그
 * 몸만 여기로 온다 — 필드 이름이 어긋나는 것은 화면이 아니라 여기서 맞춘다. MCP Server 판(Tool Policy 탭)도 같은 두 주소를 여기로 보낸다.
 *
 * 읽기는 ReadResources area(mcpGatewayToolPolicies·mcpGuardrail·mcpGuardrailEvents·linearProbes·linearProbeTemplates·mcpServers)와
 * ReadUniverses view universes, 호출 기록은 ReadAuditLog(actionPrefix), 쓰기는 EditResources 의 같은 area 다 — 쓰기는 부를 때마다 호스트와
 * 서버가 사람에게 묻고, 사람이 물리면 그 말로 reject 한다. Guardrail 시험은 area mcpGuardrail 의 op test 라 카드 없이 곧바로 답한다.
 *
 * 함정: 어느 도구도 답하지 않는 주소가 있다(로그인(OIDC) 카드 — web_quvi 자체의 설정, Probe Template 의 글) — 그 주소는
 * {@link answers} 가 false 이고, 부르면 그 말로 reject 한다. 화면은 부르기 전에 묻고 그 자리를 읽지 못한다고 그린다.
 */
import { write, bodyOf, decided, SemanticLayerAPI } from './sl-api.js';

var POLICIES = 'mcpGatewayToolPolicies';
var GUARDRAIL = 'mcpGuardrail';
var EVENTS = 'mcpGuardrailEvents';
var PROBES = 'linearProbes';
var TEMPLATES = 'linearProbeTemplates';
var SERVERS = 'mcpServers';
var EVENTS_SIZE = 50;
// ReadAuditLog 의 limit 상한 — 화면의 쪽 크기가 더 크면 이 만큼으로 줄인다.
var CALLS_LIMIT_MAX = 200;

// 도구가 없는 읽기 — 화면은 answers() 로 먼저 묻는다.
var UNANSWERED = [
    /^\/mcp-gateway\/login$/,
    /^\/mcp-gateway\/guardrail\/linear-probe\/examples\/[^/]+$/
];

function noTool() {
    return new Error(I18n.t('resources.gateway.noTool'));
}

function areaValue(area) {
    return bodyOf('ReadResources', { area: area }).then(function (body) {
        if (!body || !Object.prototype.hasOwnProperty.call(body, 'value')) throw new Error('ReadResources ' + area + ' returned no value');
        return body.value;
    });
}

/** 영역의 버튼·저장 하나 — 사람이 카드에서 고른 뒤의 답에서 영역 apply 의 값을 꺼낸다(없으면 null). */
function edit(area, op, id, values) {
    var args = { area: area, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditResources', args, { fork: false }).then(decided).then(function (applied) {
        if (applied && typeof applied === 'object' && Object.prototype.hasOwnProperty.call(applied, 'result')) return applied.result;
        return null;
    });
}

// ===== Tool Policy =====

// 영역의 줄은 tool 이름을 id 로 든다 — web_quvi 의 줄은 name 이다.
function toolRow(row) {
    var out = Object.assign({}, row, { name: row.id });
    delete out.id;
    return out;
}

// source 는 그 MCP Server(Alias)가 등록한 줄만 — quvi-data `toolPolicies(source)` 와 같이 정책만 남은 이름과 quvi 자체 tool 은 뺀다.
function toolPolicies(source) {
    return areaValue(POLICIES).then(function (value) {
        var tools = (value.tools || []).map(toolRow);
        if (source) tools = tools.filter(function (t) { return t.source === source && t.known; });
        return { defaultAllow: value.defaultAllow, tools: tools };
    });
}

// 영역의 쓰기는 고친 줄 하나만 돌려준다 — web_quvi 는 목록 전체를 받았다.
function policyEdit(op, id, values) {
    return edit(POLICIES, op, id, values).then(function () { return toolPolicies(null); });
}

// keepOnShow 는 싣지 않는다 — 영역이 화면과 같은 규칙으로 정한다(숨길 때 정책이 있었는가).
function putPolicy(tool, body) {
    return policyEdit('update', tool, {
        roles: body.roles || [],
        universeIds: body.universeIds || [],
        users: body.users || [],
        denyMessage: body.denyMessage == null ? '' : body.denyMessage,
        hidden: !!body.hidden
    });
}

function universes() {
    return bodyOf('ReadUniverses', { view: 'universes' }).then(function (list) {
        return (Array.isArray(list) ? list : []).map(function (u) { return { universeId: u.universeId, name: u.name }; });
    });
}

// ===== Guardrail =====

var RULE_FIELDS = ['direction', 'detector', 'action', 'enabled', 'tools', 'fields', 'limit', 'windowSeconds', 'patterns', 'label', 'kinds'];

// 영역의 규칙 줄은 `<층>:<규칙 id>` 와 규칙의 칸을 한 객체에 든다 — web_quvi 는 `{ id, rule, detections, falsePositives }` 다.
function ruleRow(layerName, row) {
    var rule = {};
    RULE_FIELDS.forEach(function (k) { rule[k] = row[k] === undefined ? null : row[k]; });
    var id = String(row.id);
    var prefix = layerName + ':';
    return { id: id.indexOf(prefix) === 0 ? id.slice(prefix.length) : id, rule: rule,
        detections: row.detections || 0, falsePositives: row.falsePositives || 0 };
}

function layerOf(layerName, v, universeId) {
    if (!v) return null;
    return { universeId: universeId, universeName: v.universeName == null ? null : v.universeName, mode: v.mode,
        editable: !!v.editable, rules: (v.rules || []).map(function (r) { return ruleRow(layerName, r); }) };
}

// 영역은 선 Universe 층의 번호를 싣지 않는다 — 화면은 번호로 층을 가르므로(없으면 배포 층) 연결이 선 Universe 의 번호를 단다.
function overviewOf(value) {
    var universe = value.universe ? SemanticLayerAPI.getUniverseId() : Promise.resolve(null);
    return universe.then(function (universeId) {
        return {
            deployment: layerOf('deployment', value.deployment, null),
            universe: layerOf('universe', value.universe, universeId),
            alwaysOn: value.alwaysOn || [],
            countDays: value.countDays
        };
    });
}

function guardrail() {
    return areaValue(GUARDRAIL).then(overviewOf);
}

function guardrailEdit(op, id, values) {
    return edit(GUARDRAIL, op, id, values).then(function (value) {
        return value ? overviewOf(value) : guardrail();
    });
}

function ruleValues(body) {
    var values = {};
    RULE_FIELDS.forEach(function (k) { if (body && Object.prototype.hasOwnProperty.call(body, k)) values[k] = body[k]; });
    return values;
}

// web_quvi 의 저장은 한 주소로 새 규칙과 고치기를 함께 받았다 — 영역은 add 와 update 가 따로라 그 층에 그 id 가 있는지 먼저 읽는다.
function putRule(layer, ruleId, body) {
    return areaValue(GUARDRAIL).then(function (value) {
        var held = value[layer];
        var exists = !!held && (held.rules || []).some(function (r) { return String(r.id) === layer + ':' + ruleId; });
        if (exists) return guardrailEdit('update', layer + ':' + ruleId, ruleValues(body));
        return guardrailEdit('add', null, Object.assign({ layer: layer, ruleId: ruleId }, ruleValues(body)));
    });
}

// 영역의 view 는 규칙을 `<층>:<규칙 id>` 하나로 받고 page 수를 싣지 않는다.
function events(q) {
    var size = numberOr(q.get('size'), EVENTS_SIZE);
    var filters = { page: numberOr(q.get('page'), 0), size: size };
    if (q.get('ruleId')) filters.rule = (q.get('layer') || 'deployment') + ':' + q.get('ruleId');
    return bodyOf('ReadResources', { area: EVENTS, view: 'events', filters: filters }).then(function (body) {
        var total = body.totalElements || 0;
        return { rows: body.rows || [], totalElements: total, totalPages: Math.ceil(total / (body.size || size)) };
    });
}

// 영역은 시험 문장을 values.testSentence 로 받는다 — Audit Log 가 그 이름의 값을 가린다(web_quvi 본문의 text). 시험은 카드 없이 곧바로 답한다.
function testSentence(body) {
    var values = { direction: body.direction, testSentence: body.text };
    if (body.tool) values.tool = body.tool;
    if (body.field) values.field = body.field;
    return write('EditResources', { area: GUARDRAIL, op: 'test', test: 'sentence', values: values }, { fork: false }).then(function (out) {
        if (!out || !Object.prototype.hasOwnProperty.call(out, 'result')) throw new Error('EditResources ' + GUARDRAIL + ' test returned no result');
        return out.result;
    });
}

// ===== 호출 기록 =====

// ReadAuditLog 는 이어진 같은 줄(Actor·Action·Allowed·Reason 이 같은)을 한 줄로 접어 준다 — web_quvi 의 이 표는 접지 않으므로 낱낱의 줄로 펼친다.
// 접힌 줄의 repeats 는 머리 줄 다음의 줄들이고 새것부터라, 펼쳐도 순서가 그대로다.
function callRows(lines) {
    var rows = [];
    (lines || []).forEach(function (line) {
        rows.push({ loggedAt: line.loggedAt, actor: line.actor, action: line.action, allowed: line.allowed,
            reason: line.reason == null ? null : line.reason, requestSummary: line.requestSummary == null ? null : line.requestSummary });
        (line.repeats || []).forEach(function (r) {
            rows.push({ loggedAt: r.loggedAt, actor: line.actor, action: line.action, allowed: line.allowed,
                reason: line.reason == null ? null : line.reason, requestSummary: r.requestSummary == null ? null : r.requestSummary });
        });
    });
    return rows;
}

// web_quvi 는 `tool.<이름>` 앞부분으로 거른 Audit Log 를 받았다 — 도구 호출의 줄은 읽기 줄이라 view all 로 읽는다.
function calls(q) {
    var size = Math.min(Math.max(numberOr(q.get('size'), 50), 1), CALLS_LIMIT_MAX);
    var args = { view: 'all', actionPrefix: q.get('actionPrefix') || 'tool.', page: Math.max(0, numberOr(q.get('page'), 0)), limit: size };
    ['actor', 'from', 'to'].forEach(function (k) { if (q.get(k)) args[k] = q.get(k); });
    if (q.get('allowed') === 'true' || q.get('allowed') === 'false') args.allowed = q.get('allowed') === 'true';
    return bodyOf('ReadAuditLog', args).then(function (body) {
        return { rows: callRows(body && body.lines), totalElements: (body && body.totalElements) || 0, totalPages: (body && body.totalPages) || 0 };
    });
}

// ===== 신원 연결 =====

// OAuth 로 이은 MCP Server 마다 사용자 수 — Webhook 은 대화의 tool 을 내지 않아 신원 연결이 없다.
function identity() {
    return areaValue(SERVERS).then(function (value) {
        return (value.servers || []).filter(function (s) { return s.kind !== 'webhook'; }).map(function (s) {
            return { id: Number(s.id), alias: s.alias, authMode: s.authMode, enabled: s.enabled !== false,
                oauthIssuer: s.oauthIssuer == null ? null : s.oauthIssuer, grantCount: s.grantCount || 0 };
        }).sort(function (a, b) { return a.id - b.id; });
    });
}

// ===== Linear Probe =====

function probesValue() {
    return areaValue(PROBES);
}

// 영역은 Probe Template 의 글을 싣지 않는다(preview 없음) — 라벨 거르기와 page 는 web_quvi 서버가 하던 대로 여기서 자른다.
function examples(q) {
    var label = (q.get('label') || '').trim();
    var page = Math.max(0, numberOr(q.get('page'), 0));
    var size = Math.min(Math.max(numberOr(q.get('size'), 50), 1), 200);
    return areaValue(TEMPLATES).then(function (value) {
        var all = value['Probe Templates'] || [];
        var hits = all.filter(function (t) {
            var labels = t.labels || [];
            if (!label) return true;
            return label === 'NONE' ? labels.length === 0 : labels.indexOf(label) >= 0;
        });
        var items = hits.slice(page * size, page * size + size).map(function (t) {
            return { id: t.id, source: t.source, labels: t.labels || [], placeholders: t.placeholders || [], preview: '', createdBy: t.createdBy };
        });
        return { items: items, total: hits.length, counts: value.counts || {}, fills: value.fills };
    });
}

// ===== 주소 → 도구 =====

function numberOr(v, fallback) {
    if (v === '' || v == null) return fallback;
    var n = Number(v);
    return isNaN(n) ? fallback : n;
}

function split(url) {
    var at = String(url).indexOf('?');
    return { path: at >= 0 ? String(url).slice(0, at) : String(url), q: new URLSearchParams(at >= 0 ? String(url).slice(at + 1) : '') };
}

/** 이 주소(path, query 없이도 된다)의 읽기에 답하는 도구가 있는가. */
export function answers(url) {
    var path = split(url).path;
    return !UNANSWERED.some(function (re) { return re.test(path); });
}

function routeGet(path, q) {
    if (path === '/mcp-gateway/tool-policies') return toolPolicies(q.get('source'));
    if (path === '/universes') return universes();
    if (path === '/audit-log') return calls(q);
    if (path === '/mcp-gateway/identity') return identity();
    if (path === '/mcp-gateway/guardrail') return guardrail();
    if (path === '/mcp-gateway/guardrail/events') return events(q);
    if (path === '/mcp-gateway/guardrail/linear-probes') return probesValue().then(function (v) { return v.probes || []; });
    if (path === '/mcp-gateway/guardrail/linear-probe/runs') return probesValue().then(function (v) { return v.runs || []; });
    if (path === '/mcp-gateway/guardrail/linear-probe/examples') return examples(q);
    return null;
}

function routePost(path, q, body) {
    var m;
    if (path === '/mcp-gateway/tool-policies/default') return policyEdit('set', null, { defaultAllow: body.defaultAllow });
    if ((m = /^\/mcp-gateway\/tool-policies\/(.+)\/delete$/.exec(path))) return policyEdit('delete', decodeURIComponent(m[1]));
    if ((m = /^\/mcp-gateway\/tool-policies\/(.+)$/.exec(path))) return putPolicy(decodeURIComponent(m[1]), body);
    var layer = q.get('layer');
    if (path === '/mcp-gateway/guardrail/test') return testSentence(body);
    if (path === '/mcp-gateway/guardrail/mode') return guardrailEdit('set', null, { layer: layer, mode: body.mode });
    if (path === '/mcp-gateway/guardrail/starter-rules') return guardrailEdit('add', null, { layer: layer, starterRules: true });
    if ((m = /^\/mcp-gateway\/guardrail\/rules\/(.+)\/delete$/.exec(path))) return guardrailEdit('delete', layer + ':' + decodeURIComponent(m[1]));
    if ((m = /^\/mcp-gateway\/guardrail\/rules\/(.+)$/.exec(path))) return putRule(layer, decodeURIComponent(m[1]), body);
    if ((m = /^\/mcp-gateway\/guardrail\/events\/(\d+)\/false-positive$/.exec(path))) {
        return edit(EVENTS, 'update', m[1], { falsePositive: !!body.falsePositive }).then(function (r) { return r || {}; });
    }
    if (path === '/mcp-gateway/guardrail/linear-probes/delete') return edit(PROBES, 'delete', q.get('model'));
    if (path === '/mcp-gateway/guardrail/linear-probe/runs') return edit(PROBES, 'run', null, { node: body.node });
    if ((m = /^\/mcp-gateway\/guardrail\/linear-probe\/runs\/(\d+)\/apply$/.exec(path))) return edit(PROBES, 'approve', m[1]);
    return null;
}

function route(method, url, body) {
    var parts = split(url);
    if (!answers(parts.path)) return Promise.reject(noTool());
    var out = method === 'GET' ? routeGet(parts.path, parts.q) : routePost(parts.path, parts.q, body || {});
    return out || Promise.reject(new Error('No tool answers ' + method + ' ' + parts.path));
}

/** web_quvi `apiGet` 의 자리 — path 는 `/api/admin` 뒤의 것. → web_quvi REST 의 `data`. */
export function apiGet(path) {
    return Promise.resolve().then(function () { return route('GET', path); });
}

/** web_quvi `apiPost` 의 자리. 거절은 서버(도구)의 말을 message 로 단 Error 다. */
export function apiPost(path, body) {
    return Promise.resolve().then(function () { return route('POST', path, body); });
}
