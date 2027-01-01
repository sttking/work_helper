// web_quvi eval/eval/eval-filters.js 의 사본 — Eval Cases 화면의 거르기 상태. 상태는 주소에 산다(eval-address.js).
//
// 서버가 거르는 것(검색어·검색 대상·번호)과 화면이 거르는 것(판정 — 실행 결과라 서버 목록에 없다)이 있고, 분류 묶음·"이 Branch 가
// 바꾼 묶음"·Element 거르기도 서버가 건다 — 목록 읽기에는 그 낱값(축·묶음 키·바뀐 묶음 여부·table·column)만 실린다.
//
// 맨 주소(`/admin/eval/cases`)로 들어오면 이 문서에서 마지막으로 걸어 둔 거르기로 되돌린다. 주소에 무엇이든 적혀 있으면 주소가
// 이긴다. 다른 것: 주소는 frame-history 에 살고, 지난 거르기는 sessionStorage 대신 module 에 산다(cases-tab-link.js).
// 내보내기(CSV·Excel·JSON)는 없다 — 도구가 없고 앱 frame 은 파일을 내려받지 못한다.
import { parseCasesAddress, casesAddress, casesQuery, withFilter, isBareCasesSearch, needsListReload } from './eval-address.js';
import { EvalStore } from './eval-store.js';
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalCaseNav } from './eval-case-nav.js';
import { rememberCasesAddress, rememberedCasesAddress } from './cases-tab-link.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';

let state = parseCasesAddress('', '');
let screenRoot = null;
// 다른 화면이 서 있는 동안 이 주소는 지난 것이다 — 읽을 Version 을 정하는 자리(EvalUIHelpers)가 Eval Cases 화면에서만 읽는다.
EvalUIHelpers.readCasesAddressWith(() => (screenRoot && !screenRoot.hidden ? state : null));
let loadPage = () => {};
let initialized = false;
let debounceTimer = null;
const listeners = new Set();

export function casesRoot() {
    return frameLocation.pathname.replace(/\/cases(\/\d+)?\/?$/, '/cases');
}

function persist() {
    // page 도 남긴다 — 다른 화면에서 돌아온 사람이 보던 page 로 돌아오게
    rememberCasesAddress(casesQuery(Object.assign({}, state, { no: null })));
}

function clearPersisted() {
    rememberCasesAddress('');
}

/** 이 문서에서 마지막으로 본 목록 주소 — Eval Cases 탭 링크가 그리로 간다. */
export function rememberedListAddress() {
    return rememberedCasesAddress();
}

function restoreOnEntry() {
    if (!isBareCasesSearch(frameLocation.search)) return;
    const saved = rememberedListAddress();
    if (!saved) return;
    // 연 것(no)만 있는 빈 주소(/cases/{no}) 에도 조건을 되살린다 — "Eval Cases" 가 보던 거른 목록·page 로 돌아간다. 연 것은 주소의 것이 정본이다.
    state = Object.assign(parseCasesAddress(casesRoot(), saved), { no: state.no });
    frameHistory.replaceState(null, '', casesAddress(casesRoot(), state));
}

function writeUrl(push) {
    const url = casesAddress(casesRoot(), state);
    if (url !== frameLocation.pathname + frameLocation.search) {
        if (push) frameHistory.pushState(null, '', url); else frameHistory.replaceState(null, '', url);
    }
    persist();
}

function notify(kind) {
    listeners.forEach(fn => { try { fn(state, kind); } catch (e) { console.error('[EvalFilters] listener', e); } });
}

/**
 * 주소를 바꾼다. kind: 'list'(서버 목록을 다시 받는 거르기) · 'status'(화면 거르기) · 'nav'(navigator 묶음·축) ·
 * 'open'(연 것만 바뀜). 목록 거르기가 바뀌면 첫 page 부터 다시 받는다.
 */
function setAddress(patch, opts) {
    const o = opts || {};
    const listFilter = needsListReload(state, Object.assign({}, state, patch));
    state = listFilter ? withFilter(state, patch) : Object.assign({}, state, patch);
    writeUrl(o.push !== false);
    syncUi();
    const kind = o.kind || (listFilter ? 'list' : ('status' in patch ? 'status' : 'open'));
    if (kind === 'status') { applyStatusFilter(); return; }
    if (kind === 'list' && state.no == null && o.reload !== false) loadPage(state.page || 0);
    notify(kind);
}

/** popstate·화면이 다시 설 때 — 주소가 정본이다. */
function reloadFromLocation() {
    const before = state;
    state = parseCasesAddress(frameLocation.pathname, frameLocation.search);
    persist();
    syncUi();
    return before;
}

function setActive(container, attr, value) {
    if (!container) return;
    container.querySelectorAll('[' + attr + ']').forEach(btn => {
        const on = btn.getAttribute(attr) === value;
        btn.classList.toggle('segmented__option--active', on);
        btn.setAttribute('aria-pressed', on ? 'true' : 'false');
    });
}

function syncUi() {
    const q = document.getElementById('evalFilterQ');
    if (q && document.activeElement !== q && q.value !== state.q) q.value = state.q;
    const searchIn = document.getElementById('evalFilterSearchIn');
    if (searchIn && searchIn.value !== state.searchIn) searchIn.value = state.searchIn;
    setActive(document.getElementById('evalFilterStatusGroup'), 'data-status', state.status);
    renderChips();
    updateFilterUiCounters();
}

function chip(label, removeKey, tooltip) {
    const esc = DOMUtils.escapeHtml;
    return '<span class="pill pill--blue pill--rounded eval__chip"' + (tooltip ? ' data-tooltip="' + esc(tooltip) + '"' : '') + '>'
        + esc(label)
        + '<button type="button" class="eval__chip-x" data-filter-remove="' + removeKey + '" aria-label="'
        + esc(I18n.t('eval_explorer.filter.removeChip', label)) + '">×</button></span>';
}

function renderChips() {
    const box = document.getElementById('evalFilterChips');
    if (!box) return;
    const parts = [];
    // 고른 run 도 거르기다 — 걷는 자리가 다른 거르기와 같아야 한다(칩의 ×·거르기 초기화). 화면 머리의 알림은 표시만 한다.
    if (state.run) parts.push(chip(I18n.t('eval_explorer.filter.runChip', state.run), 'run'));
    if (state.ofRun) parts.push(chip(I18n.t('eval_explorer.filter.ofRunChip', state.ofRun), 'ofRun'));
    if (state.table && state.column) parts.push(chip(I18n.t('eval_explorer.filter.elementChip', state.table + '.' + state.column), 'column'));
    if (state.groups.length) {
        const label = state.groups.length === 1 ? EvalCaseNav.groupLabel(state.groups[0]) : null;
        parts.push(chip(label ? I18n.t('eval_explorer.filter.groupChip', label)
            : I18n.t('eval_explorer.filter.groupsChip', state.groups.length), 'groups'));
    }
    if (state.changed) parts.push(chip(I18n.t('eval_explorer.nav.changed'), 'changed'));
    box.innerHTML = parts.join('');
}

function buildFilterQuery() {
    const parts = [];
    if (state.q && state.q.trim() !== '') parts.push('q=' + encodeURIComponent(state.q));
    if (state.searchIn && state.searchIn !== 'question') parts.push('searchIn=' + encodeURIComponent(state.searchIn));
    const typed = (state.evalCaseIds || '').trim();
    if (typed) parts.push('evalCaseIds=' + encodeURIComponent(typed));
    if (state.by !== 'tables') parts.push('by=' + encodeURIComponent(state.by));
    if (state.by !== 'none') {
        state.groups.forEach(g => parts.push('group=' + encodeURIComponent(g)));
        if (state.changed) parts.push('changed=1');
    }
    if (state.table && state.column) parts.push('table=' + encodeURIComponent(state.table) + '&column=' + encodeURIComponent(state.column));
    // 고른 run 은 낱값 하나다 — 그 run 의 Eval Case 번호는 서버가 푼다(주소에 번호를 싣지 않는다).
    if (state.run) parts.push('run=' + encodeURIComponent(state.run));
    if (state.ofRun) parts.push('ofRun=' + encodeURIComponent(state.ofRun));
    return parts.join('&');
}

// 판정 거르기의 값 — 배지와 같은 규칙(verdictBucket). 실패 큐를 성격별로 가르는 것이 판정 다섯의 산출물이다.
function statusOf(evalCaseId) {
    if (!EvalStore.has(evalCaseId)) return 'notRun';
    switch (EvalUIHelpers.verdictBucket(EvalStore.get(evalCaseId))) {
        case 'pass': return 'success';
        case 'grain': return 'grain';
        case 'range': return 'range';
        case 'undecidable': return 'undecidable';
        case 'fail': return 'fail';
        case 'notRun': case 'pending': case 'notJudged': return 'notRun';
        default: return null;
    }
}

function matchesStatusFilter(evalCaseId) {
    return state.status === 'all' || statusOf(evalCaseId) === state.status;
}

function applyStatusFilter() {
    document.querySelectorAll('#evalListContainer .data-grid__row').forEach(row => {
        const evalCaseId = parseInt(row.dataset.evalCaseId, 10);
        if (isNaN(evalCaseId)) return;
        row.classList.toggle('hidden', !matchesStatusFilter(evalCaseId));
    });
    updateFilterUiCounters();
    notify('status');
}

function hasFilter() {
    return !!((state.q || '').trim() || (state.evalCaseIds || '').trim() || state.status !== 'all' || state.searchIn !== 'question'
        || state.groups.length || state.changed || state.run || state.ofRun || state.table);
}

// 판정별 건수는 navigator 의 색인을 든 EvalCaseNav 가 단다.
function updateFilterUiCounters() {
    const reset = document.getElementById('evalFilterResetBtn');
    if (reset) reset.hidden = !hasFilter();
}

function resetFilters() {
    clearPersisted();
    setAddress({ q: '', searchIn: 'question', evalCaseIds: '', status: 'all', groups: [], changed: false,
        run: null, ofRun: null, table: '', column: '' }, { push: true });
    if (state.status === 'all') applyStatusFilter();
}

function scheduleTyped(patch) {
    if (debounceTimer) clearTimeout(debounceTimer);
    debounceTimer = setTimeout(() => setAddress(patch, { push: false }), 300);
}

function attachListeners(root) {
    root.addEventListener('change', (e) => {
        if (e.target.id === 'evalFilterSearchIn') setAddress({ searchIn: e.target.value });
    });
    root.addEventListener('input', (e) => {
        if (e.target.id === 'evalFilterQ') scheduleTyped({ q: e.target.value });
    });
    root.addEventListener('click', (e) => {
        const status = e.target.closest('#evalFilterStatusGroup [data-status]');
        if (status) { setAddress({ status: status.dataset.status }); return; }
        if (e.target.closest('#evalFilterResetBtn')) { resetFilters(); return; }
        const remove = e.target.closest('[data-filter-remove]');
        if (remove) {
            e.preventDefault();
            const key = remove.dataset.filterRemove;
            if (key === 'run') setAddress({ run: null });
            else if (key === 'ofRun') setAddress({ ofRun: null });
            else if (key === 'column') setAddress({ table: '', column: '' });
            else if (key === 'groups') setAddress({ groups: [] });
            else if (key === 'changed') setAddress({ changed: false });
        }
    });
}

/** 화면이 처음 설 때 한 번 — 손잡이는 화면 뿌리에. */
function init(root, opts) {
    if (initialized) return;
    if (opts && typeof opts.loadPage === 'function') loadPage = opts.loadPage;
    attachListeners(root);
    screenRoot = root;
    initialized = true;
}

/** 화면이 설 때마다 — 새로 연 페이지처럼 주소를 읽고, 맨 주소면 지난 거르기를 되살린다. */
function enter() {
    state = parseCasesAddress(frameLocation.pathname, frameLocation.search);
    restoreOnEntry();
    persist();
    syncUi();
}

export const EvalFilters = {
    init,
    enter,
    read: syncUi,
    reset: resetFilters,
    getQueryString: buildFilterQuery,
    matchesStatus: matchesStatusFilter,
    hasFilter,
    statusOf,
    applyStatus: applyStatusFilter,
    invalidateClassification: () => EvalCaseNav.invalidate(),
    getAddress: () => state,
    setAddress,
    reloadFromLocation,
    subscribe: (fn) => { listeners.add(fn); return () => listeners.delete(fn); },
    casesRoot,
    rememberedListAddress
};
