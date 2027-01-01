// web_quvi eval/eval/eval-sl-references.js 의 사본 — Eval Case 의 Gold/Pred SQL 이 읽는 Semantic Layer(테이블·열)를 화면이
// 보이는 동안만 들고, Eval Case 페이지의 SQL 칸에 색으로 칠한다.
//
//   - 영속 cache 없음. 화면이 다시 보이면 비우고 다시 뽑는다(다른 탭이나 agent 가 같은 Branch 의 Semantic Layer 를 고쳤을 수 있다).
//   - version 이 바뀌면 비운다(version 줄의 다시 읽기).
//   - 참조는 SQL 의 부분집합이라 따로 칩 줄을 그리지 않고 SQL 칸의 낱말에 색을 입힌다: table → type 계열 / column → property 계열.
//   - gold·pred 양쪽에 각자의 참조를 입힌다. pred 는 실행 산물이라 요청에 실어 보낸다(predSqls) — 캐시 키에 pred SQL 이 든다.
//   - 변형 내역(goldRewrites / predRewrites): 치환된 자리에 색만 입힌다. 무엇으로 바뀌었는지는 Gold SQL(turn-0)은 칸 아래 칩 줄
//     (eval-sql-layers.js)에, 그 밖의 SQL 은 끝의 주석 블록에 있다.
// 다른 것: web_quvi 는 Monaco 의 decoration 으로 칠했고, 앱은 읽기 전용 SQL 칸(sql-view.js)이 같은 spec 으로 span 을 두른다.
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalStore } from './eval-store.js';
import { EvalAPI } from '../core/eval-api.js';
import { viewOf } from './sql-view.js';

// evalCaseId(number) → { tables: [...], columns: [{table, column}], error? }
const _state = new Map();
let _activeVersionId = null;
// 현재 fetch 중인 evalCaseId → 그 요청 — 같은 id 의 두 번째 호출자는 새로 묻지 않고 이 요청을 기다린다
const _inflight = new Map();
// 캐시를 비울 때마다 올린다 — 비우기 전에 나간 요청의 응답이 비운 캐시를 이전 refs 로 다시 채우지 않게.
let _generation = 0;
const _listeners = new Set();

function readVersionId() {
    const v = parseInt(EvalUIHelpers.getVersionId(), 10);
    return isNaN(v) ? null : v;
}

function setActiveVersion(versionId) {
    const v = versionId == null ? null : parseInt(versionId, 10);
    if (isNaN(v) || v == null) return;
    if (_activeVersionId !== v) {
        dropCache();
        _activeVersionId = v;
    }
}

function getActiveVersion() {
    return _activeVersionId;
}

function dropCache() {
    _state.clear();
    _inflight.clear();
    _generation++;
}

function clearAll() {
    dropCache();
    _activeVersionId = null;
    clearAllVisualsInDom();
    notifyChange();
}

function get(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    return isNaN(id) ? null : (_state.get(id) || null);
}

function has(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    return !isNaN(id) && _state.has(id);
}

function entries() {
    return Array.from(_state.entries());
}

function subscribe(fn) {
    if (typeof fn === 'function') _listeners.add(fn);
    return () => _listeners.delete(fn);
}

function notifyChange() {
    _listeners.forEach(fn => {
        try { fn(); } catch (e) { console.error('SL-refs listener error:', e); }
    });
}

/**
 * cache 에 없는 evalCaseIds 만 server 에서 fetch. versionId 가 지정되지 않으면
 * 화면의 version(EvalUIHelpers.getVersionId)을 사용. version 이 없으면 no-op.
 */
async function fetchForEvalCaseIds(evalCaseIds, opts) {
    if (!Array.isArray(evalCaseIds) || evalCaseIds.length === 0) return;
    const versionId = (opts && opts.versionId) || readVersionId();
    if (!versionId || isNaN(versionId)) return;
    setActiveVersion(versionId);

    const force = !!(opts && opts.force);
    const missing = [];
    const predSqls = {};
    const pending = new Set();
    evalCaseIds.forEach(t => {
        const id = parseInt(t, 10);
        if (isNaN(id)) return;
        if (_inflight.has(id)) {
            pending.add(_inflight.get(id));
            return;
        }
        const cached = _state.get(id);
        const predKey = predSqlsFor(id);
        // pred SQL 이 바뀌었으면(첫 실행·재실행) 캐시가 stale 하다 — gold 는 그대로여도 pred refs 는
        // 다시 뽑아야 한다. 캐시 키에 pred SQL 자체를 두어 "무엇으로 계산했나" 를 캐시가 안다.
        if (force || !cached || cached._predKey !== predSqlCacheKey(predKey)) {
            missing.push(id);
            if (predKey.length > 0) predSqls[id] = predKey;
        }
    });
    if (missing.length > 0) {
        // finally 는 늘 비동기로 돈다 — set 보다 먼저 delete 되는 일이 없다. 캐시가 비워진 뒤 같은 id 로 나간
        // 새 요청의 자리는 지우지 않는다.
        const request = requestReferences(versionId, missing, predSqls).finally(() => missing.forEach(id => {
            if (_inflight.get(id) === request) _inflight.delete(id);
        }));
        missing.forEach(id => _inflight.set(id, request));
        pending.add(request);
    }
    await Promise.all(pending);
}

// 도구는 연결이 선 Version 을 읽는다 — 다른 Version 의 Eval Case 를 볼 때만 versionId 를 싣고, 답은 그 version 의 캐시에만 얹는다.
async function requestReferences(versionId, missing, predSqls) {
    const generation = _generation;
    try {
        let data;
        try {
            data = await EvalAPI.slReferences(missing, predSqls, EvalUIHelpers.viewVersionId());
        } catch (e) {
            console.warn('[SlReferences] fetch failed:', e.message);
            return;
        }
        // version 이 fetch 도중에 바뀌었거나 캐시가 비워졌으면 응답 버림
        if (_activeVersionId !== versionId || generation !== _generation) return;
        const refs = (data && data.references) || {};
        Object.keys(refs).forEach(k => {
            const id = parseInt(k, 10);
            if (isNaN(id)) return;
            const entry = refs[k] || {};
            entry._predKey = predSqlCacheKey(predSqls[id] || []);
            _state.set(id, entry);
        });
        notifyChange();
    } catch (e) {
        console.error('[SlReferences] fetch error:', e);
    }
}

/**
 * 이 케이스의 pred SQL 들 (index 0 = turn-0, n = 후속 턴 n) — 서버가 references 를 뽑을 대상.
 * 실행 결과가 없으면 빈 배열. 에디터에 표시되는 것과 <b>같은 문자열</b>을 보낸다(포맷 전 원문 —
 * 색은 Monaco 가 포맷한 텍스트에서 토큰을 찾으므로 참조 이름만 같으면 된다).
 */
function predSqlsFor(evalCaseId) {
    const result = EvalStore.get(evalCaseId);
    if (!result) return [];
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    if (turns.length === 0) {
        return result.predSql ? [result.predSql] : [];
    }
    return turns.map(t => (t && t.predSql) || '');
}

// 캐시 키 — 무엇으로 refs 를 계산했는지. 턴 경계가 섞이지 않게 배열째 직렬화한다.
function predSqlCacheKey(predSqls) {
    return JSON.stringify(predSqls || []);
}

// ── 시맨틱 색상 적용 ───────────────────────────────

function escapeHtml(s) {
    return DOMUtils.escapeHtml(s);
}

function uniq(arr) {
    return Array.from(new Set(arr));
}

// 케이스 페이지의 Gold SQL 칸 — 읽기 전용 SQL 칸(sql-view.js)의 손잡이. 칸 id = 'eval-gold-sql-{evalCaseId}'.
function getGoldEditor(evalCaseId) {
    return viewOf('eval-gold-sql-' + evalCaseId);
}

// turn-0 gold = 'eval-gold-sql-{id}', 후속 턴 n(1-based) gold =
// 'eval-turn{n}-gold-sql-{id}' (result-renderer turnEditorMarkup 과 동일 규칙).
function getTurnGoldEditor(evalCaseId, turnIndex) {
    return viewOf('eval-turn' + turnIndex + '-gold-sql-' + evalCaseId);
}

// pred 에디터 — result-renderer 가 mount 하므로 실행 전/미확장 row 에는 없다(null).
function getPredEditor(evalCaseId) {
    return viewOf('eval-pred-sql-' + evalCaseId);
}

function getTurnPredEditor(evalCaseId, turnIndex) {
    return viewOf('eval-turn' + turnIndex + '-pred-sql-' + evalCaseId);
}

// 이 턴 gold 의 변형 내역(서버 goldRewrites) — 치환(from 있음) + 주입(from 없음).
// 단일 턴은 result 자체, 멀티턴은 그 턴의 turnResults 항목이 소스 — result-renderer 가
// predSql 을 고르는 규칙과 같은 자리에서 읽는다.
function rewritesFor(evalCaseId, turnIndex, field) {
    const result = EvalStore.get(evalCaseId);
    if (!result) return [];
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    const src = turns.length > 0 ? (turns[turnIndex] || {}) : (turnIndex === 0 ? result : {});
    return Array.isArray(src[field]) ? src[field] : [];
}

/** 원문에 앵커가 있는 변형 = 치환. from 이 없는 항목(Access Rule 주입)은 제자리에 그릴 수 없다. */
function anchored(rewrites) {
    return (rewrites || []).filter(r => r && r.from && r.to);
}

/**
 * 치환 자리 하나에 spec 하나 — <b>색만</b> 입힌다. 무엇으로 바뀌었는지는 이 색이 아니라 칩 줄·꼬리 주석이 말한다.
 * inStrings: Code Mapping 앵커와 날짜 토큰은 문자열 리터럴 안(또는 그 자체)이라 기본 제외를 끈다.
 */
function substSpecs(rewrites) {
    return anchored(rewrites).map(s => ({
        names: [s.from],
        className: 'asql-sem--subst',
        inStrings: true
    }));
}

// 한 에디터에 그 SQL 의 refs(table/column 글자색)와 치환 표시를 적용. 둘 다 없으면 색을
// 지운다(에디터 재사용 대비). 치환 spec 을 앞에 두어 같은 자리에서 치환이 이긴다.
// 에디터/기능 없으면 no-op.
function applyRefsToEditor(editor, refs, rewrites) {
    if (!editor || typeof editor.applySemanticTokenHighlights !== 'function') return;
    const specs = substSpecs(rewrites);
    if (refs) {
        const tables = uniq((refs.tables || []).filter(Boolean));
        const columns = uniq((refs.columns || [])
            .map(c => c && c.column)
            .filter(Boolean));
        specs.push({ names: tables, className: 'asql-sem--table', hoverPrefix: I18n.t('eval_case.slRefs.table') + ': ' });
        specs.push({ names: columns, className: 'asql-sem--column', hoverPrefix: I18n.t('eval_case.slRefs.column') + ': ' });
    }
    if (specs.length === 0) {
        if (typeof editor.clearSemanticHighlights === 'function') editor.clearSemanticHighlights();
        return;
    }
    editor.applySemanticTokenHighlights(specs);
}

function applyVisuals(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    const refs = _state.get(id);
    const turn0Gold = rewritesFor(id, 0, 'goldRewrites');
    const turn0Pred = rewritesFor(id, 0, 'predRewrites');
    // 캡션은 turn-0 gold 위에 한 번만 그리지만 치환 색은 pred 와 후속 턴에도 붙는다 — 치환 범례는
    // 보이는 모든 에디터(gold·pred, 모든 턴)의 변형 내역으로 정해야 범례 없는 주황 자리가 생기지 않는다.
    renderCaption(evalCaseId, refs || null, allRewrites(id));

    // turn-0 — gold/pred 각자의 refs + 각자의 변형 내역(둘 다 원문이라 방향은 하나).
    applyRefsToEditor(getGoldEditor(evalCaseId), refs || null, turn0Gold);
    applyRefsToEditor(getPredEditor(evalCaseId), (refs && refs.predRefs) || null, turn0Pred);

    // 후속 턴 — 각 턴 refs 를 그 턴 에디터에 적용. 아직 mount 안 된 턴 에디터는
    // skip(초기엔 turn-0 만 열려 있음) — mount 후 initEditorsForEval 가 재호출한다.
    const turns = (refs && refs.turns) || [];
    const turnCount = Math.max(turns.length, turnRewriteCount(id));
    for (let n = 0; n < turnCount; n++) {
        const turnRefs = turns[n] || null;
        const turnEditor = getTurnGoldEditor(evalCaseId, n + 1);
        if (turnEditor) {
            applyRefsToEditor(turnEditor, turnRefs, rewritesFor(id, n + 1, 'goldRewrites'));
        }
        const turnPred = getTurnPredEditor(evalCaseId, n + 1);
        if (turnPred) {
            applyRefsToEditor(turnPred, (turnRefs && turnRefs.predRefs) || null,
                    rewritesFor(id, n + 1, 'predRewrites'));
        }
    }
}

// 결과에 담긴 후속 턴 수 — refs 가 아직 없어도(분석 실패/미fetch) 치환 색은 붙일 수 있게.
function turnRewriteCount(evalCaseId) {
    const result = EvalStore.get(evalCaseId);
    const turns = (result && Array.isArray(result.turnResults)) ? result.turnResults : [];
    return turns.length > 0 ? turns.length - 1 : 0;
}

function allRewrites(evalCaseId) {
    const all = [];
    for (let n = 0; n <= turnRewriteCount(evalCaseId); n++) {
        all.push(...rewritesFor(evalCaseId, n, 'goldRewrites'), ...rewritesFor(evalCaseId, n, 'predRewrites'));
    }
    return all;
}

// pred 컬럼에 gold caption 과 동일 높이의 invisible 미러를 동기화한다. gold 색(의도된
// 비대칭)은 그대로 두되, caption 이 gold 에디터를 밀어내는 만큼 pred 에디터도 같은 높이를
// 확보해 두 에디터의 상단을 정렬한다. caption 이 없으면 미러도 제거(무참조 케이스는 flush 유지).
function syncPredMirror(evalCaseId, box) {
    const mirrorId = 'eval-sl-caption-mirror-' + evalCaseId;
    const oldMirror = document.getElementById(mirrorId);
    if (oldMirror) oldMirror.remove();
    if (!box) return;
    const predSlot = document.getElementById('eval-pred-slot-' + evalCaseId);
    if (!predSlot || !predSlot.parentNode) return;
    // 같은 클래스(.asql-sem-caption)를 재사용하므로 margin/줄바꿈까지 높이가 정확히 일치.
    const mirror = box.cloneNode(true);
    mirror.id = mirrorId;
    // 범례의 i 는 id 로 본문을 잇는다 — 사본에 같은 id 가 남으면 gold 의 i 가 가리키는 본문이 둘이 된다.
    mirror.querySelectorAll('[id]').forEach(el => el.removeAttribute('id'));
    mirror.querySelectorAll('[aria-describedby]').forEach(el => el.removeAttribute('aria-describedby'));
    mirror.setAttribute('aria-hidden', 'true');
    mirror.style.visibility = 'hidden';
    mirror.style.pointerEvents = 'none';
    mirror.style.userSelect = 'none';
    predSlot.parentNode.insertBefore(mirror, predSlot);
}

// SQL 을 읽지 못한 사유는 파서가 개발자 말로 쓰고 끝에 "(line N, col M)" 을 단다 — 화면에는 그 자리만 적고
// 원문은 title 로 돌린다. 자리가 없으면 null: 서버가 사람에게 쓴 문장(오류 ID 가 붙은 실패, 거절)일 수 있어 호출자가 그대로 보인다.
const PARSE_POSITION = /\(line (\d+), col (\d+)\)\s*$/;
export function unreadableAt(error) {
    const m = PARSE_POSITION.exec(error || '');
    return m ? I18n.t('eval_case.slRefs.analysisFailedAt', m[1], m[2]) : null;
}

// 에디터 위 caption: inline 색 범례 + error chip.
function renderCaption(evalCaseId, refs, rewrites) {
    const container = document.getElementById('eval-gold-sql-' + evalCaseId + 'Container');
    if (!container || !container.parentNode) return;
    const existing = document.getElementById('eval-sl-caption-' + evalCaseId);
    if (existing) existing.remove();
    // 미러는 caption 삽입 성공 경로에서만 다시 붙는다 — 여기서 항상 먼저 제거해
    // 모든 early-return 경로(무참조/refs=null)에서 pred 간격이 정리되도록 한다.
    syncPredMirror(evalCaseId, null);
    const hasSubst = anchored(rewrites).length > 0;
    if (!refs && !hasSubst) return;

    const hasInline = refs
        && ((refs.tables && refs.tables.length) || (refs.columns && refs.columns.length));
    if (!hasInline && !hasSubst && !(refs && refs.error)) return;

    const parts = [];
    if (hasInline || hasSubst) {
        let items = '';
        if (hasInline) {
            items += '<span class="asql-sem-legend__item"><i class="asql-sem-dot asql-sem-dot--table"></i>' + I18n.t('eval_case.slRefs.table') + '</span>'
                + '<span class="asql-sem-legend__item"><i class="asql-sem-dot asql-sem-dot--column"></i>' + I18n.t('eval_case.slRefs.column') + '</span>';
        }
        if (hasSubst) {
            items += '<span class="asql-sem-legend__item"><i class="asql-sem-dot asql-sem-dot--subst"></i>' + I18n.t('eval_case.slRefs.substituted')
                + InfoTip.html(I18n.t('eval_case.slRefs.substituted.hint')) + '</span>';
        }
        parts.push('<span class="asql-sem-legend">' + items + '</span>');
    }
    if (refs && refs.error) {
        const at = unreadableAt(refs.error);
        parts.push(`<span class="test__ref-chip test__ref-chip--error"`
            + ` title="${escapeHtml(at ? at + '\n' + refs.error : refs.error)}">${I18n.t('eval_case.slRefs.analysisFailed')}</span>`);
    }

    const box = document.createElement('div');
    box.className = 'asql-sem-caption';
    box.id = 'eval-sl-caption-' + evalCaseId;
    box.innerHTML = parts.join('');
    // section-header 다음, 에디터 컨테이너 앞에 삽입.
    container.parentNode.insertBefore(box, container);
    // pred 에디터도 같은 높이만큼 내려 상단 정렬 (invisible 미러).
    syncPredMirror(evalCaseId, box);
}

/**
 * row 토글(확장) 시 호출 — 해당 evalCaseId 의 references 를 (없으면) fetch 한 뒤 Gold SQL 에
 * 시맨틱 색을 입히고 caption 을 그린다. 에디터가 아직 mount 중일 수 있어 한 번 지연 재적용.
 */
async function decorateRow(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    if (isNaN(id)) return;
    await fetchForEvalCaseIds([id]);
    applyVisuals(id);
}


function clearAllVisualsInDom() {
    document.querySelectorAll('.asql-sem-caption').forEach(el => el.remove());
    document.querySelectorAll('#evalListContainer .data-grid__row[data-eval-case-id]').forEach(row => {
        // pred 도 함께 지운다 — 치환 색이 pred 에도 붙으므로, gold 만 지우면 한쪽만 남는다.
        [getGoldEditor(row.dataset.evalCaseId), getPredEditor(row.dataset.evalCaseId)].forEach(ed => {
            if (ed && typeof ed.clearSemanticHighlights === 'function') ed.clearSemanticHighlights();
        });
    });
}

/** 화면이 다시 보였다 — 캐시를 비운다. 연 케이스는 그 뒤 다시 그린다(eval-case-page.js). */
function dropOnVisible() {
    dropCache();
}

export const EvalSlReferences = {
    setActiveVersion, getActiveVersion, clearAll, get, has, entries, subscribe, fetchForEvalCaseIds, unreadableAt,
    decorateRow, applyVisuals, dropOnVisible
};
