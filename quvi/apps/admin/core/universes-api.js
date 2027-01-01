/**
 * Universes 화면의 길 — web_quvi 화면이 부르던 `/api/admin/universes…`(와 그 화면이 여는 Semantic Layer 승인·Approval Rule 창의 것)를
 * 주소·본문 그대로 받아 operator tool 로 보내고, web_quvi 의 REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈은 web_quvi 처럼
 * apiGet·apiPost 를 부르고 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 ReadUniverses 의 view 와 ReadResources 의 영역(approvalRules·tableOwners·users), 쓰기는 EditUniverses·EditResources 다 — 쓰기는
 * 부를 때마다 호스트와 서버가 사람에게 묻고(카드), 사람이 물리면 그 말로 reject 한다. 도구가 거절하면 그 말을 message 로 단 Error 다.
 * Approval Rule·Semantic Table Owner 영역은 부른 사람이 선 Universe 의 것이다 — 화면도 그 둘을 자기 Universe 의 행에서만 연다.
 */
import { write, bodyOf, decided } from './sl-api.js';

function areaValue(area) {
    return bodyOf('ReadResources', { area: area }).then(function (body) {
        if (!body || !Object.prototype.hasOwnProperty.call(body, 'value')) throw new Error('ReadResources ' + area + ' returned no value');
        return body.value;
    });
}

function universes(view, args) {
    return bodyOf('ReadUniverses', Object.assign({ view: view }, args || {}));
}

function editUniverses(args) {
    return write('EditUniverses', args, { fork: false }).then(decided);
}

function editResources(area, op, id, values) {
    var args = { area: area, op: op };
    if (id != null) args.id = String(id);
    if (values && Object.keys(values).length) args.values = values;
    return write('EditResources', args, { fork: false }).then(decided);
}

// ===== Approval Rule — 영역의 줄(`id` 가 동작)을 web_quvi 의 { actions, rules, externalAvailable } 로 =====

function approvalState() {
    return areaValue('approvalRules').then(function (v) {
        var rows = (v && v.rules) || [];
        return {
            actions: rows.map(function (r) { return r.id; }),
            rules: rows.filter(function (r) { return r.set; }).map(function (r) {
                return { action: r.id, source: r.source, approverKind: r.approverKind, customRoleId: r.customRoleId,
                    customRoleName: r.customRoleName, maxDays: r.maxDays };
            }),
            externalAvailable: !!(v && v.externalAvailable),
            customRoles: (v && v.customRoles) || []
        };
    });
}

// 도구는 지금 값과 같은 칸만 보낸 저장을 거절한다 — 바뀐 칸만 보낸다. 다 같으면 web_quvi 의 저장처럼 아무 일 없이 끝난다.
function saveApprovalRule(body) {
    return approvalState().then(function (state) {
        var rule = state.rules.find(function (r) { return r.action === body.action; });
        var values = {};
        ['source', 'approverKind', 'customRoleId', 'maxDays'].forEach(function (k) {
            var before = rule ? rule[k] : undefined;
            if (rule && (before == null ? null : before) === (body[k] == null ? null : body[k])) return;
            if (!rule && body[k] == null) return;
            values[k] = body[k];
        });
        if (!Object.keys(values).length) return null;
        return editResources('approvalRules', 'update', body.action, values);
    });
}

// ===== Semantic Table Owner — 영역의 줄을 web_quvi 의 { tables } 로. 줄의 `id` 는 쓰기가 겨누는 좌표다 =====

function governance() {
    return areaValue('tableOwners').then(function (rows) {
        return {
            tables: (rows || []).map(function (r) {
                return { id: r.id, semanticTableName: r.semanticTableName, sourceId: r.universeSourceId, dbName: r.dbName,
                    schemaName: r.schemaName, tableName: r.tableName, owners: r.owners || [] };
            })
        };
    });
}

function saveTableOwners(body) {
    return governance().then(function (gov) {
        var table = gov.tables.find(function (t) {
            return String(t.sourceId) === String(body.sourceId) && (t.dbName || null) === (body.dbName || null)
                && (t.schemaName || null) === (body.schemaName || null) && t.tableName === body.tableName;
        });
        if (!table) throw new Error('No Semantic Table ' + body.tableName + ' in this Universe');
        return editResources('tableOwners', 'update', table.id, { owners: body.owners || [] });
    }).then(governance);
}

// ===== 사람 — web_quvi `/api/users` 의 { userId, userNm }. Users 화면의 계정(ReadResources users 영역)이다 =====

function people() {
    return areaValue('users').then(function (v) {
        var users = v && v.users;
        if (!Array.isArray(users)) throw new Error('ReadResources users returned no accounts');
        return users.map(function (u) { return { userId: u.id, userNm: u.userNm }; });
    });
}

// ===== 주소 → 도구 =====

function route(method, path, body) {
    var m;
    if (method === 'GET') {
        if (path === '/universes') return universes('universes');
        if (path === '/universes/assignment-conditions') return universes('assignmentConditions');
        // 조립에 고를 수 있는 DB Source — web_quvi 의 활성 DB Source 목록과 같은 매처다.
        if (path === '/db-sources') {
            return universes('dbSources').then(function (list) {
                return (Array.isArray(list) ? list : []).map(function (s) {
                    return { id: s.dbSourceId, label: s.label, dbType: s.dbType, connectionType: s.connectionType };
                });
            });
        }
        if ((m = /^\/universes\/(\d+)\/sources$/.exec(path))) {
            return universes('sources', { universeId: Number(m[1]) }).then(function (list) { return { dbSources: list || [] }; });
        }
        if (/^\/universes\/\d+\/approval-rules$/.test(path)) return approvalState();
        if (/^\/universes\/\d+\/sl-governance$/.test(path)) return governance();
        if (path === '/api/users') return people();
        if (path === '/api/custom-roles') return approvalState().then(function (s) { return s.customRoles; });
    } else if (method === 'POST') {
        if (path === '/universes') {
            return editUniverses({ op: 'assemble', name: body.name, dbSourceIds: body.dbConnectionIds || [] });
        }
        if ((m = /^\/universes\/(\d+)\/rename$/.exec(path))) return editUniverses({ op: 'rename', universeId: Number(m[1]), name: body.name });
        // 지워질 수를 세어 보이고 이름을 다시 치게 하는 것은 해체 카드다 — 도구는 화면이 넘긴 이름을 쓰지 않는다.
        if ((m = /^\/universes\/(\d+)\/delete$/.exec(path))) return editUniverses({ op: 'dissolve', universeId: Number(m[1]) });
        if (/^\/universes\/\d+\/approval-rules$/.test(path)) return saveApprovalRule(body);
        if ((m = /^\/universes\/\d+\/approval-rules\/([^/]+)\/delete$/.exec(path))) {
            return editResources('approvalRules', 'delete', decodeURIComponent(m[1]));
        }
        if (/^\/universes\/\d+\/table-owners$/.test(path)) return saveTableOwners(body);
    }
    return Promise.reject(new Error('No tool answers ' + method + ' ' + path));
}

/** web_quvi ops-common `apiGet` 의 자리 — `path` 는 web_quvi 화면이 부르던 `/api/admin` 아래 주소(사람·Custom Role 은 `/api/…`). */
export function apiGet(path) {
    var at = String(path).indexOf('?');
    return Promise.resolve().then(function () { return route('GET', at >= 0 ? String(path).slice(0, at) : String(path)); });
}

/** web_quvi ops-common `apiPost` 의 자리. */
export function apiPost(path, body) {
    return Promise.resolve().then(function () { return route('POST', String(path), body || {}); });
}
