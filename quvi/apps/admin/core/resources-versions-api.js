/**
 * Resources Version 화면의 길 — web_quvi 화면이 부르던 `/api/admin/resources-versions*` 를 호스트를 거친 도구로 보내고 web_quvi 의 REST 가
 * 주던 `data` 모양으로 돌려준다.
 *
 * 읽기는 operator tool ReadResources 의 area resourcesVersions, view history 하나다 — 거르기에 at 이 없으면 기록 목록, 있으면 한 시점의
 * 모습이고, 그 view 의 몸이 그 data 다(시점의 모습은 items 에 싸여 온다). 되돌리기는 web_quvi 의 POST `/{id}/restore` 한 주소 대신 그 항목을 고치는 편집 도구의 restore 다(Assignment Condition 은
 * EditUniverses, 그 밖은 EditResources 의 그 영역) — 부를 때마다 호스트와 서버가 사람에게 카드로 묻고, 사람이 물리면 그 말로 reject 한다.
 * 도구가 거절하면 그 말을 message 로 단 Error 다.
 */
import { bodyOf, write, decided } from './sl-api.js';

// 항목의 종류 → 그 항목을 고치는 EditResources 영역(quvi-data 의 ResourcesVersionPart). 되돌릴 수 없는 종류(UNIVERSE·API_KEY·
// PIPELINE)는 없다 — 서버가 restorable false 로 주어 단추가 서지 않는다.
var RESTORE_AREA = {
    TABLE_OWNER: 'tableOwners',
    DB_SOURCE: 'dbSources',
    EXECUTE_AS: 'dbSourceExecuteAs',
    WRITES: 'dbSourceWrites',
    MCP_SERVER: 'mcpServers',
    TOOL_POLICY: 'mcpGatewayToolPolicies',
    TOOL_POLICY_DEFAULT: 'mcpGatewayToolPolicies',
    GUARDRAIL_RULE: 'mcpGuardrail',
    GUARDRAIL_MODE: 'mcpGuardrail',
    ATTRIBUTE_MAPPING: 'attributeMapping'
};

// 화면은 빈 조건을 주소에 싣지 않는다 — 도구에도 싣지 않는다.
function present(params) {
    var out = {};
    Object.keys(params || {}).forEach(function (k) {
        var v = params[k];
        if (v !== '' && v != null) out[k] = v;
    });
    return out;
}

function history(filters) {
    return bodyOf('ReadResources', { area: 'resourcesVersions', view: 'history', filters: filters });
}

export var ResourcesVersionsAPI = {
    /**
     * web_quvi `GET /resources-versions?…` — params 는 그 query 의 값들(group·q·actor·from·to·sort·page·size). 글 거르기는 view 에서
     * text 다.
     */
    list: function (params) {
        var filters = present(params);
        if (Object.prototype.hasOwnProperty.call(filters, 'q')) {
            filters.text = filters.q;
            delete filters.q;
        }
        return history(filters);
    },

    /** web_quvi `GET /resources-versions/state?at&group` — view 는 목록을 items 에 싸서 주므로 배열로 푼다. */
    state: function (at, group) {
        return history(present({ at: at, group: group })).then(function (body) { return (body && body.items) || []; });
    },

    /**
     * web_quvi `POST /resources-versions/{id}/restore` — 기록 한 건(entry)의 종류로 그 항목의 편집 도구를 고른다. → 사람이 카드에서 고른
     * 뒤의 답 `{ message, entryId, warnings? }`(warnings 는 그 저장이 남긴 경고 코드, web_quvi REST 의 data 의 것).
     */
    restore: function (entry) {
        if (entry.kind === 'UNIVERSE_ASSIGNMENT') {
            return write('EditUniverses', { op: 'assignmentCondition', universeId: entry.universeId, entryId: entry.id }, { fork: false })
                .then(decided);
        }
        var area = RESTORE_AREA[entry.kind];
        if (!area) return Promise.reject(new Error('Resources Version of ' + entry.kind + ' cannot be restored'));
        return write('EditResources', { area: area, op: 'restore', id: entry.id }, { fork: false }).then(decided);
    }
};
