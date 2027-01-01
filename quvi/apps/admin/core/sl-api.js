/**
 * Semantic Layer API — web_quvi sl-api.js 의 읽기·쓰기를 같은 이름으로. 다른 것은 길 하나다: quvi REST 대신 호스트에
 * `tools/call` 을 보내고 결과의 `structuredContent` 를 푼다. 쓰기는 그 일을 하는 operator tool 이다 — 호스트가 부를 때마다 사람에게
 * 묻고, 서버가 따로 묻는 것(영향이 있는 삭제·이름 바꾸기·Masking)도 호스트가 사람에게 넘긴다. 앱은 그 물음을 그리지 않는다.
 *
 * 계약: 도구는 연결이 선 Version 을 읽고 쓴다 — versionId 인자는 받기만 하고 보내지 않는다. 도구가 거절하거나(`isError`, 사람이
 * 물린 확인 포함) 호스트가 부르지 못하면 web_quvi 의 REST 실패처럼 그 말을 message 로 단 Error 로 reject 한다 — 화면은 같은 실패
 * 상태를 그린다. operator tool 은 id 가 아니라 이름으로 겨누므로 쓰기는 행(이름을 든 객체)을 받는다.
 */
import { callTool } from '../host.js';

// 쓰기 결과의 끝에 서버가 붙이는 한 줄 — 그 쓰기가 떨어진 Branch. 호스트는 결과의 글 조각을 줄바꿈으로 이어 준다.
var BRANCH_LINE = /^\{"branch":/;

function lines(result) {
    return ((result && result.content) || []).map(function (c) { return c && c.text; }).filter(Boolean)
        .join('\n').split('\n');
}

function said(result) {
    var text = lines(result).filter(function (l) { return !BRANCH_LINE.test(l); }).join(' ').trim();
    if (!text) return '';
    try {
        var parsed = JSON.parse(text);
        if (parsed && typeof parsed === 'object') {
            var msg = (parsed.error && parsed.error.message) || parsed.message;
            if (typeof msg === 'string' && msg.trim()) return msg.trim();
        }
    } catch (e) { /* JSON 이 아니면 그대로 */ }
    return text;
}

function landedBranch(result) {
    var found = null;
    lines(result).forEach(function (l) {
        if (!BRANCH_LINE.test(l)) return;
        try { found = JSON.parse(l).branch || found; } catch (e) { /* 한 줄이 아니면 없는 것으로 */ }
    });
    return found;
}

export async function read(name, args) {
    var result = await callTool(name, args || {});
    if (!result || result.isError) throw new Error(said(result) || name + ' failed');
    if (result.structuredContent == null) throw new Error(name + ' returned no structured result');
    return result.structuredContent;
}

// 목록은 도구 결과의 한 칸에 싸여 온다(structuredContent 는 객체다) — 화면은 web_quvi 처럼 배열을 받는다.
export function listed(name, field, args) {
    return read(name, args).then(function (data) { return data[field] || []; });
}

// 쓰기 앞뒤의 손잡이 — Branch 를 묻는 흐름(core/branch-write.js)이 단다. web_quvi 는 main 쓰기의 거절을 fetch 한 겹에서 받았지만,
// MCP 의 main 쓰기는 거절되지 않고 서버가 이름을 지어 Branch 를 판다 — 그래서 보내기 전에 묻는다.
var hooks = { before: null, landed: [] };

/** before(toolName) 는 쓰기 앞에 기다린다(던지면 쓰지 않는다). landed(branch) 는 결과가 말한 Branch 로 불린다. */
export function onWrite(before, landed) {
    if (before) hooks.before = before;
    if (landed) hooks.landed.push(landed);
}

/**
 * operator tool 하나로 쓴다. → 결과의 data(도구의 봉투를 연 것) — 구조화된 결과가 꺼진 배포면 글을 JSON 으로 읽고, 그것도 아니면
 * null. opts.fork === false 면 Branch 를 묻지 않는다(Branch 를 만드는 쓰기 자신). opts.failed 는 서버가 말이 없을 때의 실패 문구다.
 * 봉투가 `success: false` 여도 실패다.
 */
export async function write(name, args, opts) {
    if (hooks.before && !(opts && opts.fork === false)) await hooks.before(name);
    var result = await callTool(name, args || {});
    var branch = landedBranch(result);
    if (branch) hooks.landed.forEach(function (fn) { fn(branch); });
    var failed = (opts && opts.failed) || name + ' failed';
    if (!result || result.isError) throw new Error(said(result) || failed);
    var envelope = result.structuredContent;
    if (envelope == null) {
        try { envelope = JSON.parse(lines(result)[0]); } catch (e) { envelope = null; }
    }
    if (envelope && envelope.success === false) {
        throw new Error((envelope.error && envelope.error.message) || envelope.message || failed);
    }
    return envelope && typeof envelope === 'object' && 'data' in envelope ? envelope.data : envelope;
}

// Fallback Policy Name·Masking Exception 은 앱 도구가 아니라 operator tool ListTables 가 설정 영역(area)으로 읽는다. 그 결과는
// operator tool 의 봉투({ success, data })째 오고 영역의 값은 data.body.value 다. 몸이 길어 잘려 오면(bodyText) 그릴 값이 없다 —
// 빈 표로 두지 않고 실패로 다룬다.
function settingArea(name) {
    return read('ListTables', { area: name }).then(function (envelope) {
        var body = envelope.data && envelope.data.body;
        if (!body || !Object.prototype.hasOwnProperty.call(body, 'value')) throw new Error('ListTables ' + name + ' returned no value');
        return body;
    });
}

function area(name) {
    return settingArea(name).then(function (body) { return body.value; });
}

// 두 설정의 저장 — Version 의 값이 아니라 Branch 를 묻지 않는다. 답은 `{ message, result }` 이고 result 가 저장된 값이다.
function maskSettingEdit(args) {
    return write('EditTable', args, { fork: false }).then(decided).then(function (applied) {
        if (!applied || applied.result == null) throw new Error('EditTable ' + args.area + ' returned no saved value');
        return applied.result;
    });
}

/**
 * view 로 읽는 operator tool(ReadVersions·ReadUniverses) 한 view 의 몸 전체. 몸이 길면(diff·이력) 도구가 글 조각(bodyText)으로
 * 잘라 주므로 nextOffset 을 따라 다 읽고 이어 붙여 푼다 — 화면은 web_quvi 의 REST 처럼 한 덩어리를 받는다. 조각마다 같은 인자에
 * offset 만 더한다(도구의 약속).
 */
export async function bodyOf(name, args) {
    var data = (await read(name, args)).data || {};
    if (Object.prototype.hasOwnProperty.call(data, 'body')) return data.body;
    if (typeof data.bodyText !== 'string') throw new Error(name + ' ' + (args.view || args.area) + ' returned no body');
    var text = data.bodyText;
    var next = data.nextOffset;
    while (next != null) {
        var more = (await read(name, Object.assign({}, args, { offset: next }))).data || {};
        if (typeof more.bodyText !== 'string') throw new Error(name + ' ' + (args.view || args.area) + ' stopped at ' + next);
        text += more.bodyText;
        next = more.nextOffset;
    }
    return JSON.parse(text);
}

// 내보내기 한 창의 글자 수 — ReadVersions windowChars 의 위쪽 끝이다.
var EXPORT_WINDOW = 200000;

// Semantic Layer 탐색기의 읽기 — ListTables 의 area semanticLayer view. filters 는 그 view 가 받는 칸만 싣는다.
function layerView(view, filters) {
    var args = { area: 'semanticLayer', view: view };
    if (filters) args.filters = filters;
    return bodyOf('ListTables', args);
}

function contextItems() {
    return bodyOf('ListContexts', { area: SEMANTIC_CONTEXT, view: 'items' });
}

function versionsView(args) {
    return bodyOf('ReadVersions', args);
}

// EditVersions op test — 병합 앞의 미리보기. 쓰지 않아 카드도 Branch 도 없다. → 시험의 결과(도구의 `result`).
function versionTest(test, args) {
    return write('EditVersions', Object.assign({ op: 'test', test: test }, args), { fork: false }).then(function (out) {
        if (!out || !Object.prototype.hasOwnProperty.call(out, 'result')) throw new Error('EditVersions test ' + test + ' returned no result');
        return out.result;
    });
}

// ReadVersions 의 Branch 목록 — web_quvi 가 `status=ACTIVE,PR_OPEN` 한 번으로 읽던 것을 도구는 상태 하나씩 받는다.
function branchesOf(status) {
    return versionsView({ view: 'branches', status: status });
}

/**
 * Version 에 대한 행위 하나 — EditVersions(와 Issue 연결의 EditIssues)는 카드를 세우고, 사람이 그 카드에서 고른 뒤에야 쓴다(MCP 에서는
 * 서버가 사람에게 묻고 호스트가 넘긴다). → 그 행위의 답(web_quvi REST 의 data 와 같은 것). 사람이 카드를 물렸거나(decision cancel)
 * 카드만 서고 쓰이지 않았으면(applied false — 물을 사람이 없는 client) 쓰이지 않은 것이니 그 말로 reject 한다.
 * Branch 를 묻지 않는다: Version 의 행위는 연결이 선 Branch 가 아니라 versionId 로 겨눈다.
 */
export function decided(out) {
    if (out && out.applied === false) throw new Error(out.message || 'Nothing was written.');
    if (out && out.decision === 'cancel') throw new Error(typeof out.result === 'string' ? out.result : 'Nothing was written.');
    return out && Object.prototype.hasOwnProperty.call(out, 'decision') ? out.result : out;
}

function versionAct(op, versionId, args) {
    return write('EditVersions', Object.assign({ op: op, versionId: versionId }, args || {}), { fork: false }).then(decided);
}

function issueEdit(args) {
    return write('EditIssues', Object.assign({ op: 'edit' }, args), { fork: false }).then(decided);
}

// 행의 이름 — 화면의 행은 id 와 이름을 함께 들고, operator tool 은 이름으로 겨눈다(물리 이름도 받는다).
function tableNameOf(table) {
    return table.name || table.tableName;
}

function changed(before, after) {
    return after !== undefined && String(after == null ? '' : after) !== String(before == null ? '' : before);
}

// 도구는 넘긴 칸만 바꾸고 빈 글을 「지운다」로 읽는다 — 저장된 값과 같은 칸은 보내지 않는다.
function putIfChanged(args, key, before, after) {
    if (changed(before, after)) args[key] = after == null ? '' : after;
}

function any(args, keys) {
    return keys.some(function (k) { return Object.prototype.hasOwnProperty.call(args, k); });
}

// 화면과 읽기는 예시를 web_quvi 처럼 JSON 글로 들고, EditColumn 은 배열만 받는다 — 글을 보내면 저장 전체가 인자 오류로 거절된다.
function samplesOf(value) {
    if (Array.isArray(value)) return value;
    if (!value) return [];
    try {
        var parsed = JSON.parse(value);
        return Array.isArray(parsed) ? parsed : [];
    } catch (e) {
        return []; // 편집 창도 읽지 못한 저장값은 없는 것으로 본다(mask-format-editor)
    }
}

function mergeWarnings(into, data) {
    if (data && data.descriptionWarnings && data.descriptionWarnings.length) {
        into.descriptionWarnings = (into.descriptionWarnings || []).concat(data.descriptionWarnings);
    }
    return into;
}

// Semantic Context 의 실릴 자리. 설정 영역(ListContexts·EditContext 의 area semanticContext)은 Node 를 NodeType 이름(SQL_AGENT)으로,
// AddContext 는 camelCase(sqlAgent)로 받는다. 영역은 Node 마다 그 agent 를 말하지 않아 AddContext 설명의 짝을 그대로 둔다.
var NODE_AGENT = { SCHEMA_LINKING: 'NL2SQL', SQL_AGENT: 'NL2SQL', LABEL: 'NL2SQL', QUVI_BOT: 'BOT', PROSPECTOR: 'BOT', ORCHESTRATOR: 'ORCHESTRATOR' };
var SEMANTIC_CONTEXT = 'semanticContext';

function camelNode(nodeType) {
    return String(nodeType).toLowerCase().replace(/_([a-z])/g, function (m, c) { return c.toUpperCase(); });
}

function contextType(item) {
    return String(item.kind || '').toUpperCase() === 'SKILL' ? 'skill' : 'memory';
}

function contextArea(op, id, values) {
    var args = { area: SEMANTIC_CONTEXT, op: op, id: id };
    if (values) args.values = values;
    return write('EditContext', args);
}

var currentOnMain = false;
// 화면이 마지막으로 읽은 Semantic Context — 켜기로 함께 꺼진 Memory 를 셀 때 「전」 이다.
var lastContext = null;

export const SemanticLayerAPI = {
    /** 화면이 보고 있는 version 이 main 인가 — 확인 문구가 「새 Branch 에서」를 고른다. versionId 는 도구에 보내지 않는다. */
    setVersion: function (versionId, onMain) {
        currentOnMain = !!onMain;
    },
    onMain: function () {
        return currentOnMain;
    },

    // ===== Branches =====
    // → { main, branches } — web_quvi 의 REST 와 같은 모양이다. status 는 쉼표로 이은 상태(web_quvi 와 같다), 없으면 살아 있는
    // Branch(ACTIVE·PR_OPEN). universeId 는 받기만 한다 — 도구는 부른 사람의 Universe 를 읽는다.
    listBranches: function (universeId, status) {
        var statuses = String(status || 'ACTIVE,PR_OPEN').split(',').map(function (s) { return s.trim(); }).filter(Boolean);
        return Promise.all(statuses.map(branchesOf)).then(function (all) {
            var main = null;
            var branches = [];
            all.forEach(function (b) {
                main = main || (b && b.main) || null;
                branches = branches.concat((b && b.branches) || []);
            });
            return { main: main, branches: branches };
        });
    },
    /** 연결이 지금 선 Version 의 versionId(Branch 든 main 이든) — Universe 에 Version 이 아직 없으면 null. */
    getActiveVersionId: function () {
        return versionsView({ view: 'activeBranch' }).then(function (b) { return b && b.versionId != null ? b.versionId : null; });
    },
    // main 에서 새 Branch 를 열고 연결을 그리로 옮긴다. → { created, branch(이름), message } — 이미 Branch 위면 만들지 않고 그 이름을 말한다.
    createBranch: function (name, message) {
        var args = { name: name };
        if (message) args.description = message;
        return write('CreateBranch', args, { fork: false });
    },

    // ===== Versions — web_quvi sl-api.js 의 같은 이름. 읽기는 ReadVersions 의 view, 병합 앞의 미리보기는 EditVersions 의 op test,
    // 쓰기는 EditVersions 의 op (사람이 카드에서 고른다). versionId 는 인자로 겨눈다 — 남의 Branch·PR 을 보고 다뤄도 연결의 pin 은 옮기지 않는다.
    deleteVersion: function (versionId) {
        return versionAct('deleteVersion', versionId);
    },
    // 이것만 연결의 pin 을 옮긴다 — 그 계정의 다른 MCP 연결(대화의 agent 포함)도 다음 호출부터 따라온다. main 은 main 의 versionId 다.
    switchBranch: function (versionId) {
        return versionAct('switchBranch', versionId);
    },
    diffVersions: function (fromVersionId, toVersionId) {
        return versionsView({ view: 'diff', fromVersionId: fromVersionId, toVersionId: toVersionId });
    },
    getMainHistory: function () {
        return versionsView({ view: 'history' });
    },
    /** 지금 main 의 행 → { versionId, version, universeId, … } — web_quvi `GET /versions/main`. */
    getMainVersion: function () {
        return versionsView({ view: 'main' });
    },
    /**
     * Universe 의 version 들 — web_quvi `GET /versions` 처럼 main 의 commit(`branchName: 'main'`, `version`)과 Branch(살았든 닫혔든)를
     * 한 배열로. 도구는 둘을 다른 view 로 준다.
     */
    listVersions: function () {
        return Promise.all([versionsView({ view: 'history' }), versionsView({ view: 'branches' })]).then(function (both) {
            var mains = (both[0] || []).map(function (c) { return { versionId: c.versionId, branchName: 'main', version: c.version }; });
            return mains.concat((both[1] && both[1].branches) || []);
        });
    },
    revertMain: function (versionId) {
        return versionAct('revertMain', versionId);
    },
    listPullRequests: function () {
        return versionsView({ view: 'pullRequests' });
    },
    // 내가 제안자인 PR — 열린 것과 Maintainer 가 닫은 것, 각각의 판정
    listMyPullRequests: function () {
        return versionsView({ view: 'myPullRequests' });
    },
    // 화면이 받던 내보내기 JSON 그대로 — main commit 이든 Branch 든 versionId 로 겨눈다. 파일은 한 창에 담기지 않는 크기가 흔해 창을 키워
    // 읽는다(호출마다 같은 파일을 다시 만드니 적게 부를수록 싸다).
    exportVersion: function (versionId, scope) {
        return versionsView({ view: 'export', versionId: versionId, scope: scope || 'SL', windowChars: EXPORT_WINDOW });
    },
    openPullRequest: function (branchVersionId, title, description, selectedEntries) {
        var args = { title: title, entries: selectedEntries || [] };
        if (description) args.description = description;
        return versionAct('openPullRequest', branchVersionId, args);
    },
    listIssueLinkChoices: function (branchVersionId) {
        return versionsView({ view: 'issueLinkChoices', versionId: branchVersionId });
    },
    listLinkedIssues: function (branchVersionId) {
        return versionsView({ view: 'branchIssues', versionId: branchVersionId });
    },
    // 닫는 연결만 — EditIssues 의 링크는 BRANCH·PULL_REQUEST 이고 참조(PULL_REQUEST_REF)를 받지 않는다.
    linkIssueToPullRequest: function (issueId, branchVersionId) {
        return issueEdit({ id: Number(issueId), links: [{ type: 'PULL_REQUEST', refId: String(branchVersionId) }] });
    },
    // 한 Issue 의 연결 여럿을 한 카드로 푼다 — web_quvi 는 연결마다 요청 하나였다.
    unlinkIssue: function (issueId, linkIds) {
        return issueEdit({ id: Number(issueId), unlinkIds: linkIds.map(Number) });
    },
    cancelPullRequest: function (branchVersionId) {
        return versionAct('withdrawPullRequest', branchVersionId);
    },
    declinePullRequest: function (branchVersionId, reason) {
        return versionAct('declinePullRequest', branchVersionId, { reason: reason });
    },
    mergePullRequest: function (branchVersionId) {
        return versionAct('merge', branchVersionId);
    },
    partialMergePullRequest: function (branchVersionId, selectedEntries) {
        return versionAct('merge', branchVersionId, { entries: selectedEntries });
    },
    getReviewStatus: function (branchVersionId) {
        return versionsView({ view: 'reviewStatus', versionId: branchVersionId });
    },
    // verdict: 'APPROVED' | 'CHANGES_REQUESTED'
    reviewPullRequest: function (branchVersionId, verdict, comment) {
        var args = { verdict: verdict };
        if (comment) args.comment = comment;
        return versionAct('reviewPullRequest', branchVersionId, args);
    },
    updateBranch: function (branchVersionId, branchName, message) {
        var args = {};
        if (branchName) args.branchName = branchName;
        args.message = message || '';
        return versionAct('editBranch', branchVersionId, args);
    },
    mergeBranch: function (branchVersionId) {
        return versionAct('merge', branchVersionId);
    },
    partialMergeBranch: function (branchVersionId, selectedEntries) {
        return versionAct('merge', branchVersionId, { entries: selectedEntries });
    },
    // → { discarded } — 의존 확장 때문에 고른 것보다 많을 수 있다.
    discardBranchChanges: function (branchVersionId, entryKeys) {
        return versionAct('discardChanges', branchVersionId, { entries: entryKeys });
    },
    checkConflicts: function (branchVersionId) {
        return versionsView({ view: 'conflicts', versionId: branchVersionId });
    },
    previewEvalCaseCascade: function (branchVersionId, selectedEntries) {
        return versionTest('evalCaseCascade', { versionId: branchVersionId, entries: selectedEntries || [] });
    },
    reopenBranch: function (branchVersionId) {
        return versionAct('reopenBranch', branchVersionId);
    },
    closeBranch: function (branchVersionId) {
        return versionAct('closeBranch', branchVersionId);
    },
    /**
     * 방치 Branch 자동 닫기 규칙 → { idleDays, lastSweptAt, nextSweepInMinutes } — web_quvi REST 의 모양에서 정리 주기(intervalMs)가
     * 빠진다: 설정 영역이 그것을 싣지 않는다.
     */
    getBranchAutoClose: function () {
        return versionsView({ area: 'branchAutoClose' }).then(function (body) {
            return Object.assign({}, body.value || {});
        });
    },
    // → { status: 'applied' | 'needs_resolution', conflicts }
    rebaseBranch: function (branchVersionId) {
        return versionAct('rebaseBranch', branchVersionId);
    },

    // ===== Universe 의 DB Source — 이 화면의 소스 축(core/sl-sources.js). web_quvi 는 서버가 화면에 심은 universeId 로 읽었다.
    /** 연결이 선 Universe — main Version 의 행이 싣는다. */
    getUniverseId: function () {
        return versionsView({ view: 'main' }).then(function (main) {
            if (!main || main.universeId == null) throw new Error('ReadVersions main returned no universeId');
            return main.universeId;
        });
    },
    /** → [{ universeSourceId, dbConnectionId, label, dbType, connectionType, defaultSchema, defaultSchemaWithheld, defaultCatalog, active }] */
    getUniverseSources: function (universeId) {
        return bodyOf('ReadUniverses', { view: 'sources', universeId: universeId });
    },

    // 읽기는 에이전트도 쓰는 일반 도구의 view 다 — ListTables area semanticLayer, 그리고 Semantic Context 는 ListContexts area
    // semanticContext. view 의 몸은 web_quvi REST 의 data 와 같은 JSON 이다.
    getSemanticTables: function () {
        return layerView('tables');
    },
    getSemanticColumns: function (tableId) {
        return layerView('columns', { tableId: tableId });
    },
    // version 의 모든 Semantic Column 을 한 요청으로 — 각 행의 tableId 로 묶는다.
    getAllSemanticColumns: function () {
        return layerView('columns');
    },
    getExpressions: function () {
        return layerView('expressions');
    },
    getJoins: function () {
        return layerView('joins');
    },
    getReferenceGraph: function () {
        return layerView('referenceGraph');
    },
    // → { items, applicability } — web_quvi 의 REST 와 같은 모양이다.
    getSemanticContext: function () {
        return contextItems().then(function (value) { lastContext = value; return value; });
    },
    // web_quvi 의 REST 는 { universeSourceId, name } 이고 화면이 소스 목록에서 이름표를 찾는다. 영역은 이름표를 함께 싣는다(label).
    getMaskPolicyFallback: function () {
        return area('maskPolicyFallback').then(function (rows) {
            return (rows || []).map(function (r) { return { universeSourceId: Number(r.id), label: r.label, name: r.name }; });
        });
    },
    saveMaskPolicyFallback: function (_versionId, universeSourceId, name) {
        return maskSettingEdit({
            area: 'maskPolicyFallback', op: 'update', id: String(universeSourceId), values: { name: (name || '').trim() || null }
        });
    },
    // → { editable, unreadable, groups:[{group, roles}], exceptions:{group:{role:'ORIGINAL'|'MASK'}} } — editable 은 영역의 값이 아니라
    // 그 옆 칸에 온다(이 사람이 System Admin 인가).
    getMaskingExceptions: function () {
        return settingArea('maskingExceptions').then(function (body) {
            return Object.assign({}, body.value, { editable: body.editable === true });
        });
    },
    // 칸 하나만 바꾼다 — choice null 은 기본으로 되돌린다. → 저장 뒤의 표 전체(editable 은 없다).
    saveMaskingException: function (group, role, choice) {
        return maskSettingEdit({ area: 'maskingExceptions', op: 'set', values: { group: group, role: role, choice: choice || null } });
    },

    // 편집 창을 열 때만 부른다 — 캐시하지 않는다.
    getSourceComments: function (tableId) {
        return layerView('sourceComments', { tableId: tableId });
    },
    // 배포의 사실(at-rest 키가 있는가) — 편집 창을 열 때만. Masking Format 목록과 같은 view 가 싣는다.
    getMaskingCapability: function () {
        return layerView('maskFormats').then(function (body) { return { atRestKeyPresent: body.atRestKeyPresent }; });
    },
    getMaskFormats: function () {
        return layerView('maskFormats').then(function (body) { return body.formats || []; });
    },
    // payload: { sql } — 비우면 서버가 이 Semantic Table 을 읽는 Gold SQL 을 고른다. → { proxy, disabledReason, columns, matchedCount, cases }
    previewEnc: function (tableId, payload) {
        var filters = { tableId: tableId };
        if (payload && payload.sql) filters.sql = payload.sql;
        return layerView('encryptionPreview', filters);
    },
    // format: 저장 형태 문자열 또는 규칙 객체. → { valid, error, token, results:[{text, segments, fellBack}] }
    previewMaskFormat: function (format, values) {
        return layerView('maskFormatPreview', { format: format, values: values });
    },
    getAccessRuleConfig: function (tableId) {
        return layerView('accessRules', { tableId: tableId });
    },
    // 도구는 목록 전체를 갈아 끼우고, 늘 바뀌는 규칙을 카드로 묻는다 — 카드를 취소하면 저장된 것이 없으므로 실패다.
    saveAccessRuleConfig: function (table, config) {
        // 도구의 인자 schema 는 빈 칸을 null 로 받지 않는다 — 없는 칸은 뺀다.
        var rules = ((config && config.rules) || []).map(function (rule) {
            return Object.fromEntries(Object.entries(rule).filter(function (field) { return field[1] != null; }));
        });
        return write('EditTable', { tableName: tableNameOf(table), accessRules: rules }).then(decided);
    },
    previewAccessRules: function (tableId, config) {
        var filters = { tableId: tableId };
        if (config && config.rules) filters.rules = config.rules;
        if (config && config.sqls) filters.sqls = config.sqls;
        if (config && config.evalProfile) filters.evalProfile = config.evalProfile;
        return layerView('accessRulePreview', filters);
    },
    listEvalProfiles: function () {
        return Promise.resolve([]);
    },

    // ===== Semantic Table =====
    // 서버는 Schema·Database 를 사람이 직접 한 호출에서만 받는다 — 배포가 그것을 꺼 두면 거절 말이 창에 남는다.
    updateSemanticTable: function (table, dto) {
        var args = { tableName: tableNameOf(table) };
        // 비운 이름은 물리 이름으로 저장된다(web_quvi 와 같다).
        putIfChanged(args, 'newName', table.name, (dto.name || '').trim() || table.tableName);
        putIfChanged(args, 'description', table.description, dto.description);
        // 비운 Schema·Database 는 지운다 — DB Source 의 기본으로 돌아간다(web_quvi 와 같다).
        putIfChanged(args, 'schemaName', table.schemaName, dto.schemaName);
        putIfChanged(args, 'dbName', table.dbName, dto.dbName);
        if (!any(args, ['newName', 'description', 'schemaName', 'dbName'])) return Promise.resolve(null);
        return write('EditTable', args);
    },
    // 서버가 늘 영향(함께 지워지는 Expression·Join, 남는 인용)을 사람에게 묻고 나서 지운다.
    deleteSemanticTable: function (table) {
        return write('DeleteTable', { tableName: tableNameOf(table) });
    },

    // ===== Semantic Column =====
    /**
     * 편집 창의 저장 하나를 도구가 받는 단위로 나눠 차례로 부른다 — 질의 표면에 올리기, 이름·설명 같은 칸, Masking·키 이름(서버가
     * 따로 묻는다), 결과 열 이름(Column Label), 질의 표면에서 내리기. 바뀐 것만 보내고, 이름을 바꾸면 뒤의 호출은 새 이름으로 겨눈다.
     * 중간에 거절되면 거기서 멈추고 그 말로 reject 한다 — 앞에서 쓴 것은 남으므로 그때 err.wrote 가 참이다.
     */
    updateSemanticColumn: async function (table, column, dto) {
        var name = column.name || column.column;
        var target = function () { return tableNameOf(table) + '.' + name; };
        var visibility = function (to) {
            return function () {
                return write('SetColumnVisibility', { tableName: tableNameOf(table), columnNames: [name], visibility: to });
            };
        };
        var steps = [];
        var raise = changed(column.visibility, dto.visibility) && dto.visibility === 'INCLUDED';
        var lower = changed(column.visibility, dto.visibility) && dto.visibility === 'EXCLUDED';
        // EXCLUDED 컬럼은 고쳐지지 않는다(Masking·키 이름 빼고) — 올리기가 먼저, 내리기가 마지막이다.
        if (raise) steps.push(visibility('INCLUDED'));

        var edit = {};
        putIfChanged(edit, 'newName', column.name, (dto.name || '').trim() || column.column);
        ['description', 'additivity', 'notation', 'displayType'].forEach(function (k) { putIfChanged(edit, k, column[k], dto[k]); });
        if (Object.keys(edit).length) steps.push(function () {
            return write('EditColumn', Object.assign({ columnName: target() }, edit)).then(function (data) {
                if (edit.newName) name = edit.newName;
                return data;
            });
        });

        // Masking·키 이름은 다른 칸과 따로 보낸다 — 서버가 그 호출을 사람에게 묻는다.
        var guarded = {};
        putIfChanged(guarded, 'maskLevel', column.maskLevel || 'NONE', dto.maskLevel);
        if (dto.maskLevel && dto.maskLevel !== 'NONE') {
            putIfChanged(guarded, 'maskFormat', column.maskFormat, dto.maskFormat);
            if (dto.maskSamples !== undefined) {
                var samples = samplesOf(dto.maskSamples);
                if (JSON.stringify(samples) !== JSON.stringify(samplesOf(column.maskSamples))) guarded.maskSamples = samples;
            }
        }
        putIfChanged(guarded, 'maskPolicy', column.maskPolicy, dto.maskPolicy);
        putIfChanged(guarded, 'encryptionKeyName', column.encKey, dto.encKey);
        putIfChanged(guarded, 'decryptionKeyName', column.decKey, dto.decKey);
        if (Object.keys(guarded).length) steps.push(function () {
            return write('EditColumn', Object.assign({ columnName: target() }, guarded));
        });

        if (changed(column.label, dto.label)) steps.push(function () {
            var label = (dto.label || '').trim();
            return write('EditColumnLabel', label ? { column: target(), label: label } : { column: target(), remove: true });
        });
        if (lower) steps.push(visibility('EXCLUDED'));

        var out = {};
        for (var i = 0; i < steps.length; i++) {
            try {
                mergeWarnings(out, await steps[i]());
            } catch (err) {
                if (i > 0) err.wrote = true;
                throw err;
            }
        }
        return steps.length ? out : null;
    },
    /** 한 Semantic Column 을 INCLUDED/EXCLUDED 로. → { changed, unchanged, … } */
    setSemanticColumnVisibility: function (table, column, visibility) {
        return write('SetColumnVisibility', { tableName: tableNameOf(table), columnNames: [column.name || column.column], visibility: visibility });
    },
    // DEPRECATED 만 지운다(서버 가드와 같다).
    deleteSemanticColumn: function (table, column) {
        return write('DeleteColumn', { columnName: tableNameOf(table) + '.' + (column.name || column.column) });
    },

    // ===== Expression =====
    createExpression: function (dto) {
        return write('AddExpression', { name: (dto.name || '').trim(), expr: dto.expr || '', referenceable: !!dto.referenceable });
    },
    updateExpression: function (expression, dto) {
        var args = { name: expression.name };
        putIfChanged(args, 'newName', expression.name, (dto.name || '').trim());
        putIfChanged(args, 'newExpr', expression.expr, dto.expr);
        if (!!dto.referenceable !== !!expression.referenceable) args.referenceable = !!dto.referenceable;
        if (!any(args, ['newName', 'newExpr', 'referenceable'])) return Promise.resolve(null);
        return write('EditExpression', args);
    },
    // 부르는 Expression·인용·Eval Case 가 있으면 서버가 그 영향을 사람에게 묻고 나서 지운다.
    deleteExpression: function (expression) {
        return write('DeleteExpression', { name: expression.name });
    },

    // ===== Join =====
    createJoin: function (dto) {
        return write('AddJoin', { name: dto.name, expr: dto.expr });
    },
    updateJoin: function (join, dto) {
        var args = { name: join.name };
        putIfChanged(args, 'newName', join.name, dto.name);
        putIfChanged(args, 'newExpr', join.expr, dto.expr);
        if (!any(args, ['newName', 'newExpr'])) return Promise.resolve(null);
        return write('EditJoin', args);
    },
    deleteJoin: function (join) {
        return write('DeleteJoin', { name: join.name });
    },

    // ===== Semantic Context =====
    // 만들기·본문·이름·삭제는 context 도구(AddContext·EditContext·DeleteContext), 켜고 끄기와 실릴 자리는 그 탭의 설정 영역
    // (EditContext area semanticContext — 서버가 카드로 사람에게 묻는다)이다.
    // 꺼진 항목도 같은 도구로 겨눈다 — 앱의 호출은 사람이 직접 한 것이라 서버가 꺼진 항목을 찾는다. 배포가 그것을 켜 두지 않았으면
    // 서버는 찾지 못했다고 거절하고, 화면은 그 말을 「저장하지 못했습니다」 로 띄운다.
    /** 실릴 node 의 후보 → [{ nodeType, agentType }] — web_quvi 의 REST 와 같은 모양. */
    getSemanticContextNodes: function () {
        return read('ListContexts', { area: SEMANTIC_CONTEXT }).then(function (envelope) {
            var fields = (envelope.data && envelope.data.body && envelope.data.body.fields) || null;
            if (!fields) throw new Error('ListContexts ' + SEMANTIC_CONTEXT + ' returned no fields');
            var nodes = fields.filter(function (f) { return f.name === 'nodes'; })[0];
            return ((nodes && nodes.values) || []).filter(function (n) { return NODE_AGENT[n]; })
                .map(function (n) { return { nodeType: n, agentType: NODE_AGENT[n] }; });
        });
    },
    /** body: { kind, title, description(when), body, agentTypes, nodes } — web_quvi 의 REST 와 같은 모양. */
    createSemanticContext: function (body) {
        var args = { type: contextType(body), name: body.title, content: body.body || '' };
        if (args.type === 'skill' && body.description) args.description = body.description;
        if (body.agentTypes && body.agentTypes.length) args.agentTypes = body.agentTypes;
        if (body.nodes && body.nodes.length) args.nodes = body.nodes.map(camelNode);
        return write('AddContext', args);
    },
    /**
     * body: { title, description(when), body } 와/또는 { agentTypes, nodes } — 넘긴 쪽만 바뀐다. 글은 EditContext, 자리는 그 영역의
     * update 로 두 번 부른다(바뀐 것만). 이름을 바꾸면 자리는 새 이름으로 겨눈다.
     */
    updateSemanticContext: async function (item, body) {
        var type = contextType(item);
        var name = item.title;
        var text = { type: type, name: name };
        if (body.title !== undefined) putIfChanged(text, 'newName', item.title, (body.title || '').trim());
        if (type === 'skill' && body.description !== undefined) putIfChanged(text, 'description', item.when, body.description);
        if (body.body !== undefined) putIfChanged(text, 'content', item.body, body.body);
        var out = {};
        if (any(text, ['newName', 'description', 'content'])) {
            mergeWarnings(out, await write('EditContext', text));
            if (text.newName) name = text.newName;
        }
        if (body.nodes) {
            try {
                await contextArea('update', name, { agentTypes: body.agentTypes, nodes: body.nodes });
            } catch (err) {
                if (any(text, ['newName', 'description', 'content'])) err.wrote = true;
                throw err;
            }
        }
        return out;
    },
    /**
     * 켜고 끈다. → { turnedOff: [Memory 이름] } — 같은 Node 에 켜져 있던 Memory 는 함께 꺼진다. 도구의 답은 그 목록을 싣지 않아
     * 화면이 마지막으로 읽은 목록과 쓴 뒤 다시 읽은 목록을 견줘 꺼진 Memory 를 센다.
     */
    setSemanticContextActive: async function (item, active) {
        var before = lastContext;
        await contextArea(active ? 'enable' : 'disable', item.title);
        if (!active || !before) return { turnedOff: [] };
        var after = await contextItems().catch(function () { return null; });
        var wasOn = {};
        ((before && before.items) || []).forEach(function (c) { if (c.kind === 'MEMORY' && c.active) wasOn[c.title] = true; });
        var off = ((after && after.items) || []).filter(function (c) {
            return c.kind === 'MEMORY' && c.title !== item.title && wasOn[c.title] && !c.active;
        }).map(function (c) { return c.title; });
        return { turnedOff: off };
    },
    deleteSemanticContext: function (item) {
        return write('DeleteContext', { type: contextType(item), name: item.title });
    }
};
