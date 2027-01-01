/**
 * Analysis Evidence 화면과 사람 이름의 읽기 — web_quvi 의 `apiGet(…)` 를 같은 이름·같은 반환 모양으로. 길은 core/sl-api.js 와 같다:
 * 호스트에 `tools/call` 을 보내고 `structuredContent` 를 풀며, 거절은 그 말을 단 Error 로 reject 한다.
 *
 * 계약: Analysis Evidence 는 부른 사람의 Universe 의 것이다. 읽기는 에이전트도 쓰는 ListTables 의 area analysisEvidence view 다.
 */
import { callTool } from '../host.js';
import { read, bodyOf } from './sl-api.js';

// 빈 값은 보내지 않는다 — web_quvi 가 주소에 빈 조건을 싣지 않는 것과 같다.
function present(params) {
    var args = {};
    Object.keys(params || {}).forEach(function (k) {
        var v = params[k];
        if (v !== '' && v != null) args[k] = v;
    });
    return args;
}

// operator tool(앱 도구가 아닌 것)의 결과는 operator tool 봉투({ success, data })째 온다.
function botData(name, args) {
    return read(name, args).then(function (envelope) {
        if (!envelope || !envelope.data) throw new Error(name + ' returned no data');
        return envelope.data;
    });
}

// 설정 영역의 몸. 길면 bodyText 창으로 잘려 오므로(창 하나 12,000자) nextOffset 을 따라 이어 읽고 이어 붙여 푼다 — users 는 계정이
// 많으면 한 창을 넘긴다. 창이 MAX_WINDOWS 를 넘거나 이어 붙인 글이 JSON 이 아니면 null.
var MAX_WINDOWS = 20;
function areaBody(name, area) {
    var text = '';
    function next(offset, left) {
        var args = { area: area };
        if (offset) args.offset = offset;
        return botData(name, args).then(function (data) {
            if (data.body !== undefined) return data.body;
            if (typeof data.bodyText !== 'string') return null;
            text += data.bodyText;
            if (data.nextOffset != null) return left > 1 ? next(data.nextOffset, left - 1) : null;
            try { return JSON.parse(text); } catch (e) { return null; }
        });
    }
    return next(0, MAX_WINDOWS);
}

// web_quvi 화면의 조건 이름 → 도구의 인자 이름. Universe 는 고르지 않는다 — 도구는 부른 사람의 Universe 를 읽는다.
function evidenceArgs(filters, extra) {
    var f = filters || {};
    return present(Object.assign({
        from: f.from, to: f.to, askedBy: f.userId, exactUser: f.exactUser === 'true' || f.exactUser === true ? true : null,
        channel: f.channel
    }, extra));
}

export const AnalysisEvidenceAPI = {
    // GET /analysis-evidence/summary → { table, fragments, totalElements, scanned, truncated }
    summary: function (table, filters) {
        return bodyOf('ListTables', { area: 'analysisEvidence', view: 'summary',
            filters: evidenceArgs(filters, { table: table }) });
    },
    // GET /analysis-evidence/records → { rows, page, size, totalElements, totalPages, sort }
    records: function (kind, key, filters, paging) {
        var p = paging || {};
        return bodyOf('ListTables', { area: 'analysisEvidence', view: 'records', filters: evidenceArgs(filters,
            { kind: kind, key: key, stage: (filters || {}).stage, sort: p.sort, page: p.page, size: p.size }) });
    }
};

// quvi-data 의 화면 도구(채팅 화면이 부르는 것)는 구조화된 결과 없이 봉투({ success, data })를 글로 준다 — 구조화된 결과가 오면 그것을,
// 아니면 글을 JSON 으로 읽고 봉투를 연다.
export async function screenData(name, args) {
    var result = await callTool(name, args || {});
    var text = ((result && result.content) || []).map(function (c) { return c && c.text; }).filter(Boolean).join('\n');
    if (!result || result.isError) throw new Error(text.trim() || name + ' failed');
    var out = result.structuredContent;
    if (out == null) {
        try { out = JSON.parse(text); } catch (e) { throw new Error(name + ' returned no JSON'); }
    }
    return out && typeof out === 'object' && 'success' in out && 'data' in out ? out.data : out;
}

export const PeopleAPI = {
    // GET /api/users 의 userId → userNm — 앱 도구가 없어 operator tool ReadResources 의 users 영역(Users 화면의 계정)의 value.users 에서
    // 읽는다(줄의 `id` 가 userId 다). 이름이 없는 줄은 뺀다 — web_quvi 와 같다. 몸을 다 읽지 못하면 reject 한다.
    names: function () {
        return areaBody('ReadResources', 'users').then(function (body) {
            var users = body && body.value && body.value.users;
            if (!Array.isArray(users)) throw new Error('ReadResources users returned no accounts');
            return new Map(users.filter(function (u) { return u && u.userNm; }).map(function (u) { return [u.id, u.userNm]; }));
        });
    }
};
