/**
 * Suggestions 화면의 길 — web_quvi 화면이 부르던 `/api/suggestions*`(와 빈 큐 안내의 `/api/admin/prospector/settings`)를 주소·본문
 * 그대로 받아 도구로 보내고, web_quvi 의 REST 가 주던 `data` 모양으로 돌려준다. 화면 모듈(operations/suggestions.js)은 web_quvi 처럼
 * 주소를 부르고 그 몸만 여기로 온다 — 모양이 어긋나는 것은 화면이 아니라 여기서 맞춘다.
 *
 * 읽기는 operator tool ListSuggestions 의 view 와 Prospector 기본값의 ReadProspector area prospector 다. 카드 앞 보기와 Gold SQL 실행 확인은
 * ReviewSuggestion 의 preview 이고, 반영·버림은 같은 도구가 세우는 카드다 — 호스트와 서버가 사람에게 [반영]·[버림]·[큐에 남김] 을
 * 묻고, 사람이 고른 것을 한다. 쪽(page·size)은 도구의 offset·limit 으로 옮기고, 도구가 준 목록은 web_quvi 의 쪽 모양으로 돌려준다.
 *
 * 계약: 도구는 연결이 선 Universe 와 Branch 를 읽고 쓴다 — 주소의 versionId 는 받기만 하고 보내지 않는다. 도구가 거절하면 그 말을
 * message 로 단 Error 로 reject 한다.
 */
import { read, write, bodyOf } from './sl-api.js';
import { CANCELLED } from './branch-write.js';

var BASE = '/api/suggestions';

function split(url) {
    var at = url.indexOf('?');
    return { path: at >= 0 ? url.slice(0, at) : url, params: new URLSearchParams(at >= 0 ? url.slice(at + 1) : '') };
}

// 빈 값은 보내지 않는다 — web_quvi 의 REST 가 빈 조건을 싣지 않는 것과 같다. loose 는 참일 때만.
function args(params, names) {
    var out = {};
    names.forEach(function (name) {
        var v = params.get(name);
        if (v === null || v === '') return;
        if (name === 'loose') { if (v === 'true') out.loose = true; }
        else out[name] = v;
    });
    return out;
}

var FILTERS = ['status', 'kind', 'action', 'source', 'q'];

// 화면은 쪽(page·size)으로 묻고 도구는 offset·limit 으로 받는다. 빈 쪽 크기는 화면의 기본이다.
function pageArgs(params, fallbackSize) {
    var page = params.get('page') ? Number(params.get('page')) : 0;
    var size = params.get('size') ? Number(params.get('size')) : fallbackSize;
    return { page: page, size: size, limit: size, offset: page * size };
}

// 도구의 한 쪽({ total, … }) → web_quvi 의 Page 모양.
function pageOf(rows, total, paging) {
    return { content: rows || [], totalElements: total || 0, totalPages: Math.ceil((total || 0) / paging.size),
        number: paging.page, size: paging.size };
}

function idOf(segment) {
    return decodeURIComponent(segment);
}

// operator tool 의 봉투({ success, data }) 안의 data. 도구가 거절하면 read 가 그 말로 reject 한다.
function listed(args) {
    return read('ListSuggestions', args).then(function (envelope) {
        if (!envelope || envelope.success === false || !envelope.data) {
            throw new Error((envelope && envelope.error && envelope.error.message) || 'ListSuggestions returned no data');
        }
        return envelope.data;
    });
}

// ReviewSuggestion 의 preview — 카드도 사람도 없이 돈다. → 도구의 result.
function previewOf(id, preview) {
    return write('ReviewSuggestion', { id: id, preview: preview }, { fork: false }).then(function (out) {
        if (!out || !Object.prototype.hasOwnProperty.call(out, 'result')) throw new Error('ReviewSuggestion preview ' + preview + ' returned no result');
        return out.result;
    });
}

/**
 * GET 하나 — web_quvi `SemanticAPI.request(url)` 의 몸. → 그 REST 의 data.
 */
export function request(url) {
    var u = split(url);
    if (u.path === '/api/admin/prospector/settings') {
        // web_quvi 는 기본값·덧칠·결과를 한 번에 받았고 화면은 Universe 기본값만 읽는다 — ReadProspector 의 그 영역 값이 같은 것이다.
        return bodyOf('ReadProspector', { area: 'prospector' }).then(function (body) {
            return { universeDefault: (body && body.value) || {} };
        });
    }
    if (u.path === BASE) {
        var queue = pageArgs(u.params, 20);
        var args1 = Object.assign({ view: 'list' }, args(u.params, FILTERS.concat(['sort', 'batch', 'loose'])),
            { limit: queue.limit, offset: queue.offset });
        return listed(args1).then(function (data) { return pageOf(data.items, data.total, queue); });
    }
    if (u.path === BASE + '/batches') {
        var heads = pageArgs(u.params, 10);
        var args2 = Object.assign({ view: 'batches' }, args(u.params, FILTERS), { limit: heads.limit, offset: heads.offset });
        return listed(args2).then(function (data) {
            return { batches: pageOf(data.batches, data.total, heads), looseTotal: data.looseTotal, names: data.names || {} };
        });
    }
    if (u.path === BASE + '/counts') {
        return listed(Object.assign({ view: 'counts' }, args(u.params, FILTERS.concat(['batch', 'loose']))));
    }
    var rest = u.path.indexOf(BASE + '/') === 0 ? u.path.slice(BASE.length + 1).split('/') : null;
    if (rest && rest.length === 1) {
        return listed({ view: 'one', id: idOf(rest[0]) }).then(function (data) {
            if (!data.items || !data.items.length) throw new Error('No Suggestion ' + idOf(rest[0]));
            return data.items[0];
        });
    }
    if (rest && rest.length === 2 && rest[1] === 'card') return previewOf(idOf(rest[0]), 'changes');
    if (rest && rest.length === 2 && rest[1] === 'run') return previewOf(idOf(rest[0]), 'goldSql');
    return Promise.reject(new Error('Not served in the app: ' + url));
}

// 사람이 [반영]·[버림] 이 아닌 것(큐에 남김·물림)을 골랐다 — 아무것도 바뀌지 않았다. 화면은 경고를 다시 띄우지 않는다.
function kept() {
    var err = new Error(I18n.t('suggestions.kept'));
    err.kept = true;
    return err;
}

/**
 * POST 하나 — web_quvi `post(url, body)` 의 몸. `/{id}/apply` 와 `/{id}/dismiss` 둘 다 ReviewSuggestion 한 번이고, 호스트가 사람에게
 * 묻는다. → 사람이 고른 판정 `'apply'` 또는 `'dismiss'`. 큐에 남겼거나 물렸으면 `kept` 가 선 Error, 사람이 Branch 대화상자를
 * 닫았으면 `notified` 가 선 Error 로 reject 한다.
 *
 * 반영의 `arguments` 는 보이는 인자 그대로 싣고(카드가 그것을 보이고 그것을 돌린다), 버림의 `note` 는 카드의 사유 칸에 채운다 —
 * 사람이 고치거나 지울 수 있다. 반영만 main 위에서 Branch 를 먼저 묻는다(core/branch-write.js) — 버림은 Branch 에 쓰지 않는다.
 */
export function post(url, body) {
    var u = split(url);
    var rest = u.path.indexOf(BASE + '/') === 0 ? u.path.slice(BASE.length + 1).split('/') : [];
    if (rest.length !== 2 || (rest[1] !== 'apply' && rest[1] !== 'dismiss')) {
        return Promise.reject(new Error('Not served in the app: ' + url));
    }
    var applying = rest[1] === 'apply';
    var call = { id: idOf(rest[0]) };
    if (applying && body && body.arguments && Object.keys(body.arguments).length) call.arguments = body.arguments;
    if (!applying && body && body.note) call.dismissReason = body.note;
    return write('ReviewSuggestion', call, { fork: applying }).then(function (out) {
        // 카드만 서고 물을 사람이 없었다(묻지 못하는 client) — 쓰이지 않았고, 서버가 그 까닭을 말한다.
        if (out && out.applied === false) throw new Error(out.message || I18n.t('suggestions.kept'));
        var decision = out && out.decision;
        if (decision === 'apply' || decision === 'dismiss') return decision;
        throw kept();
    }, function (err) {
        if (err && err.code === CANCELLED) err.notified = true;
        throw err;
    });
}

export const SuggestionsAPI = { request: request, post: post };
