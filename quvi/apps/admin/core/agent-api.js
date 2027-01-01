/**
 * Agent 화면의 길 — web_quvi 화면이 부르던 `/api/admin/agent/*`·`/decision-training/*`·`/decoding-rules/*`·`/column-profiles/*` 를
 * 주소·본문 그대로 받아 도구로 보내고, web_quvi 의 REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼 apiGet·apiPost 를
 * 부르고 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 에이전트도 쓰는 일반 도구의 view 다 — Node 배선·본문 목록·Tool Tuning 은 ListContexts 의 agentNodes·toolTuning 영역,
 * Decision Training 판은 ReadTraining, Decoding Rule 판과 Column Profile 은 ListDecodingRules. 그 view 는 화면의 REST 가 주던 값을
 * 그대로 몸(body)에 싣는다. 쓰기는 있는 편집 도구다 — prompt·tool·response format 의 본문은 EditContext·AddContext·DeleteContext, 배선·태그·Tool Tuning 은 그 설정 영역
 * (agentNodes·agentTags·toolTuning, 서버가 카드로 사람에게 묻는다), Decoding Rule 은 EditDecodingRules. operator tool 은 id 가 아니라
 * 이름으로 겨누므로 마지막으로 읽은 목록에서 id 의 이름을 찾는다. 도구는 연결이 선 Version 을 읽고 쓴다 — `versionId` 는 받기만 한다.
 *
 * 앱에 없는 것: Custom Context 탭의 읽기·쓰기(quring 의 Memory·Skill 화면이 옮겨 갔다)와 Column Profile 지금 수집(원본 DB 를 읽는
 * 실측이라 채팅의 일이다, QAP-I8). 그 주소는 여기서 답하지 않는다.
 */
import { write, bodyOf, decided } from './sl-api.js';

// 마지막으로 읽은 행 — 쓰기가 id 를 이름으로 옮기는 데 쓴다.
var rows = { prompt: [], tool: [], format: [], decodingRule: [], candidate: [] };

function remember(kind, list) {
    rows[kind] = Array.isArray(list) ? list : [];
    return list;
}

function rowOf(kind, id, idField) {
    var found = rows[kind].find(function (r) { return String(r[idField]) === String(id); });
    if (!found) throw new Error('No ' + kind + ' ' + id + ' was read on this screen — reload it.');
    return found;
}

function present(params) {
    var out = {};
    Object.keys(params).forEach(function (k) {
        var v = params[k];
        if (v !== '' && v != null) out[k] = v;
    });
    return out;
}

function intOrNull(v) {
    return v === '' || v == null ? null : Number(v);
}

// 설정 영역 하나의 카드 — 사람이 고른 뒤의 답(web_quvi REST 의 data 자리)을 돌려준다.
function areaEdit(area, op, id, values) {
    var args = { area: area, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditContext', args).then(decided);
}

function areaValue(area) {
    return bodyOf('ListContexts', { area: area }).then(function (body) {
        if (!body || !Object.prototype.hasOwnProperty.call(body, 'value')) throw new Error('ListContexts ' + area + ' returned no value');
        return body.value;
    });
}

// ===== Agent =====

// ListContexts area agentNodes 의 view 하나 — 몸이 그 화면 요청의 data 다.
function nodeView(view, filters) {
    var args = { area: 'agentNodes', view: view };
    if (filters && Object.keys(filters).length) args.filters = filters;
    return bodyOf('ListContexts', args);
}

function nodeContext(nodeType, q) {
    var filters = { nodeType: nodeType };
    ['systemPromptDescription', 'userPromptDescription', 'toolNames', 'residentTools'].forEach(function (k) {
        if (q.has(k)) filters[k] = q.get(k);
    });
    if (q.get('residentToolsDefault') === 'true') filters.residentToolsDefault = true;
    return nodeView('nodeContext', filters);
}

function training(view, args) {
    return bodyOf('ReadTraining', Object.assign({ view: view }, args || {}));
}

function decoding(view, args) {
    return bodyOf('ListDecodingRules', Object.assign({ view: view }, args || {}));
}

function asList(body) {
    return Array.isArray(body) ? body : [];
}

function toolTuning() {
    return areaValue('toolTuning').then(function (v) {
        return { descriptions: (v && v.descriptions) || {}, responses: (v && v.responses) || [] };
    });
}

// web_quvi 의 저장은 통째로 바꾼다 — 영역은 넘긴 tool 의 description 만 바꾸므로, 지운 tool 은 null 로 넘겨 바꿈을 걷는다.
function saveToolTuning(body) {
    return toolTuning().then(function (now) {
        var descriptions = Object.assign({}, (body && body.descriptions) || {});
        Object.keys(now.descriptions).forEach(function (tool) {
            if (!Object.prototype.hasOwnProperty.call(descriptions, tool)) descriptions[tool] = null;
        });
        return areaEdit('toolTuning', 'set', null, { descriptions: descriptions, responses: (body && body.responses) || [] });
    });
}

// 빈 patch 는 화면의 "켜기" 다(web_quvi AgentNodeConfigController — 행의 유무가 곧 켬/끔).
function saveNode(nodeType, patch) {
    if (!patch || !Object.keys(patch).length) return areaEdit('agentNodes', 'enable', nodeType);
    return areaEdit('agentNodes', 'update', nodeType, patch);
}

function savePrompt(id, body) {
    var row = rowOf('prompt', id, 'promptId');
    return write('EditContext', { type: 'prompt', name: row.name, description: row.description, content: body.content || '' });
}

function createPrompt(body) {
    return write('AddContext', { type: 'prompt', name: body.promptName, description: body.description || '', content: body.content || '' });
}

function deletePrompt(id) {
    var row = rowOf('prompt', id, 'promptId');
    return write('DeleteContext', { type: 'prompt', name: row.name, description: row.description });
}

// 도구는 바뀌지 않은 호출을 거절한다(NO_OP_EDIT) — 바뀐 칸만 싣는다.
function saveTool(id, body) {
    var row = rowOf('tool', id, 'id');
    var args = { type: 'tool', name: row.toolName };
    if (body.description != null && body.description !== (row.description || '')) args.description = body.description;
    if (body.parameters != null && body.parameters !== (row.parameters || '')) args.content = body.parameters;
    return write('EditContext', args);
}

function saveFormat(id, body) {
    var row = rowOf('format', id, 'id');
    return write('EditContext', { type: 'responseFormat', name: row.formatName, content: body.schema || '' });
}

function saveTags(kind, id, body) {
    var row = kind === 'prompt' ? rowOf('prompt', id, 'promptId') : rowOf('format', id, 'id');
    var key = kind === 'prompt' ? 'prompt:' + row.name : 'responseFormat:' + row.formatName;
    return areaEdit('agentTags', 'update', key, { agentTypes: (body && body.agentTypes) || [] });
}

// ===== Decoding Rule =====

var VALUE_PENALTY = 'VALUE_PENALTY';

function sameTarget(a, b) {
    if (!a || !b) return false;
    return ['universeSourceId', 'dbName', 'schemaName', 'tableName', 'columnName'].every(function (k) {
        return String(a[k] == null ? '' : a[k]) === String(b[k] == null ? '' : b[k]);
    });
}

// EditDecodingRules 는 column 을 Table.column(semantic 이름)으로 받는다 — 고른 target 을 후보 목록에서 찾는다. target 이 없으면 * 규칙이다.
function columnOfTarget(target) {
    if (!target) return '*';
    var found = rows.candidate.find(function (c) { return sameTarget(c.target, target); });
    if (!found || !found.semanticName) throw new Error(I18n.t('curation.dr.form.target.required'));
    return found.semanticName;
}

// 규칙의 이름 — ListDecodingRules 가 보이는 그대로(semantic 이름, 없으면 물리 이름, * 규칙은 *).
function columnOfRule(rule) {
    if (!rule.target) return '*';
    return rule.semanticName || rule.physicalName;
}

function strengthOf(params) {
    var s = params && params.strength;
    return s === '' || s == null ? null : Number(s);
}

function setsOf(params) {
    var s = params && params.sets;
    if (Array.isArray(s)) return s;
    return s ? String(s).split(',').map(function (x) { return x.trim(); }).filter(Boolean) : null;
}

function createRule(body) {
    var kind = body.kind || VALUE_PENALTY;
    var args = { op: 'add', kind: kind };
    if (kind === VALUE_PENALTY) args.column = columnOfTarget(body.target);
    var strength = strengthOf(body.params);
    if (strength != null) args.strength = strength;
    if (kind === 'CHARSET_PENALTY') args.sets = setsOf(body.params) || [];
    if (body.enabled === false) args.enabled = false;
    return write('EditDecodingRules', args);
}

function updateRule(id, body) {
    var rule = rowOf('decodingRule', id, 'id');
    var kind = rule.kind || VALUE_PENALTY;
    var args = { op: 'edit', kind: kind };
    if (kind === VALUE_PENALTY) args.column = columnOfRule(rule);
    var before = strengthOf(rule.params);
    var after = strengthOf(body.params);
    if (after != null && after !== before) args.strength = after;
    if (body.enabled != null && body.enabled !== (rule.enabled !== false)) args.enabled = body.enabled;
    if (kind === 'CHARSET_PENALTY') {
        var sets = setsOf(body.params);
        if (sets && sets.join(',') !== (setsOf(rule.params) || []).join(',')) args.sets = sets;
    }
    // 기본 강도를 끄는 쪽은 화면이 따르는 규칙을 이름으로 보이고 이미 물었다(confirmDefaultOff).
    if (kind === VALUE_PENALTY && args.column === '*' && args.enabled === false) args.stopFollowers = true;
    return write('EditDecodingRules', args);
}

function deleteRule(id) {
    var rule = rowOf('decodingRule', id, 'id');
    var kind = rule.kind || VALUE_PENALTY;
    var args = { op: 'delete', kind: kind };
    if (kind === VALUE_PENALTY) args.column = columnOfRule(rule);
    return write('EditDecodingRules', args);
}

// ===== 주소 → 도구 =====

function route(method, path, q, body) {
    var m;
    if (method === 'GET') {
        if (path === '/agent/nodes') return nodeView('nodes').then(asList);
        if ((m = /^\/agent\/nodes\/([^/]+)\/context$/.exec(path))) return nodeContext(decodeURIComponent(m[1]), q);
        if ((m = /^\/agent\/nodes\/([^/]+)$/.exec(path))) return nodeView('node', { nodeType: decodeURIComponent(m[1]) });
        if (path === '/agent/prompts') {
            return nodeView('prompts', present({ name: q.get('name') })).then(asList).then(function (l) { return remember('prompt', l); });
        }
        if (path === '/agent/tools') return nodeView('tools').then(asList).then(function (l) { return remember('tool', l); });
        if (path === '/agent/response-formats') {
            return nodeView('responseFormats').then(asList).then(function (l) { return remember('format', l); });
        }
        if (path === '/agent/tool-tuning') return toolTuning();
        if (path === '/settings') return nodeView('universeSetting');
        if (path === '/decision-training/nodes') return training('nodes').then(asList);
        if (path === '/decision-training/examples') {
            return training('trainingSet', present({ node: q.get('nodeType'), status: q.get('status'), answer: q.get('answer'),
                workflowId: q.get('workflowId'), page: intOrNull(q.get('page')), size: intOrNull(q.get('size')) }));
        }
        if ((m = /^\/decision-training\/examples\/(\d+)$/.exec(path))) return training('example', { id: Number(m[1]) });
        if (path === '/decision-training/runs') return training('runList', { node: q.get('nodeType') }).then(asList);
        if ((m = /^\/decision-training\/runs\/(\d+)$/.exec(path))) return training('runResult', { runId: Number(m[1]) });
        if (path === '/decision-training/heads') return training('headList', { node: q.get('nodeType') }).then(asList);
        if (path === '/decision-training/summary') return training('summary', { node: q.get('nodeType') });
        if (path === '/decoding-rules') return decoding('ruleRows').then(asList).then(function (l) { return remember('decodingRule', l); });
        if (path === '/decoding-rules/summary') return decoding('summary');
        if (path === '/decoding-rules/candidate-columns') {
            return decoding('candidateColumns').then(asList).then(function (l) { return remember('candidate', l); });
        }
        if (path === '/column-profiles') return decoding('profiles').then(asList);
        if ((m = /^\/column-profiles\/(\d+)\/values$/.exec(path))) {
            return decoding('profileValuePage', present({ profileId: Number(m[1]), query: q.get('query'),
                page: intOrNull(q.get('page')), limit: intOrNull(q.get('size')) }));
        }
        if (path === '/column-profiles/draft') {
            var target = present({ universeSourceId: intOrNull(q.get('universeSourceId')), dbName: q.get('dbName'),
                schemaName: q.get('schemaName'), tableName: q.get('tableName'), columnName: q.get('columnName') });
            return decoding('draftProfile', present({ target: target, ruleId: intOrNull(q.get('ruleId')) }));
        }
    } else if (method === 'POST') {
        if ((m = /^\/agent\/nodes\/([^/]+)\/delete$/.exec(path))) return areaEdit('agentNodes', 'disable', decodeURIComponent(m[1]));
        if ((m = /^\/agent\/nodes\/([^/]+)$/.exec(path))) return saveNode(decodeURIComponent(m[1]), body);
        if (path === '/agent/prompts') return createPrompt(body);
        if ((m = /^\/agent\/prompts\/(\d+)\/delete$/.exec(path))) return deletePrompt(m[1]);
        if ((m = /^\/agent\/prompts\/(\d+)\/agent-types$/.exec(path))) return saveTags('prompt', m[1], body);
        if ((m = /^\/agent\/prompts\/(\d+)$/.exec(path))) return savePrompt(m[1], body);
        if ((m = /^\/agent\/tools\/(\d+)$/.exec(path))) return saveTool(m[1], body);
        if (path === '/agent/tool-tuning') return saveToolTuning(body);
        if ((m = /^\/agent\/response-formats\/(\d+)\/agent-types$/.exec(path))) return saveTags('format', m[1], body);
        if ((m = /^\/agent\/response-formats\/(\d+)$/.exec(path))) return saveFormat(m[1], body);
        if (path === '/decoding-rules') return createRule(body);
        if ((m = /^\/decoding-rules\/(\d+)\/delete$/.exec(path))) return deleteRule(m[1]);
        if ((m = /^\/decoding-rules\/(\d+)$/.exec(path))) return updateRule(m[1], body);
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + path));
}

function split(url) {
    var s = String(url);
    var at = s.indexOf('?');
    return { path: at >= 0 ? s.slice(0, at) : s, q: new URLSearchParams(at >= 0 ? s.slice(at + 1) : '') };
}

/** web_quvi ops-common apiGet 의 자리 — `path` 는 web_quvi 화면이 `/api/admin` 아래로 부르던 주소. → web_quvi REST 의 `data`. */
export function apiGet(path) {
    var p = split(path);
    return Promise.resolve().then(function () { return route('GET', p.path, p.q, null); });
}

/** web_quvi ops-common apiPost 의 자리 — 본문이 없으면 `{}` 다. */
export function apiPost(path, body) {
    var p = split(path);
    return Promise.resolve().then(function () { return route('POST', p.path, p.q, body === undefined ? {} : body); });
}
