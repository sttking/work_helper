/**
 * Eval Cases 화면 — 오케스트레이터(navigator · 목록 · 연 Eval Case 하나). web_quvi eval/eval.js 와 templates/eval/eval.html·
 * fragments/eval-list.html 의 사본.
 *
 * 다른 것은 넷이다.
 *  - 목록: web_quvi 는 서버가 그린 목록 조각(`/fragments/list`)을 갈아 끼웠다. 앱은 거른 Eval Case 전부를 view(ReadEval cases)로 받아
 *    web_quvi 서버(EvalService.getTestsPaged)처럼 page 로 자르고, 같은 markup 의 조각을 여기서 그린다.
 *  - 지금 Branch 는 version 줄(VersionBar)이 안다 — web_quvi 의 `#evalVersionSelect` 와 `eval-version-select:loaded` 의 자리다.
 *  - 주소는 frame-history, 손잡이는 화면 뿌리에. 앱은 한 문서에 여러 화면이라 화면이 설 때마다 {@link EvalCases.open} 이 새로
 *    연 페이지처럼 주소를 읽는다.
 *  - 실행·Eval Case 추가·편집·삭제·채점 설정 초기화·업로드·내보내기는 없다 — 채팅에서 에이전트가 operator tool 로 한다(#10790). 그래서
 *    Eval Case 를 고르는 칸과 고른 것 줄도 없다.
 *    [콘솔 대화 화면에서 열기]·질문 복사는 없다 — 콘솔 대화 화면은 앱 밖이고 frame 은 클립보드에 쓰지 못한다.
 */
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalStore } from './eval-store.js';
import { mapLatestDto, sqlResultToPreview } from './eval-result-map.js';
import { EvalResultRenderer } from './eval-result-renderer.js';
import { EvalFilters } from './eval-filters.js';
import { EvalCaseNav } from './eval-case-nav.js';
import { EvalCasePage } from './eval-case-page.js';
import { EvalSlReferences } from './eval-sl-references.js';
import { EvalSqlLayers } from './eval-sql-layers.js';
import { casesQuery, pageWindow, legacyCaseWriteAddress } from './eval-address.js';
import { listFilter, pageOf } from './eval-list-filter.js';
import { openProfiles } from './eval-profiles.js';
import { openDefaults } from './eval-defaults.js';
import { EvalAPI } from '../core/eval-api.js';
import { VersionBar } from '../version/version-bar.js';
import { frameLocation } from '../core/frame-history.js';
import { redirect } from '../core/screens.js';

const ROOT = 'eval-content';
const PAGE_SIZE = 20;

function F() { return EvalFilters; }
function el(id) { return document.getElementById(id); }
function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
// 다른 화면이 서 있으면 이 화면은 숨어 있다 — 그동안은 다시 읽지 않는다(다시 설 때 open 이 읽는다).
function shown() { const root = el(ROOT); return !!root && !root.hidden; }

let currentPage = 0;

function syncCurrentPageFromDom() {
    const fragRoot = document.querySelector('#evalListContainer .eval__list-fragment');
    if (fragRoot && fragRoot.dataset.currentPage != null) currentPage = parseInt(fragRoot.dataset.currentPage, 10) || 0;
}

// ── 목록 조각 — web_quvi fragments/eval-list.html 과 shared/fragments/eval-grid-header.html ──

function gridHeaderHtml() {
    return '<div class="data-grid__header eval__grid">'
        + '<div class="data-grid__header-cell"><span class="data-grid__header-text">' + esc(t('eval.grid.no')) + '</span></div>'
        + '<div class="data-grid__header-cell"><span class="data-grid__header-text">' + esc(t('eval.grid.question')) + '</span></div>'
        + '<div class="data-grid__header-cell eval__group-cell"><span class="data-grid__header-text">' + esc(t('eval.grid.group')) + '</span></div>'
        + '<div class="data-grid__header-cell"><span class="data-grid__header-text">' + esc(t('eval.grid.result')) + '</span></div>'
        + '<div class="data-grid__header-cell"><span class="data-grid__header-text">' + esc(t('eval.grid.time')) + '</span></div>'
        + '<div class="data-grid__header-cell"></div>'
        + '</div>';
}

const PASS_LEVEL_PILL = { high: 'pill--red', medium: 'pill--amber', low: 'pill--green' };

/** Pass 단계 칩 — 목록 행과 Eval Case 페이지가 같은 칩이다. 꺼 둔 version 이면 navigator 가 회색으로 바꾼다. */
export function passLevelPill(level) {
    if (level == null) return '';
    return '<span class="pill ' + (PASS_LEVEL_PILL[level] || 'pill--neutral') + '" data-pass-level-pill="' + esc(level) + '"'
        + ' data-tooltip="' + esc(t('eval.passLevel.pillTip')) + '">'
        + esc(t('eval.passLevel.caseLabel', t('common.effortPreset.' + level))) + '</span>';
}

function rowHtml(test, index) {
    const id = esc(test.id);
    const no = esc(test.displayNo);
    const profile = test.evalProfile ? '<span class="pill pill--purple" data-tooltip="'
        + esc(t('eval_main.profile.caseLabel', test.evalProfile)) + '">' + esc(test.evalProfile) + '</span>' : '';
    // 질문 복사 단추는 없다 — frame 은 클립보드에 쓸 수 없다. 편집 단추도 없다 — 편집은 채팅에서 한다.
    return '<div class="data-grid__row" data-eval-case-id="' + id + '" data-even="' + (index % 2 === 1) + '">'
        + '<div class="data-grid__row-inner eval__grid">'
        + '<div class="data-grid__cell data-grid__cell--center"><a class="eval__case-no" data-case-open="' + no + '"'
        + ' href="' + esc(F().casesRoot() + '/' + test.displayNo) + '" title="#' + no + '">' + no + '</a></div>'
        + '<div class="data-grid__cell data-grid__cell--middle"><span id="eval-question-' + id + '" class="test__question">'
        + esc(test.inputQuestion) + '</span>' + passLevelPill(test.passLevel) + profile + '</div>'
        + '<div class="data-grid__cell data-grid__cell--middle eval__group-cell"><span class="eval__group-chips" id="eval-group-slot-' + id + '"></span></div>'
        + '<div class="data-grid__cell data-grid__cell--center"><div class="test__badge-group" id="eval-status-slot-' + id + '"></div></div>'
        + '<div class="data-grid__cell data-grid__cell--center"><div class="test__time-display" id="eval-time-slot-' + id + '"><span class="test__time--muted">-</span></div></div>'
        + '<div class="data-grid__cell data-grid__cell--center"></div>'
        + '</div></div>';
}

/**
 * 목록 조각 하나 — `paged` 는 pageOf 의 page 와 목록의 versionId, `error` 는 못 읽은 까닭. 빈 목록은 판정 칩 건수가 오기 전에는
 * 비었는지 읽는 중인지 모른다 — '없습니다' 는 감춘 채 읽는 중 줄로 서고, 건수가 오면 navigator 가 세운다.
 */
function listFragmentHtml(paged, error, emptyKey) {
    const tests = (paged && paged.content) || [];
    let html = '<div class="eval__list-fragment" data-current-page="' + esc(paged ? paged.currentPage : 0) + '"'
        + ' data-total-pages="' + esc(paged ? paged.totalPages : 0) + '" data-total-elements="' + esc(paged ? paged.totalElements : 0) + '"'
        + ' data-held-out="' + esc((paged && paged.heldOutNotShown) || 0) + '"'
        + ' data-version-id="' + esc(paged && paged.versionId != null ? paged.versionId : '') + '">';
    html += gridHeaderHtml();
    if (error != null) {
        html += '<div class="alert alert--error alert--compact"><div class="alert__content"><p class="alert__message">' + esc(error) + '</p></div></div>';
    } else if (!tests.length) {
        html += '<div class="data-grid__empty" hidden>' + esc(t(emptyKey)) + '</div>'
            + '<div class="data-grid__empty" data-list-reading>' + Loading.html() + '</div>';
    } else {
        html += '<div>' + tests.map(rowHtml).join('') + '</div>';
    }
    return html + '</div>';
}

// 빈 목록의 까닭 — 빼놓은 Held-out Eval Case 가 있으면 「없음」이 아니라 보일 것이 없는 것이다.
function emptyListKey(a, paged) {
    if (paged.heldOutNotShown) return 'eval.heldOut.empty';
    return runNotOnVersion(a, paged.totalElements) ? 'eval.list.emptyRunNotOnVersion' : 'eval.list.empty';
}

// 고른 run 하나로만 좁힌 목록이 비면 그 run 의 Eval Case 가 이 version 에 없는 것이다 — 다른 거르기가 함께 걸렸으면 무엇이 비웠는지
// 모르므로 기본 문구를 둔다(web_quvi EvalViewController 의 emptyRunNotOnVersion).
function runNotOnVersion(a, total) {
    return total === 0 && !!(a.run || a.ofRun) && !a.groups.length && !a.changed && !(a.table && a.column)
        && !(a.q || '').trim() && !(a.evalCaseIds || '').trim();
}

/** 목록을 다시 그렸다 — 결과·거르기·page 바·분류 칸을 그 위에 맞춘다(web_quvi replaceListFragment). */
function replaceListFragment(html) {
    const container = el('evalListContainer');
    if (!container) return;
    const scroller = el('evalDetail');
    const scrollTop = scroller ? scroller.scrollTop : 0;
    container.innerHTML = html;
    syncCurrentPageFromDom();
    syncHeldOutNote();
    // 범위 밖 page 를 붙였으면(지운 뒤 마지막 page 가 빈 자리) 주소도 따른다.
    if (F().getAddress().no == null && (F().getAddress().page || 0) !== currentPage) {
        F().setAddress({ page: currentPage }, { push: false, kind: 'open' });
    }
    EvalUIHelpers.showReadOnlyNotice();
    EvalResultRenderer.renderAllVisible();
    applyLatestResults();
    F().applyStatus();
    if (scroller) scroller.scrollTop = scrollTop;
    renderPagination();
    EvalCaseNav.render();
}

// 목록이 빼놓은 Held-out Eval Case 의 수 — 지금 거르기에 드는 것만 센다. 뺀 것이 없으면 서지 않는다.
function syncHeldOutNote() {
    const note = el('evalHeldOutNote');
    const frag = document.querySelector('#evalListContainer .eval__list-fragment');
    if (!note) return;
    const n = frag ? parseInt(frag.dataset.heldOut, 10) || 0 : 0;
    note.hidden = !n;
    if (n) el('evalHeldOutText').textContent = t('eval.heldOut.notShown', n);
}

// 페이지 바 — 조각이 싣는 현재·전체 page 로 링크를 그린다. 주소의 page 는 1 부터다.
function renderPagination() {
    const nav = el('evalPagination');
    const frag = document.querySelector('#evalListContainer .eval__list-fragment');
    syncEmptyGuide();
    if (!nav) return;
    const total = frag ? parseInt(frag.dataset.totalPages, 10) || 0 : 0;
    nav.hidden = total <= 1;
    if (total <= 1) return;
    const cur = (parseInt(frag.dataset.currentPage, 10) || 0) + 1;
    const a = F().getAddress();
    const href = (n) => F().casesRoot() + casesQuery(Object.assign({}, a, { no: null, page: n - 1 }));
    const link = (n, label, aria, disabled) => {
        if (disabled) return '<span class="button button--dark button--sm" aria-disabled="true">' + label + '</span>';
        const current = n === cur && !aria;
        return '<a class="button button--sm ' + (current ? 'button--primary' : 'button--dark') + '" href="' + esc(href(n)) + '" data-page="' + (n - 1) + '"'
            + (aria ? ' aria-label="' + esc(aria) + '"' : (current ? ' aria-current="page"' : '')) + '>' + label + '</a>';
    };
    const parts = [link(cur - 1, '‹', t('eval_main.page.prev'), cur <= 1)];
    pageWindow(cur, total).forEach(n => {
        parts.push(n === null ? '<span class="eval__page-gap">…</span>' : link(n, String(n), null, false));
    });
    parts.push(link(cur + 1, '›', t('eval_main.page.next'), cur >= total));
    nav.querySelector('.admin-pagination__inner').innerHTML = parts.join('');
}

// 거르기 없이 읽은 목록이 0 건이면 지금 version 에 Eval Case 가 없다 — 걸 것 없는 거르기 줄·빈 표를 걷고 안내 카드 한 곳에서
// 「없음」과 만드는 길을 말한다. 거르기가 걸렸으면 0 건은 「맞는 것 없음」이라 줄을 남기고, Held-out 만 있어 0 건이면 없는 것이 아니다.
function syncEmptyGuide() {
    const frag = document.querySelector('#evalListContainer .eval__list-fragment');
    // 목록을 받기 전의 읽는 중 줄 — 아래에서 카드와 목록 중 하나를 정하므로 걷는다. 목록이 없으면(연 Eval Case) 걷어 둔다.
    const pending = el('evalListPending');
    if (pending) pending.hidden = true;
    const guide = el('evalEmptyGuide');
    if (!guide) return;
    const on = !!frag && frag.dataset.totalElements === '0' && frag.dataset.heldOut === '0' && !frag.querySelector('.alert--error')
        && F().getAddress().no == null && !F().hasFilter();
    guide.hidden = !on;
    const listView = el('evalListView');
    ['.eval__list-head', '#evalListContainer'].forEach(sel => {
        const node = listView && listView.querySelector(sel);
        if (node) node.hidden = on;
    });
    if (F().getAddress().no == null) showListOnlyMenuItems(!on);
}

// 목록을 받는 동안 — 거르기 줄·표 대신 읽는 중 줄 하나만 선다(web_quvi 의 listPending).
function showListPending() {
    const listView = el('evalListView');
    const pending = el('evalListPending');
    if (pending) pending.hidden = false;
    const guide = el('evalEmptyGuide');
    if (guide) guide.hidden = true;
    ['.eval__list-head', '#evalListContainer'].forEach(sel => {
        const node = listView && listView.querySelector(sel);
        if (node) node.hidden = true;
    });
    const container = el('evalListContainer');
    if (container) container.innerHTML = '';
}

// in-flight 목록 읽기 세대 — 먼저 시작된 응답이 최신 응답을 덮지 않게.
let listReqSeq = 0;
// 마지막으로 목록을 청한 version — 같은 version 을 거듭 다시 읽지 않게.
let listRequestedVersionId = null;

async function loadEvalPage(page) {
    if (F().getAddress().no != null) return;   // 케이스를 연 동안은 목록이 없다
    const seq = ++listReqSeq;
    listRequestedVersionId = EvalUIHelpers.getVersionId();
    const a = F().getAddress();
    let html;
    try {
        const list = await EvalAPI.evalCases(listFilter(a));
        if (seq !== listReqSeq) return;
        const paged = Object.assign(pageOf(list.tests || [], page || 0, PAGE_SIZE), { versionId: list.versionId, heldOutNotShown: list.heldOutNotShown });
        html = listFragmentHtml(paged, null, emptyListKey(a, paged));
    } catch (e) {
        if (seq !== listReqSeq) return;
        // web_quvi 는 목록을 못 읽은 까닭을 목록 자리에 실었다 — 빈 목록이 아니라 오류다.
        html = listFragmentHtml(null, e.message);
    }
    replaceListFragment(html);
}

// ── 결과 — 케이스별 최신 결과, 또는 주소의 run 의 결과 ──

let latestResultsCache = null; // Array<EvalRunResultDto>
let loadedVersionId;           // latestResultsCache 를 채운 versionId — 뒤늦은 Branch 확정 감지용
let latestReqSeq = 0;
// run 고정 표시 — 주소의 `run=` 이 고른 run 의 결과만 그린다(최신 결과로 덮지 않음). 칩의 ×·거르기 초기화로 꺼진다.
let hydrateMode = false;
let pinnedRunId = null;
let hydrating = false;
let hydrateSeq = 0;
let hydratedVersionId = null;

function getActiveVersionId() {
    const v = EvalUIHelpers.activeVersion();
    return v ? String(v.versionId) : null;
}

function notifyResults() {
    EvalCaseNav.render();
    EvalCasePage.resultsChanged();
}

// 받는 중인 최신 결과 — 목록과 Eval Case 페이지가 함께 청하면 같은 답을 기다린다(web_quvi 는 둘이 따로 물었다).
let latestInFlight = null;

function ensureLatestResults() {
    if (latestResultsCache) return Promise.resolve(latestResultsCache);
    // 지금 Branch 가 정해지기 전에는 묻지 않는다 — 정해지면 version 줄의 다시 읽기가 다시 읽는다.
    const versionId = EvalUIHelpers.viewVersionId() || getActiveVersionId();
    if (!versionId) return Promise.resolve(null);
    if (latestInFlight && latestInFlight.versionId === versionId && latestInFlight.seq === latestReqSeq) return latestInFlight.promise;
    const seq = ++latestReqSeq;
    const promise = (async () => {
        try {
            const results = await EvalAPI.latestResults(EvalUIHelpers.viewVersionId());
            if (seq !== latestReqSeq) return latestResultsCache;
            latestResultsCache = results;
            loadedVersionId = versionId;
            return latestResultsCache;
        } catch (e) {
            reportLatestResultsFailure(seq, e && e.message);
            return null;
        }
    })();
    const entry = { versionId, seq, promise };
    latestInFlight = entry;
    promise.then(() => { if (latestInFlight === entry) latestInFlight = null; });
    return promise;
}

// 실패를 삼키면 결과가 있는 케이스가 "한 번도 안 돌린 케이스" 로 그려지고 상태 거르기도 빈다 — 그래서 알린다.
function reportLatestResultsFailure(seq, cause) {
    if (seq !== latestReqSeq) return;
    console.warn('latest-results failed', cause);
    EvalUIHelpers.showAlert(t('eval_main.run.loadResultsFailed', cause), 'failure');
}

// 결과 상세는 결과 하나에 한 번만 받는다 — Eval Case 페이지와 주소의 run 을 따르는 목록이 같은 결과를 함께 청하면 같이 기다린다.
const detailInFlight = new Map(); // resultId(문자열) → Promise<EvalRunResultDto>

function fetchResultDetail(resultId) {
    const key = String(resultId);
    if (detailInFlight.has(key)) return detailInFlight.get(key);
    const p = EvalAPI.resultDetail(resultId);
    detailInFlight.set(key, p);
    p.then(() => detailInFlight.delete(key), () => detailInFlight.delete(key));
    return p;
}

/** 상세(결과표·턴·Trajectory 인자)를 store 엔트리에 얹는다 — 교체가 아니라 in-place merge 다. */
function applyResultDetail(entry, dto) {
    if (!entry.evalResult) entry.evalResult = {};
    entry.evalResult.goldRowCount = dto.goldResultPreview
        ? dto.goldResultPreview.totalRows
        : (dto.goldResult && Array.isArray(dto.goldResult.rows) ? dto.goldResult.rows.length : 0);
    entry.evalResult.predRowCount = dto.predResultPreview
        ? dto.predResultPreview.totalRows
        : (dto.predResult && Array.isArray(dto.predResult.rows) ? dto.predResult.rows.length : 0);
    const goldFull = sqlResultToPreview(dto.goldResult, entry.evalResult.goldRowCount);
    const predFull = sqlResultToPreview(dto.predResult, entry.evalResult.predRowCount);
    if (goldFull) entry.goldResultPreview = goldFull;
    if (predFull) entry.predResultPreview = predFull;
    if (Array.isArray(dto.turnResults)) entry.turnResults = dto.turnResults;
    if (Array.isArray(dto.toolCallSteps)) entry.toolCallSteps = dto.toolCallSteps;
    if (Array.isArray(dto.goldRewrites)) entry.goldRewrites = dto.goldRewrites;
    if (Array.isArray(dto.predRewrites)) entry.predRewrites = dto.predRewrites;
    if (dto.goldUnshapedSql != null) entry.goldUnshapedSql = dto.goldUnshapedSql;
    if (dto.predUnshapedSql != null) entry.predUnshapedSql = dto.predUnshapedSql;
    entry._detailLoaded = true;
    return entry;
}

/** Eval Case 페이지에서 그 케이스의 결과표 전부를 받아 미리보기를 대신한다. 실패하면 결과 칸에 받지 못했다고 적는다. */
async function ensureResultDetail(evalCaseId) {
    const entry = EvalStore.get(evalCaseId);
    if (!entry || entry._detailLoaded || entry.resultId == null) return;
    let dto;
    try {
        dto = await fetchResultDetail(entry.resultId);
    } catch (e) { detailFailed(evalCaseId, entry, e && e.message); return; }
    if (entry._detailLoaded || EvalStore.get(evalCaseId) !== entry) return;
    if (!dto || dto.id == null || String(dto.id) !== String(entry.resultId)) return;
    applyResultDetail(entry, dto);
    EvalResultRenderer.renderEvalArea(evalCaseId, entry);
}

function detailFailed(evalCaseId, entry, cause) {
    entry._detailError = cause || '';
    if (EvalStore.get(evalCaseId) === entry) EvalResultRenderer.renderEvalArea(evalCaseId, entry);
}

function applyLatestResults() {
    // 과거 run 표시 중에는 version 기준 최신 결과를 섞지 않는다 — 한 화면에 두 run 이 섞인다.
    if (hydrateMode || !latestResultsCache) return;
    // latest-per-test 라 케이스마다 출처 run 이 다르다 — 최신 run 의 것이 아니면 「이전 실행」으로 표시한다.
    const latest = latestRunId();
    EvalStore.keys().forEach(evalCaseId => {
        const current = EvalStore.get(evalCaseId);
        if (markEarlierRun(current, latest)) EvalResultRenderer.renderRow(evalCaseId, current);
    });
    latestResultsCache.forEach(dto => {
        const evalCaseId = dto.evalCaseId;
        if (evalCaseId == null) return;
        const current = EvalStore.get(evalCaseId);
        if (current && (current.resultId != null || current.pending || !isEarlierRun(dto.runId, latest))) return;
        const mapped = mapLatestResult(dto, latest);
        EvalStore.set(evalCaseId, mapped);
        EvalResultRenderer.renderRow(evalCaseId, mapped);
    });
    notifyResults();
}

function mapLatestResult(dto, latest) {
    const mapped = mapLatestDto(dto);
    mapped.stale = isEarlierRun(mapped.runId, latest);
    return mapped;
}

function isEarlierRun(runId, latest) {
    return latest != null && runId != null && runId < latest;
}

function markEarlierRun(entry, latest) {
    if (!entry || entry.pending) return false;
    const stale = isEarlierRun(entry.runId, latest);
    if (!!entry.stale === stale) return false;
    entry.stale = stale;
    return true;
}

async function loadAndRenderLatestResults() {
    if (!latestResultsCache) EvalCasePage.resultsLoading();
    await ensureLatestResults();
    applyLatestResults();
    F().applyStatus();
    EvalCasePage.resultsArrived();
}

// "가장 최근 run" 은 고른 version 의 결과만으로 정한다 — base 에서 채운 행은 제 표시(origin)가 따로 있다.
function latestRunId() {
    return (latestResultsCache || []).reduce((max, dto) =>
        (dto.origin !== 'baseline' && dto.runId != null && dto.runId > max ? dto.runId : max), 0) || null;
}

const HYDRATE_RUN_PAGE_SIZE = 20;

/**
 * run 의 결과를 지금 version 의 Eval Case 에 얹는다. 결과는 그 run 의 version 행을 가리키므로 짝(ReadEval runCases viewVersionId)이
 * case_key 로 옮긴 id 를 쓴다 — 다른 Branch 의 run 도 지금 목록의 케이스에 선다. `isCurrent()` 가 false 가 되면 손대지 않고 끝난다.
 */
async function hydrateFromRun(runId, isCurrent) {
    const none = { ids: [], nos: [] };
    const viewOf = new Map();
    const nos = [];
    try {
        const v = EvalUIHelpers.getVersionId();
        hydratedVersionId = v;
        const data = await EvalAPI.runCases(runId, v ? { viewVersionId: Number(v) } : {});
        if (!isCurrent()) return none;
        ((data && data.rows) || []).forEach(r => {
            if (r.now && r.now.resultId != null && r.viewEvalCaseId != null) {
                viewOf.set(String(r.now.resultId), r.viewEvalCaseId);
                if (r.viewDisplayNo != null) nos.push(r.viewDisplayNo);
            }
        });
    } catch (e) { /* 짝을 못 받으면 결과가 가리키는 id 그대로 — 같은 version 의 run 이면 그것이 맞다 */ }
    if (!isCurrent()) return none;
    const hydratedIds = [];
    let after = 0;
    let heldOut = 0;
    try {
        while (true) {
            const page = await EvalAPI.runResults(runId, { after: after, size: HYDRATE_RUN_PAGE_SIZE });
            if (!isCurrent()) return none;
            heldOut += (page && page.heldOutNotShown) || 0;
            ((page && page.results) || []).forEach(dto => {
                if (dto == null) return;
                const target = viewOf.size ? viewOf.get(String(dto.id)) : dto.evalCaseId;
                if (target == null) return;
                const current = EvalStore.get(target);
                if (!(current && current._detailLoaded && String(current.resultId) === String(dto.id))) {
                    EvalStore.set(target, mapLatestDto(dto));
                }
                hydratedIds.push(target);
            });
            if (!page || !page.hasMore) break;
            after = page.lastResultId;
        }
    } catch (e) {
        if (!isCurrent()) return none;
        EvalUIHelpers.showAlert(t('eval_main.run.loadResultsFailed', e && e.message), 'failure');
        return none;
    }
    EvalResultRenderer.renderAllVisible();
    F().applyStatus();
    notifyResults();
    if (hydratedIds.length === 0) {
        // Held-out 결과만 있는 run 은 저장된 결과가 없는 것이 아니다 — 목록의 Held-out 건수가 말한다.
        if (!heldOut) EvalUIHelpers.showAlert(t('eval_main.run.noSavedResults'), 'warning');
        return none;
    }
    return { ids: hydratedIds, nos: nos.length ? nos : hydratedIds };
}

function renderPinnedNotice(runId) {
    const box = el('evalPinnedNotice');
    if (!box) return;
    box.hidden = !runId;
    if (!runId) return;
    const text = el('evalPinnedText');
    if (text) text.textContent = t('eval_main.pinned.text', runId);
    const link = el('evalPinnedRunLink');
    if (link) {
        link.href = EvalUIHelpers.getViewBasePath() + '/eval/runs/' + encodeURIComponent(runId);
        link.textContent = t('eval_explorer.case.openRun', runId);
    }
}

/**
 * 주소의 run 을 따른다. run 을 고르면 그 run 의 결과로, 걷으면 선택 version 의 최신 결과로 채운다. 어느 쪽이든 먼저 화면을 비운다 —
 * 서로 다른 run 의 결과가 한 목록에 섞이면 어떤 행이 어느 실행의 것인지 구분할 방법이 없다.
 */
async function followRunAddress(repair) {
    const runId = F().getAddress().run;
    renderPinnedNotice(runId);
    if (!repair && String(runId || '') === String(pinnedRunId || '')) return;
    const mine = ++hydrateSeq;
    if (!runId) {
        hydrateMode = false;
        hydrating = false;
        pinnedRunId = null;
        latestResultsCache = null;
        clearResults();
        await loadAndRenderLatestResults();
        return;
    }
    hydrateMode = true;
    pinnedRunId = runId;
    clearResults();
    hydrating = true;
    const hydrated = await hydrateFromRun(runId, () => mine === hydrateSeq);
    if (mine !== hydrateSeq) return;
    hydrating = false;
    notifyResults();
    if (!hydrated.ids.length) return;
    EvalCasePage.resultsArrived();
}

function clearResults() {
    EvalStore.clearAll();
    document.querySelectorAll('#evalListContainer .data-grid__row[data-eval-case-id], #evalCaseView [data-eval-case][data-eval-case-id]').forEach(node => {
        const evalCaseId = parseInt(node.dataset.evalCaseId, 10);
        if (!isNaN(evalCaseId)) EvalResultRenderer.clearRow(evalCaseId);
    });
    F().applyStatus();
    notifyResults();
}

// ── 탐색기 — 목록과 연 Eval Case 는 한 문서에 함께 서지 않는다(같은 결과 칸 id 가 두 벌이 된다). ──

function showListView() {
    const listView = el('evalListView');
    const caseView = el('evalCaseView');
    EvalCasePage.close();
    if (caseView) { caseView.hidden = true; caseView.innerHTML = ''; }
    if (listView) listView.hidden = false;
    showListOnlyMenuItems(true);
    const container = el('evalListContainer');
    if (container && !container.querySelector('.eval__list-fragment')) {
        showListPending();
        loadEvalPage(F().getAddress().page);
    } else {
        syncEmptyGuide();
    }
    EvalCaseNav.render();
}

function showCaseView(no) {
    const listView = el('evalListView');
    const caseView = el('evalCaseView');
    const container = el('evalListContainer');
    if (container) container.innerHTML = '';
    syncEmptyGuide();
    if (listView) listView.hidden = true;
    if (caseView) caseView.hidden = false;
    showListOnlyMenuItems(false);
    EvalCasePage.open(no);
    EvalCaseNav.render();
    const scroller = el('evalDetail');
    if (scroller) scroller.scrollTop = 0;
}

// 머리줄 ⋯ 에서 목록 전체에 하는 일은 목록에서만 선다.
function showListOnlyMenuItems(on) {
    const root = el(ROOT);
    if (!root) return;
    root.querySelectorAll('[data-list-only]').forEach(node => { node.hidden = !on; });
}

function openCase(no, push) {
    F().setAddress({ no: no }, { push: push !== false, kind: 'open' });
    showCaseView(no);
}

function showList(push) {
    if (F().getAddress().no != null) F().setAddress({ no: null }, { push: push !== false, kind: 'open' });
    showListView();
}

// ── version 축 — 목록은 지금 Branch 의 Eval Case ──

// 목록이 지금 Branch 의 것이 아니면 다시 읽는다. 다른 Version 의 Eval Case 를 보는 중이면 그 Version 에 머문다.
function reloadListIfVersionChanged() {
    if (EvalUIHelpers.viewVersionId()) return;
    const v = getActiveVersionId();
    const frag = document.querySelector('#evalListContainer .eval__list-fragment, #evalCaseView [data-eval-scope]');
    if (!v || !frag) return;
    if (String(v) === String(frag.dataset.versionId) || String(v) === String(listRequestedVersionId)) return;
    listRequestedVersionId = v;
    if (F().getAddress().no != null) EvalCasePage.open(F().getAddress().no);
    else loadEvalPage(currentPage);
}

/** version 줄이 지금 Branch 를 다시 읽었다 — web_quvi 의 `eval-version-select:loaded`. */
function onVersionLoaded() {
    if (!shown()) return;
    EvalUIHelpers.showReadOnlyNotice();
    reloadListIfVersionChanged();
    EvalCaseNav.refresh();
    EvalCasePage.versionLoaded();
    // run 고정 표시는 그 run 을 version 과 무관하게 보인다 — 다만 목록이 다른 version 으로 다시 읽히면 행의 id 가 달라지므로 다시 짝짓는다.
    if (hydrateMode) {
        if (String(EvalUIHelpers.getVersionId() || '') !== String(hydratedVersionId || '')) followRunAddress(true);
        return;
    }
    const v = EvalUIHelpers.viewVersionId() || getActiveVersionId();
    if (String(v) === String(loadedVersionId)) return;
    EvalCaseNav.invalidate();
    EvalSlReferences.clearAll();
    latestResultsCache = null;
    clearResults();
    loadAndRenderLatestResults();
}

// ── 메뉴 — 누르면 열고, 항목·바깥·Esc 면 닫는다 ──

function closeMenus(except) {
    const root = el(ROOT);
    if (!root) return;
    root.querySelectorAll('.menu__list:not([hidden])').forEach(list => {
        if (list === except) return;
        list.hidden = true;
        const trigger = list.parentElement && list.parentElement.querySelector('.menu__trigger');
        if (trigger) trigger.setAttribute('aria-expanded', 'false');
    });
}

// 거르기 줄이 꺾이면 trigger 가 줄의 어느 쪽에 설지 모른다 — 왼쪽 맞춤 목록이 판 오른쪽으로 빠지면 trigger 의 오른쪽 끝에 맞추고,
// 그래도 판 밖이면 판 안쪽 끝에 붙인다.
function fitMenuInside(list, trigger) {
    if (!list.classList.contains('menu__list--start')) return;
    list.style.removeProperty('left');
    list.style.removeProperty('right');
    const box = (trigger.closest('.explorer__detail') || document.documentElement).getBoundingClientRect();
    const width = list.getBoundingClientRect().width;
    const at = trigger.getBoundingClientRect();
    let left = at.left;
    if (left + width > box.right) left = at.right - width;
    left = Math.max(box.left, Math.min(left, box.right - width));
    if (left === at.left) return;
    list.style.left = (left - at.left) + 'px';
}

function onMenuClick(e) {
    const trigger = e.target.closest('.menu__trigger');
    if (trigger && trigger.closest('#' + ROOT)) {
        const list = trigger.parentElement.querySelector('.menu__list');
        if (!list) return true;
        const open = list.hidden;
        closeMenus(list);
        list.hidden = !open;
        trigger.setAttribute('aria-expanded', open ? 'true' : 'false');
        if (open) { fitMenuInside(list, trigger); const first = list.querySelector('.menu__item'); if (first) first.focus(); }
        return true;
    }
    return false;
}

// 바깥을 누르면 닫는다 — 메뉴 안의 것을 눌러 그 자리를 다시 그리면 e.target 은 이미 떨어져 나가 있다: 누른 길(composedPath)로 본다.
function onDocumentClick(e) {
    if (!shown() || (e.target.closest && e.target.closest('.menu__trigger') && e.target.closest('#' + ROOT))) return;
    const inMenu = e.composedPath
        ? e.composedPath().some(n => n.classList && n.classList.contains('menu'))
        : !!(e.target.closest && e.target.closest('.menu'));
    if ((e.target.closest && e.target.closest('.menu__item')) || !inMenu) closeMenus(null);
}

function onKeydown(e) {
    if (e.key !== 'Escape') return;
    const open = document.querySelector('#' + ROOT + ' .menu__list:not([hidden])');
    if (!open) return;
    closeMenus(null);
    const trigger = open.parentElement.querySelector('.menu__trigger');
    if (trigger) trigger.focus();
    e.stopPropagation();
}

// ── 손잡이 ──

let rowOpenTimer = null;
const ROW_OPEN_DELAY_MS = 250;

function onClick(e) {
    if (onMenuClick(e)) return;

    // 페이지 바의 링크 — 보고 있는 page 는 주소에 산다.
    const pageBtn = e.target.closest('#evalPagination a[data-page]');
    if (pageBtn && !e.metaKey && !e.ctrlKey && !e.shiftKey && e.button === 0) {
        e.preventDefault();
        const page = parseInt(pageBtn.dataset.page, 10);
        if (!isNaN(page)) {
            F().setAddress({ page: page }, { push: true, kind: 'open' });
            loadEvalPage(page);
        }
        return;
    }

    // Eval Case 열기·뒤로(Eval Cases) — 같은 화면 안에서 연다(앱 안 링크라 새 탭은 없다).
    const caseLink = e.target.closest('[data-case-open]');
    if (caseLink && e.button === 0) {
        const no = parseInt(caseLink.dataset.caseOpen || (caseLink.getAttribute('href') || '').replace(/^.*\/cases\/(\d+).*$/, '$1'), 10);
        if (!isNaN(no)) { e.preventDefault(); openCase(no, true); }
        return;
    }
    // 다른 Version 의 Eval Case 에서는 목록을 세우지 않는다 — 링크대로 화면을 다시 세워 지금 Branch 의 목록으로 간다.
    if (e.target.closest('[data-case-back]') && e.button === 0) {
        if (EvalUIHelpers.viewVersionId()) return;
        e.preventDefault();
        showList(true);
        return;
    }

    // 행의 빈 자리 — 그 Eval Case 페이지로 간다(번호 링크와 같은 길). 링크·단추는 제 일을 하고, 질문을 끌어 고른 글자는
    // 복사하게 둔다. 두 번·세 번 눌러 단어·줄을 고르는 클릭도 옮기지 않는다 — 옮기기를 더블클릭 간격만큼 미뤄 두고 다음 클릭이 오면 거둔다.
    const rowInner = e.target.closest('#evalListContainer .data-grid__row-inner');
    if (rowInner && !e.target.closest('a, button, input, label, select, textarea')) {
        clearTimeout(rowOpenTimer);
        if (e.detail > 1 || String((window.getSelection && window.getSelection()) || '')) return;
        const link = rowInner.querySelector('[data-case-open]');
        const no = link ? parseInt(link.dataset.caseOpen, 10) : NaN;
        if (isNaN(no)) return;
        rowOpenTimer = setTimeout(() => {
            if (!String((window.getSelection && window.getSelection()) || '')) openCase(no, true);
        }, ROW_OPEN_DELAY_MS);
        return;
    }

    if (e.target.closest('#evalClearResultsBtn')) { clearResults(); return; }
    if (e.target.closest('#evalProfilesBtn')) { openProfiles(); return; }
    if (e.target.closest('#evalDefaultsBtn')) openDefaults();
}

/** 다른 Eval 화면이 쓰는 창구 — web_quvi 의 `window.EvalCases`. */
export const EvalCases = {
    openCase,
    showList,
    ensureLatestResults,
    ensureResultDetail,
    resultDetail: fetchResultDetail,
    applyResultDetail,
    mapResult: (dto) => mapLatestDto(dto),
    isPinned: () => hydrateMode,
    // 목록이 그릴 결과(최신 결과 또는 주소의 run 의 결과)를 아직 받지 못했다 — store 가 비어 있어도 "돌리지 않았다" 가 아니다.
    resultsPending: () => hydrateMode ? hydrating : !latestResultsCache,
    // 최신 결과를 아직 묻지 않았다 — 지금 Branch 가 정해지기를 기다린다.
    awaitingBranch: () => !latestResultsCache && !getActiveVersionId(),
    pinnedRunId: () => pinnedRunId,
    latestResult: (evalCaseId) => {
        const dto = (latestResultsCache || []).find(d => d.evalCaseId === evalCaseId);
        return dto ? mapLatestResult(dto, latestRunId()) : null;
    },
    renderPagination,

    /** 한 번만 부른다 — web_quvi 의 DOMContentLoaded 가 걸던 손잡이. */
    mount() {
        const root = el(ROOT);
        F().init(root, { loadPage: (page) => loadEvalPage(page) });
        EvalCaseNav.init(root);
        EvalSqlLayers.bind(root);
        root.addEventListener('click', onClick);
        document.addEventListener('click', onDocumentClick);
        document.addEventListener('keydown', onKeydown);
        F().subscribe((state, kind) => {
            if (kind === 'list' || kind === 'open') followRunAddress();
        });
        VersionBar.onChange(onVersionLoaded);
        document.addEventListener('visibilitychange', () => {
            if (document.visibilityState !== 'visible' || !shown()) return;
            EvalSlReferences.dropOnVisible();
            // 다른 곳에서 Eval Case 를 지웠으면 남은 번호가 당겨진다 — 색인만 다시 받으면 행은 옛 번호로 남는다
            loadEvalPage(F().getAddress().page);
            EvalCaseNav.onVisible();
            EvalCasePage.onVisible();
        });
    },

    /** 화면이 설 때마다 — 새로 연 페이지처럼. 지난 결과·고정한 run 은 남지 않는다. */
    async open() {
        // web_quvi 의 편집·새 Eval Case·업로드 화면 주소는 그 자리로 갈아 적는다 — 앱에 그 화면은 없다.
        const moved = legacyCaseWriteAddress(frameLocation.pathname);
        if (moved) return redirect(moved);
        latestResultsCache = null;
        latestInFlight = null;
        latestReqSeq++;
        loadedVersionId = undefined;
        hydrateMode = false;
        pinnedRunId = null;
        hydrateSeq++;
        EvalStore.clearAll();
        F().enter();
        const caseView = el('evalCaseView');
        if (caseView) caseView.innerHTML = '';
        const container = el('evalListContainer');
        if (container) container.innerHTML = '';
        await VersionBar.load().catch(() => null);
        const a = F().getAddress();
        if (a.no != null) showCaseView(a.no);
        else showListView();
        EvalUIHelpers.showReadOnlyNotice();
        // 색인·분류도 새로 연 페이지처럼 다시 받는다 — 그사이 다른 곳(agent·다른 탭)이 Eval Case 를 고쳤을 수 있다.
        EvalCaseNav.invalidate();
        EvalCaseNav.refresh();
        if (a.run) await followRunAddress(true);
        else if (getActiveVersionId() || EvalUIHelpers.viewVersionId()) await loadAndRenderLatestResults();
    },

    /** 같은 화면 안의 뒤로 가기 — web_quvi 의 popstate. */
    pop() {
        const before = F().reloadFromLocation();
        const now = F().getAddress();
        if (now.no != null) {
            if (before.no !== now.no) showCaseView(now.no);
        } else if (before.no != null) {
            showListView();
        } else {
            loadEvalPage(now.page || 0);
        }
        F().applyStatus();
        EvalCaseNav.refresh();
        // 주소의 version= 이 갈렸으면 같은 run 이어도 짝을 다시 짓는다 — 짝은 읽는 Version 의 행 id 다.
        return followRunAddress(hydrateMode && String(EvalUIHelpers.getVersionId() || '') !== String(hydratedVersionId || ''));
    }
};
