/**
 * Suggestions 화면 — 답하던 agent·Prospector 가 남긴 Suggestion(새 Eval Case·Semantic Layer·Context 편집)의 큐. 고칠 게 없으면 여기서
 * 반영하거나 버린다.
 *
 * web_quvi suggestions/suggestions.js 의 사본. 다른 것은 다섯이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link Suggestions.open} 이 새로 연 페이지처럼
 *    주소를 다시 읽고, 같은 화면 안의 뒤로 가기는 {@link Suggestions.pop} 이다.
 *  - 읽기: REST 대신 호스트를 거친 도구(core/suggestions-api.js — 주소는 web_quvi 그대로 부르고 몸만 거기로 간다).
 *  - 판정: 반영·버림 둘 다 operator tool ReviewSuggestion 한 번이다 — 화면의 확인 뒤에 호스트·서버가 사람에게 [반영]·[버림]·[큐에 남김] 을
 *    묻고 고른 것을 한다. 함께 바뀌는 것의 두 번째 확인도 서버가 묻는다(web_quvi 는 화면이 confirmNeeded 를 받아 물었다). 여러 건은
 *    건마다 묻는다.
 *  - 빠진 손잡이: [대화하기](콘솔 대화 화면이 앱에 없다 — 단추는 markup 에 숨겨 두었다). Agent·Prospector 로 가는 빈 큐 안내의 단추는 그
 *    화면이 앱에 있고 열릴 때만 선다(opensAt).
 *  - 역할: body 의 data 값 대신 호스트가 말한 역할(core/roles.js, registry.js 의 GATES).
 */
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { SuggestionsAPI } from '../core/suggestions-api.js';
import { onFork } from '../core/branch-write.js';
import { canEditSl, holdsAny } from '../core/roles.js';
import { GATES, opensAt } from '../registry.js';
import { colorizeCode } from '../shared/code-field.js';
import { suggestionChanges } from './suggestion-changes.js';
import '../shared/clip.js';
import '../shared/server-time.js';
import '../shared/time-text.js';

// web_quvi 화면이 부르던 두 길의 이름 그대로 — 몸만 core/suggestions-api.js 다.
const SemanticAPI = { request: SuggestionsAPI.request };
const post = SuggestionsAPI.post;

const BASE = '/api/suggestions';
const PAGE_SIZE = 20;
// Batch 보기는 Batch 단위로 쪽을 나눈다. Batch 안의 행은 펼칠 때 그 Batch 것만 BATCH_ROWS 건씩 읽는다.
const BATCH_PAGE_SIZE = 10;
const BATCH_ROWS = 20;
const MAX_SIZE = 100;
const VIEWS = ['list', 'batch'];
const STATUSES = ['PENDING', 'APPLIED', 'DISMISSED'];
const KINDS = ['', 'EVAL_CASE', 'SEMANTIC_LAYER', 'CONTEXT'];
const ACTIONS = ['', 'ADD', 'EDIT', 'DELETE'];
const KIND_ROWS = ['EVAL_CASE', 'SEMANTIC_LAYER', 'CONTEXT'];
const ACTION_COLS = ['ADD', 'EDIT', 'DELETE'];
const SOURCES = ['', 'SQL_AGENT', 'MCP', 'PROSPECTOR', 'QUVI_BOT'];
const SORTS = ['SAME_TARGET', 'RECENT'];
// 부호는 합치지 않는다 — 고쳐서 쓴 것과 그대로 쓴 것은 다른 색으로 따로 선다.
const NEGATIVE = ['SAVED_SQL_EDITED', 'REPORT_DATASET_EDITED', 'OPERATOR_REJECTED', 'OPERATOR_RECLASSIFIED'];
// 반영은 Branch 쓰기라 Semantic Layer Editor 가 아니면 quvi-data 가 거절한다 — 그 사람에게는 반영 손잡이(와 반영할 것을 고르는
// 칸)를 세우지 않는다. 버리기는 그대로다. 화면을 가리는 값이지 권한의 근거가 아니다(quvi-data 가 다시 잰다).
let canApply = false;
// 버리기와 Gold SQL 실행 확인은 판정하는 사람(운영자·Semantic Layer 역할)의 일이다 — 읽는 Auditor 에게는 세우지 않는다.
let canJudge = false;
// 빈 큐 안내의 켜는 길 — Agent(답하는 Node 의 Suggest 도구)은 그 화면이 앱에 있고 열릴 때만, Prospector 설정은 Universe Admin·
// System Admin 만 읽는다. 못 읽는 사람에게 손잡이를 세우면 눌러서 거절을 본다.
let canAgent = false;
let canProspector = false;

// ===== 조건 상태 =====
// 정본은 URL 이다 — 걸러 둔 목록을 링크로 넘기고, 뒤로 가기로 돌아올 수 있어야 한다. open 은 연 Suggestion 하나의
// 주소다 — Issue 의 링크가 그것을 가리키고, 목록 조건과 무관하게 연다(판정된 것도).
const DEFAULTS = { status: 'PENDING', kind: '', action: '', source: '', q: '', sort: 'SAME_TARGET', view: 'list', batch: '', page: 0, open: '' };
let state = Object.assign({}, DEFAULTS);
let shown = [];
/** Batch 보기의 userId → 이름 — 그 쪽을 읽을 때 서버가 함께 싣는다. */
let names = {};
// 목록에서 고른 새 Eval Case — 페이지를 넘겨도 남는다. 목록이 다시 그려지면 이 화면에 보이는 것만 남긴다.
const picked = new Map();
let viewing = null;
// 표와 고르는 줄에 보이는 개수 — 목록과 같은 조건으로 서버가 센다.
let counts = { cells: {}, byStatus: {}, bySource: {} };
let searchTimer = null;
// 조건을 바꿀 때마다 목록과 수를 새로 읽는다 — 늦게 온 앞 조건의 응답이 지금 조건의 목록·수를 덮지 않게 마지막 읽기만 그린다.
let listSeq = 0;
let countsSeq = 0;
// 지금 목록을 읽은 조건 — open 만 바뀐 주소(창을 열고 닫기)에는 목록을 다시 읽지 않는다.
let listedKey = null;
// 조건 없이 본 미판정 큐가 비었다 — 위 줄의 "[조건] 을 눌러 좁히세요" 는 빈 목록에 맞지 않는다.
let queueEmpty = false;
// 조건 없이 읽은 미판정 큐가 비어 있지 않았던 적이 있다 — 아니면 읽는 동안 끝난 뒤의 안내 카드 틀을 먼저 세운다.
let queueSeen = false;
// 목록 응답 전에는 큐가 비었는지 모른다 — 응답 전에 "모두 보고 있습니다" 를 세우면 빈 큐로 읽힌다.
let listSettled = false;
// Batch 보기에서 펼친 Batch 가 지금까지 읽은 행 수 — 번호는 Batch 번호, 낱개 Batch 는 LOOSE.
const LOOSE = '';
const opened = new Map();

function pick(value, allowed, fallback) {
    return allowed.indexOf(value) >= 0 ? value : fallback;
}

function readState() {
    const p = new URLSearchParams(frameLocation.search);
    return {
        status: pick(p.get('status'), STATUSES, DEFAULTS.status),
        kind: pick(p.get('kind') || '', KINDS, DEFAULTS.kind),
        action: pick(p.get('action') || '', ACTIONS, DEFAULTS.action),
        q: (p.get('q') || '').trim(),
        source: pick(p.get('source') || '', SOURCES, DEFAULTS.source),
        sort: pick(p.get('sort'), SORTS, DEFAULTS.sort),
        view: pick(p.get('view'), VIEWS, DEFAULTS.view),
        batch: (p.get('batch') || '').trim().slice(0, 200),
        page: Math.max(0, parseInt(p.get('page'), 10) || 0),
        open: (p.get('open') || '').trim().slice(0, 300)
    };
}

function writeState(replace) {
    const p = new URLSearchParams();
    Object.keys(DEFAULTS).forEach(function (k) {
        if (state[k] !== DEFAULTS[k]) p.set(k, state[k]);
    });
    const qs = p.toString();
    frameHistory[replace ? 'replaceState' : 'pushState'](null, '', frameLocation.pathname + (qs ? '?' + qs : ''));
}

function apply(patch) {
    state = Object.assign({}, state, patch);
    if (!('page' in patch)) state.page = 0;
    writeState();
    syncControls();
    refresh();
}

function refresh() {
    listedKey = listKey(state);
    loadList();
    loadCounts();
}

function listKey(s) {
    return JSON.stringify(Object.assign({}, s, { open: '' }));
}

function syncControls() {
    const set = function (id, v) {
        const el = document.getElementById(id);
        if (el && el !== document.activeElement) el.value = v;
    };
    set('sgSort', state.sort);
    set('sgSearch', state.q);
    renderBrowse();
    renderView();
}

// ===== 종류 × 동사 표 =====
// 표가 종류·동사 필터다 — 칸을 누르면 둘이, 행 머리는 종류가, 열 머리는 동사가 걸린다.
function cellCount(kind, action) {
    const cells = counts.cells || {};
    let n = 0;
    KIND_ROWS.forEach(function (k) {
        ACTION_COLS.forEach(function (a) {
            if ((!kind || k === kind) && (!action || a === action)) n += cells[k + ':' + a] || 0;
        });
    });
    return n;
}

// 세지 못한 수는 0 이 아니다 — 0 으로 그리면 따로 읽힌 목록의 행과 표·고르는 줄이 서로 어긋난다.
function countText(n) {
    return counts.failed ? '—' : n;
}

function renderBrowse() {
    renderGrid();
    renderSegments();
    renderActive();
    renderJudged();
}

function renderGrid() {
    const grid = document.getElementById('sgGrid');
    if (!grid) return;
    const on = function (k, a) { return state.kind === k && state.action === a ? ' is-on' : ''; };
    const max = Math.max(1, ...KIND_ROWS.flatMap(function (k) {
        return ACTION_COLS.map(function (a) { return cellCount(k, a); });
    }));
    let html = `<button type="button" class="sgx__corner${on('', '')}" data-sg-k="" data-sg-a="">`
        + `<b>${countText(cellCount('', ''))}</b><span>${esc(I18n.t('suggestions.grid.all'))}</span></button>`;
    ACTION_COLS.forEach(function (a) {
        html += `<button type="button" class="sgx__col sgx__col--${a.toLowerCase()}${on('', a)}" data-sg-k="" data-sg-a="${a}">`
            + `${esc(I18n.t('suggestions.action.' + a))}<i>${countText(cellCount('', a))}</i></button>`;
    });
    KIND_ROWS.forEach(function (k) {
        html += `<button type="button" class="sgx__row sgx__row--${k.toLowerCase()}${on(k, '')}" data-sg-k="${k}" data-sg-a="">`
            + `<span class="sgx__bar"></span><span><span class="sgx__name">${esc(I18n.t('suggestions.kind.' + k))}</span>`
            + `<span class="sgx__sub">${esc(I18n.t('suggestions.grid.allActions'))}</span></span>`
            + `<span class="sgx__total">${countText(cellCount(k, ''))}</span></button>`;
        ACTION_COLS.forEach(function (a) {
            const n = cellCount(k, a);
            if (!n) {
                html += `<div class="sgx__cell sgx__cell--zero"><b>${countText('·')}</b></div>`;
                return;
            }
            // 진하기는 가장 많은 칸 대비 — 어디부터 볼지 눈에 띄게 한다. 세기일 뿐 판단 근거가 아니다.
            const level = Math.min(4, Math.max(1, Math.ceil(4 * n / max)));
            html += `<button type="button" class="sgx__cell sgx__cell--${a.toLowerCase()} sgx__cell--l${level}${on(k, a)}"`
                + ` data-sg-k="${k}" data-sg-a="${a}"><b>${n}</b><small>${esc(I18n.t('suggestions.action.' + a).toLowerCase())}</small></button>`;
        });
    });
    grid.innerHTML = html;
}

function segment(boxId, key, values, countOf) {
    const box = document.getElementById(boxId);
    if (!box) return;
    box.innerHTML = values.map(function (v) {
        return `<button type="button" class="sgx__seg${state[key] === v ? ' is-on' : ''}" data-sg-seg="${key}" data-sg-v="${v}">`
            + `${esc(I18n.t('suggestions.seg.' + key + '.' + (v || 'ALL')))}<b>${countText(countOf(v))}</b></button>`;
    }).join('');
}

function renderSegments() {
    segment('sgStatus', 'status', STATUSES, function (v) { return (counts.byStatus || {})[v] || 0; });
    segment('sgSource', 'source', SOURCES, function (v) {
        const by = counts.bySource || {};
        return v ? by[v] || 0 : Object.keys(by).reduce(function (sum, k) { return sum + by[k]; }, 0);
    });
}

// Batch 보기는 출처가 MCP 인 큐를 위한 것이다 — 답하는 agent·Prospector 의 Suggestion 은 turn 하나라 Batch 가 없다.
function renderView() {
    const box = document.getElementById('sgView');
    if (!box) return;
    box.innerHTML = VIEWS.map(function (v) {
        return `<button type="button" class="sgx__seg${state.view === v ? ' is-on' : ''}" data-sg-view="${v}">`
            + `${esc(I18n.t('suggestions.view.' + v))}</button>`;
    }).join('');
}

function setFiltersOpen(open) {
    const box = document.getElementById('sgFilters');
    const toggle = document.getElementById('sgFilterToggle');
    if (!box || !toggle) return;
    box.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
    fitFilters();
}

// 상자의 높이는 조건 줄 아래부터 화면 바닥까지다. CSS 의 어림(화면 높이 - 10rem)은 조건 줄이 한 줄일 때 맞는다 — 폰 폭에서는
// 조건 줄이 몇 줄로 꺾여 상자가 그보다 아래에서 시작하고, 바닥이 첫 화면 밖으로 나가 상자 안과 화면을 두 번 내려야 한다.
function fitFilters() {
    const box = document.getElementById('sgFilters');
    if (!box || box.hidden) return;
    const room = window.innerHeight - box.getBoundingClientRect().top - 8;
    box.style.maxHeight = Math.max(160, room) + 'px';
}

function renderActive() {
    const box = document.getElementById('sgActive');
    if (!box) return;
    const tags = [];
    // 상태·보기 방식은 접힌 조건 상자 안에 있다 — 기본값이 아니면 칩으로 꺼내 둔다. 안 그러면 버린 것을 보는 중인지 모른다.
    if (state.status !== DEFAULTS.status) tags.push(['status', I18n.t('suggestions.status.' + state.status)]);
    if (state.view !== DEFAULTS.view) tags.push(['view', I18n.t('suggestions.view.' + state.view)]);
    if (state.kind) tags.push(['kind', I18n.t('suggestions.kind.' + state.kind)]);
    if (state.action) tags.push(['action', I18n.t('suggestions.action.' + state.action)]);
    if (state.source) tags.push(['source', I18n.t('suggestions.source.' + state.source)]);
    if (state.q) tags.push(['q', '“' + state.q + '”']);
    if (state.batch) tags.push(['batch', I18n.t('suggestions.batch.tag', shortBatch(state.batch))]);
    box.innerHTML = tags.length
        ? `<span class="sgx__muted">${esc(I18n.t('suggestions.active.showing'))}</span>`
            + tags.map(function (t) {
                return `<span class="sgx__tag">${esc(t[1])}<button type="button" data-sg-x="${t[0]}"`
                    + ` aria-label="${esc(I18n.t('suggestions.active.remove'))}">&times;</button></span>`;
            }).join('')
            + `<button type="button" class="sgx__clear" data-sg-clear>${esc(I18n.t('suggestions.active.clear'))}</button>`
        : (listSettled ? `<span class="sgx__muted">${esc(I18n.t('suggestions.active.none'))}</span>` : '');
}

function settleList() {
    listSettled = true;
    renderActive();
    syncBar();
}

// 조건 없이 빈 큐에는 거를 것이 없다 — 조건 줄을 걷어 '없음' 은 안내 카드에서만 한 번 말한다.
// 목록을 다 읽은 뒤에만 바꾼다. 읽기 시작할 때 세우면 빈 큐를 다시 읽을 때마다 줄이 섰다 사라진다.
function syncBar() {
    const bar = document.querySelector('.sgx-bar');
    if (bar) bar.hidden = queueEmpty;
}

async function loadCounts() {
    const seq = ++countsSeq;
    try {
        // 목록과 같은 조건을 싣는다 — 서버가 표·고르는 줄마다 제 차원의 조건만 빼고 센다.
        let url = `${BASE}/counts?status=${state.status}` + filterQuery();
        if (state.batch) url += `&batch=${encodeURIComponent(state.batch)}`;
        const res = await SemanticAPI.request(url);
        if (seq !== countsSeq) return;
        counts = res.data || res;
    } catch (e) {
        if (seq !== countsSeq) return;
        console.warn('[Suggestions] counts failed:', e.message);
        counts = { cells: {}, byStatus: {}, bySource: {}, failed: true };
    }
    renderBrowse();
}

function esc(str) {
    return DOMUtils.escapeHtml(str == null ? '' : String(str));
}

function formatDate(dateStr) {
    return dateStr ? TimeText.text(String(dateStr).trim(), { minutes: true }) : '-';
}

// 종류·동작·출처는 구분값이라 한 색이다 — 색이 갈리면 값마다 뜻이 있는 것처럼 읽혀 정보가 늘어난다.
function actionPill(action) {
    return '<span class="pill pill--neutral">' + esc(I18n.t('suggestions.action.' + action)) + '</span>';
}

function kindPill(kind) {
    return '<span class="pill pill--neutral">' + esc(I18n.t('suggestions.kind.' + kind)) + '</span>';
}

function sourcePill(source) {
    return '<span class="pill pill--neutral" translate="no">' + esc(I18n.t('suggestions.source.' + source)) + '</span>';
}

function signalChips(signals) {
    return (signals || []).map(function (s) {
        const cls = NEGATIVE.indexOf(s.kind) >= 0 ? 'pill--amber' : 'pill--green';
        return `<span class="pill ${cls}">${esc(I18n.t('suggestions.signal.' + s.kind))} ${esc(s.count)}</span>`;
    }).join(' ');
}

// ===== 목록 =====
// Batch 는 session 번호(mcp-<session>)의 끝 여섯 자로 짧게 보인다.
function shortBatch(id) {
    const s = String(id || '').replace(/^mcp-/, '');
    return s.length > 6 ? s.slice(-6) : s;
}

// 목록·Batch·Batch 안의 행이 같은 조건을 쓴다 — 머리의 개수와 펼친 행 수가 어긋나지 않는다.
function filterQuery() {
    let qs = '';
    if (state.kind) qs += `&kind=${state.kind}`;
    if (state.action) qs += `&action=${state.action}`;
    if (state.source) qs += `&source=${state.source}`;
    if (state.q) qs += `&q=${encodeURIComponent(state.q)}`;
    return qs;
}

// 상태 칸은 두지 않는다 — 상태 필터가 고른 값과 늘 같다. 종류·동작, 말·근거, 출처·날짜는 한 칸에 위아래로 선다.
const COLUMNS = [['suggestions.col.kindAction', null, 'sugg__c-kind'], ['suggestions.col.place', null, 'sugg__c-place'],
    ['suggestions.col.saidReason', null, ''], ['suggestions.col.same', 'suggestions.col.same.tip', 'sugg__c-same'],
    ['suggestions.col.signals', 'suggestions.col.signals.tip', 'sugg__c-signals'],
    ['suggestions.col.sourceDate', null, 'sugg__c-meta']];
// Batch 보기의 머리·더 보기 행이 걸쳐야 하는 칸 수 — 데이터 칸과 동작 칸. 고르는 칸은 미판정일 때만 하나 더 선다.
// 머리의 손잡이는 끝의 세 칸(신호·출처·동작)을 걸친다.
const ROW_COLS = COLUMNS.length + 1;
const GHEAD_ACTION_COLS = 3;

// 칸 폭은 colgroup 이 정하고 말·근거 칸이 남는 폭을 받는다 — 표가 한 화면 폭에 든다.
function tableHead(pickHead) {
    const head = function (col) {
        return '<th' + (col[1] ? ` data-tooltip="${esc(I18n.t(col[1]))}"` : '') + '>' + esc(I18n.t(col[0])) + '</th>';
    };
    const cols = (pickHead ? '<col class="sugg__c-pick">' : '')
        + COLUMNS.map(function (col) { return '<col' + (col[2] ? ` class="${col[2]}"` : '') + '>'; }).join('')
        + '<col class="sugg__c-actions">';
    return '<colgroup>' + cols + '</colgroup><thead><tr>' + pickHead + COLUMNS.map(head).join('')
        + '<th class="admin-table__actions"></th></tr></thead>';
}

function setCount(html) {
    const el = document.getElementById('sgCount');
    if (el) el.innerHTML = html;
}

async function loadList() {
    const container = document.getElementById('sgList');
    opened.clear();
    queueEmpty = false;
    listSettled = false;
    // 비었을 때만 쓰는 조건 줄은 읽는 동안 그리지 않는다 — 끝난 뒤의 카드 틀을 기다림 표시와 함께 세우고, 읽고 나서 줄이 필요하면 세운다.
    const awaitingGuide = unfiltered() && !queueSeen;
    const bar = document.querySelector('.sgx-bar');
    if (bar) bar.hidden = awaitingGuide;
    container.innerHTML = awaitingGuide ? guideWaitingHtml()
        : '<div class="admin-table-empty">' + Loading.html() + '</div>';
    setCount(Loading.html({ inline: true }));
    renderActive();
    const seq = ++listSeq;
    if (state.view === 'batch' && !state.batch) {
        await loadBatches(container, seq);
        return;
    }
    try {
        let url = `${BASE}?status=${state.status}&sort=${state.sort}&page=${state.page}&size=${PAGE_SIZE}` + filterQuery();
        if (state.batch) url += `&batch=${encodeURIComponent(state.batch)}`;
        const res = await SemanticAPI.request(url);
        if (seq !== listSeq) return;
        const page = res.data || res;
        shown = page.content || [];
        setTotal(page.totalElements || 0);
        queueSeen = shown.length > 0 || (queueSeen && !unfiltered());
        if (shown.length === 0) {
            queueEmpty = unfiltered();
            if (queueEmpty) {
                container.innerHTML = guideHtml();
                renderJudged();
                loadProspectorState();
            } else {
                container.innerHTML = '<div class="admin-table-empty"><p>'
                    + esc(I18n.t('suggestions.list.empty')) + '</p></div>';
            }
            settleList();
            renderPagination(0, 0);
            return;
        }
        const pickable = shown.some(canPick);
        const pickHead = state.status === 'PENDING'
            ? '<th class="admin-table__pick">' + (pickable ? `<input type="checkbox" data-sg-pick-all`
                + ` aria-label="${esc(I18n.t('suggestions.pick.all'))}">` : '') + '</th>'
            : '';
        container.innerHTML = '<div class="admin-table-wrapper"><div class="admin-table-scroll">'
            + '<table class="admin-table admin-table--inert-rows">' + tableHead(pickHead)
            + '<tbody>' + shown.map(renderRow).join('') + '</tbody></table></div></div>';
        renderPagination(page.totalPages || 0, page.number || 0);
        syncPicks();
        settleList();
    } catch (e) {
        if (seq !== listSeq) return;
        setTotal('—');
        syncBar();
        container.innerHTML = '<div class="admin-table-empty">' + Loading.failHtml(e.message) + '</div>';
    }
}

// ===== 빈 큐 안내 =====
// 큐는 사람이 아니라 대화·Prospector 가 채운다 — 조건 없이 비었으면 사람이 할 일은 출처가 켜져 있나 보는 것뿐이다.
// 조건을 걸고 빈 것은 조건 탓이라 걸린 칩과 함께 한 줄만 둔다.
function unfiltered() {
    return state.status === 'PENDING' && state.view === 'list'
        && !state.kind && !state.action && !state.source && !state.q && !state.batch;
}

// 답하던 agent 는 질문 수가 아니라 Node 에 Suggest 도구가 붙었는지로 남긴다 — 이 화면은 그것을 읽지 못해 Agent 로 보낸다.
// MCP·대화하던 agent 는 켜고 끄는 자리가 없어 설명만 선다.
function guideHtml() {
    const rows = SOURCES.filter(Boolean).map(function (s) {
        return `<div class="sugg__guide-row"><span class="sugg__guide-name" translate="no">${esc(I18n.t('suggestions.source.' + s))}</span>`
            + `<span class="sugg__guide-what">${esc(I18n.t('suggestions.guide.source.' + s))}</span>`
            + `<span class="sugg__guide-state"${s === 'PROSPECTOR' && canProspector ? ' id="sgGuideProspector"' : ''}>`
            + `${guideState(s)}</span></div>`;
    }).join('');
    const note = canAgent && canProspector ? ''
        : `<span>${esc(I18n.t('suggestions.guide.whoTurnsOn'))}</span>`;
    return `<section class="card sugg__guide"><h2 class="sugg__guide-title">${esc(I18n.t('suggestions.guide.title'))}</h2>`
        + `<p class="sugg__guide-lead">${esc(I18n.t('suggestions.guide.lead'))}</p>${rows}`
        + `<div class="sugg__guide-foot">${note}<span id="sgGuideJudged"></span></div></section>`;
}

// 틀만 세우고 제목은 두지 않는다 — 제목이 '없습니다' 라서, 읽는 동안 세우면 차 있는 큐도 먼저 비었다고 말한다.
function guideWaitingHtml() {
    return `<section class="card sugg__guide">${Loading.html()}</section>`;
}

function guideState(source) {
    if (source === 'SQL_AGENT' && canAgent) {
        return `<span class="sugg__muted">${esc(I18n.t('suggestions.guide.pipeline.where'))}</span>`
            + `<a class="button button--sm button--dark" href="/admin/agent">${esc(I18n.t('suggestions.guide.pipeline.open'))}</a>`;
    }
    return '';
}

// Prospector 화면이 앱에 없거나 그 사람에게 닫혀 있으면 단추 없이 상태만 둔다.
function prospectorLink(kind) {
    if (!opensAt('/admin/prospector')) return '';
    return `<a class="button button--sm ${kind}" href="/admin/prospector#settings">`
        + `${esc(I18n.t('suggestions.guide.prospector.open'))}</a>`;
}

// Universe 기본값을 읽는다 — 사람마다 자기 turn 을 끌 수는 있어도, 기본값이 꺼져 있으면 이 Universe 의 누구의 turn 도 읽지 않는다.
async function loadProspectorState() {
    const box = document.getElementById('sgGuideProspector');
    if (!box) return;
    let d;
    try {
        const res = await SemanticAPI.request('/api/admin/prospector/settings');
        d = (res.data || res).universeDefault || {};
    } catch (e) {
        box.innerHTML = `<span class="sugg__muted">${esc(I18n.t('suggestions.guide.prospector.loadFailed'))}</span>`
            + prospectorLink('button--dark');
        return;
    }
    const kinds = d.enabled ? d.kinds || [] : [];
    const on = kinds.length > 0;
    const detail = !d.enabled ? '' : on
        ? kinds.map(function (k) { return I18n.t('suggestions.kind.' + k); }).join(', ')
        : I18n.t('suggestions.guide.prospector.noKinds');
    box.innerHTML = `<span class="status-badge status-badge--${on ? 'success' : 'neutral'}">`
        + `${esc(I18n.t(d.enabled ? 'suggestions.guide.prospector.on' : 'suggestions.guide.prospector.off'))}</span>`
        + (detail ? `<span class="sugg__muted">${esc(detail)}</span>` : '')
        + prospectorLink(on ? 'button--dark' : 'button--primary');
}

// 판정한 것은 같은 큐의 다른 상태다 — 누르면 그 상태로 거른다.
function renderJudged() {
    const box = document.getElementById('sgGuideJudged');
    if (!box) return;
    const by = counts.byStatus || {};
    box.innerHTML = esc(I18n.t('suggestions.guide.judged')) + ' ' + ['APPLIED', 'DISMISSED'].map(function (s) {
        const n = by[s] || 0;
        const label = esc(I18n.t('suggestions.status.' + s) + ' ' + countText(n));
        return n ? `<button type="button" class="sugg__guide-link" data-sg-judged="${s}">${label}</button>` : label;
    }).join(' · ');
}

function setTotal(n) {
    setCount(`<strong id="sgTotal">${esc(n)}</strong> ${esc(I18n.t('suggestions.total'))}`);
}

// 한 번에 반영·버리기는 Eval Case 만(새 케이스·고치기·지우기) — Semantic Layer·Context 편집은 함께 바뀌는 것을 보고 확인해야
// 할 수 있어 한 건씩 한다. 기존 케이스는 질문으로 짚어 반영하므로 순서가 결과를 바꾸지 않는다.
// 반영할 수 없어도 버릴 수 있는 사람(판정하는 사람)에게는 고르는 칸을 세운다 — 고른 것을 버리는 손잡이만 선다.
function canPick(item) {
    return (canApply || canJudge) && item.status === 'PENDING' && item.kind === 'EVAL_CASE';
}

// Batch 에 속한 행은 칩으로 알린다 — 누르면 그 Batch 만 거른다.
function batchChip(item) {
    if (!item.batchId || state.batch === item.batchId) return '';
    return `<button type="button" class="sugg__batchchip" data-sg-batch-filter="${esc(item.batchId)}"`
        + ` title="${esc(I18n.t('suggestions.batch.chip.tip'))}">`
        + `${esc(I18n.t('suggestions.batch.chip', shortBatch(item.batchId), item.batchSize))}</button>`;
}

function clip(text, className) {
    return window.Clip ? window.Clip.html(text, { className }) : esc(text);
}

function renderRow(item, i) {
    const signals = signalChips(item.signals);
    const pick = state.status !== 'PENDING' ? ''
        : '<td class="admin-table__pick">' + (canPick(item) ? `<input type="checkbox" data-sg-pick="${i}"`
            + `${picked.has(item.id) ? ' checked' : ''} aria-label="${esc(I18n.t('suggestions.pick.one'))}">` : '') + '</td>';
    return `<tr>
        ${pick}
        <td><div class="sugg__kind">${kindPill(item.kind)}${actionPill(item.action)}</div></td>
        <td class="cell-wrap sugg__two">${clip(item.place || '')}
            <div class="sugg__line2">${clip(item.tool, 'sugg__tool')}${batchChip(item)}</div></td>
        <td class="cell-wrap sugg__two">${clip(item.said || '—')}
            <div class="sugg__line2"><span class="sugg__lab">${esc(I18n.t('suggestions.col.reason'))}</span>${clip(item.reason)}</div></td>
        <td>${esc(I18n.t('suggestions.same', item.sameTargetCount, item.sameTargetUsers))}</td>
        <td class="sugg__chips">${signals || '<span class="sugg__muted">—</span>'}</td>
        <td class="cell-wrap sugg__two">${sourcePill(item.source)}<div class="sugg__line2">${esc(formatDate(item.createdAt))}</div></td>
        <td class="admin-table__actions"><button type="button" class="button button--xs button--dark"
            data-sg-open="${i}">${esc(I18n.t('suggestions.action.view'))}</button></td>
    </tr>`;
}

function renderPagination(totalPages, current) {
    const el = document.getElementById('sgPagination');
    if (!el) return;
    if (totalPages <= 1) { el.innerHTML = ''; return; }
    function btn(page, label, active) {
        return `<button type="button" class="button button--sm ${active ? 'button--primary' : 'button--dark'}"`
            + ` data-sg-page="${page}">${label}</button>`;
    }
    let html = '';
    if (current > 0) html += btn(0, '&laquo;', false) + btn(current - 1, '&lsaquo;', false);
    let gap = false;
    for (let i = 0; i < totalPages; i++) {
        if (i === 0 || i === totalPages - 1 || Math.abs(i - current) <= 2) {
            html += btn(i, String(i + 1), i === current);
            gap = false;
        } else if (!gap) {
            html += '<span class="admin-pagination__gap">…</span>';
            gap = true;
        }
    }
    if (current < totalPages - 1) html += btn(current + 1, '&rsaquo;', false) + btn(totalPages - 1, '&raquo;', false);
    el.innerHTML = '<div class="admin-pagination__inner">' + html + '</div>';
}

// ===== Batch 보기 =====
// Batch 는 저장되지 않는다 — 서버가 같은 MCP session 의 Suggestion 둘 이상을 묶어 머리만 돌려준다. 행은 펼칠 때 읽는다.
async function loadBatches(container, seq) {
    try {
        const url = `${BASE}/batches?status=${state.status}&page=${state.page}&size=${BATCH_PAGE_SIZE}` + filterQuery();
        const res = await SemanticAPI.request(url);
        if (seq !== listSeq) return;
        const data = res.data || res;
        const page = data.batches || {};
        const heads = page.content || [];
        const loose = data.looseTotal || 0;
        names = data.names || {};
        shown = [];
        setCount(esc(I18n.t('suggestions.total.batches', page.totalElements || 0, loose)));
        if (heads.length === 0 && loose === 0) {
            container.innerHTML = '<div class="admin-table-empty"><p>'
                + esc(I18n.t('suggestions.list.empty')) + '</p></div>';
            renderPagination(0, 0);
            settleList();
            return;
        }
        const pending = state.status === 'PENDING';
        // 낱개 머리는 마지막 쪽에만 둔다 — Batch 쪽을 넘기다 마지막에 만난다.
        const lastPage = (page.number || 0) >= (page.totalPages || 1) - 1;
        const rows = heads.map(function (h) { return batchHeadRow(h, pending); }).join('')
            + (loose > 0 && lastPage ? looseHeadRow(loose, pending) : '');
        container.innerHTML = '<div class="admin-table-wrapper"><div class="admin-table-scroll">'
            + '<table class="admin-table admin-table--inert-rows">'
            + tableHead(pending ? '<th class="admin-table__pick"></th>' : '')
            + '<tbody id="sgBatchBody">' + rows + '</tbody></table></div></div>';
        renderPagination(page.totalPages || 0, page.number || 0);
        syncPicks();
        settleList();
    } catch (e) {
        if (seq !== listSeq) return;
        setTotal('—');
        syncBar();
        container.innerHTML = '<div class="admin-table-empty">' + Loading.failHtml(e.message) + '</div>';
    }
}

function batchHeadRow(h, pending) {
    const actions = ACTIONS.filter(Boolean).filter(function (a) { return (h.actions || {})[a]; })
        .map(function (a) {
            return `<span class="pill pill--neutral">${esc(I18n.t('suggestions.action.' + a))} ${esc(h.actions[a])}</span>`;
        }).join(' ');
    const span = formatDate(h.from) + (h.to && h.to !== h.from ? ' ~ ' + formatDate(h.to) : '');
    const apply = canApply && h.applicableEvalCases > 0
        ? `<button type="button" class="button button--sm button--primary" data-sg-batch-apply="${esc(h.id)}"`
            + `${writableBranch() ? '' : ' disabled'}>${esc(I18n.t('suggestions.batch.applyAll', h.applicableEvalCases))}</button> `
        : '';
    const buttons = pending && canJudge
        ? apply + `<button type="button" class="button button--sm button--danger" data-sg-batch-dismiss="${esc(h.id)}">`
            + `${esc(I18n.t('suggestions.batch.dismissAll'))}</button>`
        : '';
    return `<tr class="sugg__ghead" data-sg-batch-head="${esc(h.id)}">`
        + (pending ? `<td class="admin-table__pick">${canApply && h.applicableEvalCases > 0
            ? `<input type="checkbox" data-sg-batch-pick="${esc(h.id)}" aria-label="${esc(I18n.t('suggestions.batch.pick'))}">` : ''}</td>` : '')
        + `<td colspan="${pending ? ROW_COLS - GHEAD_ACTION_COLS : ROW_COLS}"><button type="button" class="sugg__caret" data-sg-batch-toggle="${esc(h.id)}"`
        + ` aria-expanded="false" aria-label="${esc(I18n.t('suggestions.batch.toggle'))}">▸</button>`
        + `<strong>${esc(I18n.t('suggestions.batch.title', shortBatch(h.id)))}</strong> ${actions}`
        + ` <span class="sugg__muted">${DOMUtils.personHtml(h.userId, names[h.userId])} · ${esc(span)}</span></td>`
        + (pending ? `<td colspan="${GHEAD_ACTION_COLS}" class="sugg__ghead-actions">${buttons}</td>` : '')
        + '</tr>';
}

function looseHeadRow(count, pending) {
    return `<tr class="sugg__ghead sugg__ghead--loose" data-sg-batch-head="${LOOSE}">`
        + (pending ? '<td class="admin-table__pick"></td>' : '')
        + `<td colspan="${ROW_COLS}"><button type="button" class="sugg__caret" data-sg-batch-toggle=""`
        + ` aria-expanded="false" aria-label="${esc(I18n.t('suggestions.batch.toggle'))}">▸</button>`
        + `<strong>${esc(I18n.t('suggestions.batch.loose'))}</strong> <span class="sugg__muted">${esc(count)}</span></td></tr>`;
}

function rowsUrl(id, page, size) {
    return `${BASE}?status=${state.status}&sort=RECENT&page=${page}&size=${size}` + filterQuery()
        + (id === LOOSE ? '&loose=true' : `&batch=${encodeURIComponent(id)}`);
}

function headRowOf(id) {
    return Array.from(document.querySelectorAll('[data-sg-batch-head]'))
        .find(function (tr) { return tr.dataset.sgBatchHead === id; });
}

function childRowsOf(id) {
    return Array.from(document.querySelectorAll('tr[data-sg-in]')).filter(function (tr) { return tr.dataset.sgIn === id; });
}

function moreRow(id, left) {
    const cols = ROW_COLS + (state.status === 'PENDING' ? 1 : 0);
    return `<tr class="sugg__more" data-sg-in="${esc(id)}"><td colspan="${cols}">`
        + `<button type="button" class="button button--sm button--dark" data-sg-batch-more="${esc(id)}">`
        + `${esc(I18n.t('suggestions.batch.more', Math.min(left, BATCH_ROWS)))}</button></td></tr>`;
}

// 접으면 읽은 행을 버린다 — 다시 펼치면 처음부터 읽어, 그 사이 판정된 것이 남지 않는다.
async function toggleBatch(id) {
    const head = headRowOf(id);
    if (!head) return;
    const caret = head.querySelector('.sugg__caret');
    if (opened.has(id)) {
        childRowsOf(id).forEach(function (tr) { tr.remove(); });
        opened.delete(id);
        caret.textContent = '▸';
        caret.setAttribute('aria-expanded', 'false');
        return;
    }
    opened.set(id, 0);
    caret.textContent = '▾';
    caret.setAttribute('aria-expanded', 'true');
    await loadBatchRows(id);
}

async function loadBatchRows(id) {
    const head = headRowOf(id);
    if (!head) return;
    try {
        const page = opened.get(id) || 0;
        const res = await SemanticAPI.request(rowsUrl(id, page, BATCH_ROWS));
        const data = res.data || res;
        const items = data.content || [];
        const old = childRowsOf(id);
        const more = old.find(function (tr) { return tr.classList.contains('sugg__more'); });
        if (more) more.remove();
        const anchor = childRowsOf(id).pop() || head;
        const start = shown.length;
        shown = shown.concat(items);
        const left = (data.totalElements || 0) - (page + 1) * BATCH_ROWS;
        const html = items.map(function (item, k) {
            return renderRow(item, start + k).replace('<tr>', `<tr data-sg-in="${esc(id)}">`);
        }).join('') + (left > 0 ? moreRow(id, left) : '');
        anchor.insertAdjacentHTML('afterend', html);
        opened.set(id, page + 1);
        syncPicks();
    } catch (e) {
        toast(I18n.t('suggestions.list.loadFailed', e.message), 'error');
        opened.delete(id);
    }
}

// 머리의 건수는 서버가 센 값이다 — 화면에 읽어 온 행을 세지 않는다. 반영·버림은 이 Batch 의 미판정 전부를 서버에서 다시 읽는다.
async function fetchBatchAll(id, all) {
    const out = [];
    for (let page = 0; ; page++) {
        const res = await SemanticAPI.request(rowsUrl(id, page, MAX_SIZE));
        const data = res.data || res;
        out.push.apply(out, data.content || []);
        if (page + 1 >= (data.totalPages || 0)) break;
    }
    return all ? out : out.filter(canPick);
}

async function pickBatch(id, on, box) {
    try {
        const items = await fetchBatchAll(id, false);
        items.forEach(function (it) { if (on) picked.set(it.id, it); else picked.delete(it.id); });
        document.querySelectorAll('[data-sg-pick]').forEach(function (el) {
            const item = shown[parseInt(el.dataset.sgPick, 10) || 0];
            if (item && item.batchId === id) el.checked = on;
        });
    } catch (e) {
        box.checked = !on;
        toast(I18n.t('suggestions.list.loadFailed', e.message), 'error');
    }
    syncPicks();
}

async function applyBatch(id) {
    const branch = writableBranch();
    if (!branch) return;
    let items;
    try {
        items = await fetchBatchAll(id, false);
    } catch (e) {
        toast(I18n.t('suggestions.list.loadFailed', e.message), 'error');
        return;
    }
    if (items.length === 0) return;
    const ok = await ConfirmDialog.show(I18n.t('suggestions.batch.confirm.apply', items.length, branch.name),
        { title: I18n.t('suggestions.confirm.title'), confirmLabel: I18n.t('suggestions.confirm.label') });
    if (!ok) return;
    const btn = document.querySelector(`[data-sg-batch-apply="${CSS.escape(id)}"]`);
    const failed = await applyItems(items, branch, btn);
    if (failed) showResult(branch, items.length, failed);
    refresh();
}

async function dismissBatch(id) {
    let items;
    try {
        items = await fetchBatchAll(id, true);
    } catch (e) {
        toast(I18n.t('suggestions.list.loadFailed', e.message), 'error');
        return;
    }
    if (items.length === 0) return;
    const note = await askDismissNote(I18n.t('suggestions.batch.confirm.dismiss', items.length),
        I18n.t('suggestions.batch.dismissAll'), I18n.t('suggestions.batch.dismissConfirm', items.length));
    if (note === null) return;
    const failed = await dismissItems(items, note,
        document.querySelector(`[data-sg-batch-dismiss="${CSS.escape(id)}"]`));
    toast(failed ? I18n.t('suggestions.dismissedPartly', items.length - failed, failed)
        : I18n.t('suggestions.batch.dismissedAll', items.length), failed ? 'warning' : 'success');
    refresh();
}

// 한 건씩 버린다 — 사유를 적었으면 건마다 같이 붙인다. 그사이 다른 사람이 판정한 건은 서버가 거절해 못 버린 수로 센다.
async function dismissItems(items, note, btn) {
    let failed = 0;
    Loading.button(btn, true);
    for (let i = 0; i < items.length; i++) {
        if (btn) btn.textContent = I18n.t('suggestions.batch.dismissProgress', i + 1, items.length);
        try {
            await post(`${BASE}/${encodeURIComponent(items[i].id)}/dismiss`, { note });
            picked.delete(items[i].id);
        } catch (e) {
            failed++;
        }
    }
    Loading.button(btn, false);
    return failed;
}

// 버리는 사유를 하나 받는다 — 닫았으면 null, 비워 두었으면 ''.
async function askDismissNote(message, title, confirmLabel) {
    const note = await ConfirmDialog.show(message, {
        title, danger: true, reason: true,
        reasonPlaceholder: I18n.t('suggestions.dismiss.placeholder'), confirmLabel
    });
    if (note === null || note === false) return null;
    return String(note).trim();
}

// 반영 결과 — 못 쓴 건은 미판정으로 남고, 남은 이유를 같은 말끼리 센다.
function showResult(branch, total, failed) {
    const box = document.getElementById('sgResult');
    if (!box) return;
    const done = total - failed.length;
    if (!failed.length) {
        box.hidden = true;
        toast(I18n.t('suggestions.applied', landedName(branch)) + ' (' + done + ')', 'success');
        return;
    }
    const reasons = new Map();
    failed.forEach(function (f) {
        const key = String(f.message || '').trim().slice(0, 160) || '-';
        reasons.set(key, (reasons.get(key) || 0) + 1);
    });
    box.innerHTML = '<div class="alert alert--warning alert--compact"><div class="alert__content"><div class="alert__message">'
        + `<strong>${esc(I18n.t('suggestions.result.summary', done, landedName(branch), failed.length))}</strong>`
        + '<ul class="sugg__reasons">' + Array.from(reasons.entries()).map(function (e) {
            return `<li>${esc(I18n.t('suggestions.result.reason', e[1], e[0]))}</li>`;
        }).join('') + '</ul></div>'
        + `<button type="button" class="button button--sm button--dark" data-sg-result-close>${esc(I18n.t('suggestions.result.close'))}</button>`
        + '</div></div>';
    box.hidden = false;
}

// ===== 보기 =====
function section(label, inner, extraClass) {
    return `<div class="sugg-section ${extraClass || ''}"><div class="sugg-section__label">${esc(label)}</div>${inner}</div>`;
}

function note(text, type) {
    return `<div class="alert alert--${type || 'info'} alert--compact"><div class="alert__content">`
        + `<div class="alert__message">${esc(text)}</div></div></div>`;
}

function decidedNote(item) {
    if (item.status === 'PENDING') return '';
    const text = item.status === 'APPLIED'
        ? I18n.t('suggestions.decided.APPLIED', item.appliedBranch || '-', formatDate(item.decidedAt))
        : I18n.t('suggestions.decided.DISMISSED', formatDate(item.decidedAt), item.note || '-');
    return note(text);
}

function conversation(item) {
    const lines = (item.context || []).map(function (line) {
        return `<div class="sugg-convo__line"><span class="sugg-convo__who">`
            + esc(I18n.t('suggestions.label.' + line.label)) + `</span>${esc(line.text)}</div>`;
    }).join('');
    return lines ? section(I18n.t('suggestions.section.convo'), `<div class="sugg-convo">${lines}</div>`) : '';
}

function evalCaseBody(item) {
    const args = item.arguments || {};
    let html = section(I18n.t('suggestions.section.question'),
        `<div class="sugg-section__text">${esc(args.question || item.place)}</div>`);
    html += section(I18n.t('suggestions.section.goldSql'),
        `<pre class="code-preview code-preview--block" data-code-lang="sql" data-copyable>${esc(args.goldSql || '')}</pre>`);
    // 질문·Gold SQL 밖의 칸(다른 Gold SQL·후속 turn·비교 옵션·한도·설명)도 [반영] 이 함께 등록한다 — 판정 카드와 같은 칸 목록으로 그린다.
    if (item.status === 'PENDING') {
        html += section(I18n.t('suggestions.section.fields'), `<div id="sgFields" class="quvibot-tool__suggestion">`
            + `${Loading.html()}</div>`);
    }
    html += callDetails(item);
    if (item.status === 'PENDING' && canJudge) {
        html += section(I18n.t('suggestions.section.run'), '<div id="sgRun"></div>');
    }
    if (item.signals && item.signals.length) {
        html += section(I18n.t('suggestions.section.signals'), `<div>${signalChips(item.signals)}</div>`);
    }
    return html;
}

// 지울 케이스 — 제안 당시의 질문과 Gold SQL. 지우면 뒤 번호가 다시 매겨지므로 나중에 무엇을 지우자던 것인지 이 기록이 말한다.
function deleteBody(item) {
    const args = item.arguments || {};
    let html = section(I18n.t('suggestions.section.deleteCase'),
        `<div class="sugg-section__text">${args.evalCaseId ? '<b>#' + esc(args.evalCaseId) + '</b> ' : ''}${esc(item.place)}</div>`);
    if (args.caseGoldSql) {
        html += section(I18n.t('suggestions.section.goldSqlSnapshot'),
            `<pre class="code-preview code-preview--block" data-code-lang="sql" data-copyable>${esc(args.caseGoldSql)}</pre>`);
    }
    return html;
}

// 바뀌는 것(지금 값 → 바꿀 값)이 먼저다 — agent 판정 카드와 같은 렌더러로 그린다. 호출 원문은 접어 둔다.
function editBody(item) {
    return section(I18n.t('suggestions.section.changes'),
        `<div class="sugg__target sugg__target--inline">${kindPill(item.kind)} <span class="sugg__tool">${esc(item.tool)}</span>`
        + ` <span>${esc(item.place || '')}</span></div><div id="sgChanges" class="quvibot-tool__suggestion">`
        + `${Loading.html()}</div>`)
        + callDetails(item);
}

function callDetails(item) {
    return `<details class="sugg-section"><summary class="sugg-section__label">${esc(I18n.t('suggestions.section.call'))}</summary>`
        + `<pre class="code-preview code-preview--block" data-code-lang="json" data-copyable>`
        + `${esc(JSON.stringify(item.arguments || {}, null, 2))}</pre></details>`;
}

async function fetchCard(item, branch) {
    let url = `${BASE}/${encodeURIComponent(item.id)}/card`;
    if (branch.versionId) url += `?versionId=${encodeURIComponent(branch.versionId)}`;
    const card = await SemanticAPI.request(url);
    return card && card.data !== undefined && card.success !== undefined ? card.data : card;
}

async function loadFields(item) {
    const box = document.getElementById('sgFields');
    if (!box) return;
    try {
        const data = await fetchCard(item, currentBranch());
        const rest = ((data && data.changes) || []).filter(function (c) {
            return c.field !== 'question' && c.field !== 'goldSql';
        });
        if (viewing !== item) return;
        // 이 Branch 에 같은 질문이 이미 있으면 카드가 그 까닭을 싣는다 — [반영] 은 같은 까닭으로 거절된다.
        const taken = data && data.note ? note(data.note, 'warning') : '';
        if (!rest.length) {
            box.innerHTML = taken + `<span class="sugg__muted">${esc(I18n.t('suggestions.fields.none'))}</span>`;
        } else {
            box.innerHTML = taken + suggestionChanges('add', rest);
        }
    } catch (e) {
        if (viewing === item) box.innerHTML = Loading.failHtml(e.message);
    }
}

async function loadChanges(item) {
    const box = document.getElementById('sgChanges');
    if (!box) return;
    const branch = currentBranch();
    try {
        const data = await fetchCard(item, branch);
        const changes = (data && data.changes) || [];
        let html = '';
        if (data && data.note) html += note(data.note, 'warning');
        html += changes.length
            ? suggestionChanges(item.kind === 'EVAL_CASE' ? 'edit' : 'sl', changes)
            : `<span class="sugg__muted">${esc(I18n.t('suggestions.changes.none'))}</span>`;
        html += `<div class="sugg__muted">${esc(I18n.t('suggestions.changes.on', branch.name))}</div>`;
        if (viewing === item) box.innerHTML = html;
    } catch (e) {
        if (viewing === item) box.innerHTML = Loading.failHtml(e.message);
    }
}

function colorize(root) {
    if (!root) return;
    root.querySelectorAll('[data-code-lang]').forEach(function (el) {
        colorizeCode(el, el.textContent, el.dataset.codeLang);
    });
}

function openView(item) {
    const addCase = item.kind === 'EVAL_CASE' && item.action === 'ADD';
    const deleteCase = item.kind === 'EVAL_CASE' && item.action === 'DELETE';
    let html = `<div class="sugg-section sugg__meta">${kindPill(item.kind)} ${actionPill(item.action)} ${sourcePill(item.source)} <span class="sugg__muted">`
        + esc(I18n.t('suggestions.meta', item.workflowId, formatDate(item.createdAt),
            item.sameTargetCount, item.sameTargetUsers)) + '</span></div>';
    html += conversation(item);
    html += addCase ? evalCaseBody(item) : deleteCase ? deleteBody(item) : editBody(item);
    html += section(I18n.t('suggestions.section.reason'), `<div class="sugg-section__text">${esc(item.reason)}</div>`);
    html += decidedNote(item);
    if (item.status === 'PENDING') {
        html += note(I18n.t(addCase ? 'suggestions.note.evalCase' : deleteCase ? 'suggestions.note.evalCaseDelete'
            : item.kind === 'EVAL_CASE' ? 'suggestions.note.evalCaseEdit' : 'suggestions.note.edit'),
            deleteCase ? 'warning' : undefined);
    }
    if (item.status === 'PENDING' && canJudge) {
        html += `<div class="sugg-section sugg__dismiss" id="sgDismissBox" hidden>`
            + `<div class="sugg-section__label">${esc(I18n.t('suggestions.dismiss.label'))}</div>`
            + `<textarea id="sgDismissNote" class="form__textarea" rows="2"`
            + ` placeholder="${esc(I18n.t('suggestions.dismiss.placeholder'))}"></textarea></div>`;
    }
    viewing = item;
    if (state.open !== item.id) {
        state.open = item.id;
        writeState();
    }
    const body = document.getElementById('sgBody');
    body.innerHTML = html;
    colorize(body);
    const pending = item.status === 'PENDING';
    const dismissBtn = document.getElementById('sgDismissBtn');
    if (dismissBtn) {
        dismissBtn.hidden = !pending || !canJudge;
        dismissBtn.textContent = I18n.t('suggestions.action.dismiss');
    }
    syncApplyButton();
    showModal('sgModal');
    if (addCase && item.status === 'PENDING') loadFields(item);
    if (addCase && item.status === 'PENDING' && canJudge) runCheck(item);
    if (!addCase && !deleteCase && item.status === 'PENDING') loadChanges(item);
}

// 버전 막대가 고른 Branch — 없거나 main 이면 main 에서 돈다.
function currentBranch() {
    const select = document.getElementById('versionBarSelect');
    if (!select || !select.value) return { versionId: null, name: I18n.t('suggestions.run.main') };
    const option = select.options[select.selectedIndex];
    return { versionId: select.value, name: option ? option.textContent : select.value,
        frozen: !!option && option.dataset.status === 'PR_OPEN' };
}

async function runCheck(item) {
    const box = document.getElementById('sgRun');
    if (!box) return;
    Loading.into(box, { running: true });
    const branch = currentBranch();
    try {
        let url = `${BASE}/${encodeURIComponent(item.id)}/run`;
        if (branch.versionId) url += `?versionId=${encodeURIComponent(branch.versionId)}`;
        const res = await SemanticAPI.request(url);
        renderRun(box, res.data || res, branch, item);
    } catch (e) {
        renderRun(box, { ran: false, error: e.message }, branch, item);
    }
}

function renderRun(box, outcome, branch, item) {
    const again = `<button type="button" class="button button--secondary button--xs" data-sg-rerun>`
        + `${esc(I18n.t('suggestions.run.again'))}</button>`;
    if (!outcome.ran) {
        box.innerHTML = `<div class="sugg-run"><span class="status-badge status-badge--error">`
            + `${esc(I18n.t('suggestions.run.failed'))}</span>${again}</div>`
            + note((outcome.error || '') + ' — ' + I18n.t('suggestions.run.refused'), 'error');
    } else {
        const rows = outcome.rows || [];
        const cols = outcome.columns || [];
        const meta = I18n.t('suggestions.run.meta', rows.length,
            outcome.truncated ? I18n.t('suggestions.run.truncated') : '', branch.name);
        box.innerHTML = `<div class="sugg-run"><span class="status-badge status-badge--success">`
            + `${esc(I18n.t('suggestions.run.ok'))}</span><span class="sugg-run__meta">${esc(meta)}</span>${again}</div>`
            + '<div class="result-preview"><div class="result-preview__table-wrapper">'
            + '<table class="result-preview__table"><thead><tr>'
            + cols.map(function (c) { return '<th>' + esc(c) + '</th>'; }).join('')
            + '</tr></thead><tbody>'
            + rows.map(function (r) {
                return '<tr>' + r.map(function (v) { return '<td>' + esc(v) + '</td>'; }).join('') + '</tr>';
            }).join('')
            + '</tbody></table></div></div>';
    }
    const btn = box.querySelector('[data-sg-rerun]');
    if (btn) btn.addEventListener('click', function () { runCheck(item); });
}

// 닫으면 주소에서 open 을 걷는다 — 열 때 쌓은 기록을 갈아 끼워, 뒤로 가기가 닫은 창을 다시 열지 않는다.
function close() {
    hideView();
    if (state.open) {
        state.open = '';
        writeState(true);
    }
}

function hideView() {
    hideModal('sgModal');
    viewing = null;
}

// 주소의 open 을 따른다. 지금 목록에 없는 것(판정된 것·다른 쪽의 것)은 한 건을 읽어 연다.
async function followOpen() {
    const id = state.open;
    if (!id) {
        if (viewing) hideView();
        return;
    }
    if (viewing && viewing.id === id) return;
    const listed = shown.find(function (item) { return item.id === id; });
    if (listed) {
        openView(listed);
        return;
    }
    try {
        const res = await SemanticAPI.request(`${BASE}/${encodeURIComponent(id)}`);
        if (state.open === id) openView(res.data || res);
    } catch (e) {
        if (state.open !== id) return;
        toast(e.message, 'error');
        state.open = '';
        writeState(true);
    }
}

// web_quvi 의 모달 열고 닫기(DOMUtils.showModal·hideModal) — 앱의 DOMUtils 에는 이 둘이 없다.
function showModal(id) {
    const el = document.getElementById(id);
    if (el) el.classList.remove('modal--hidden');
}

function hideModal(id) {
    const el = document.getElementById(id);
    if (el) el.classList.add('modal--hidden');
}

// ===== 판정 =====
// 반영은 살아 있는 Branch 에만 쓴다. 버전 막대가 main 이면 열어 두고 확인 뒤에 Branch 를 묻는다(다른 편집 화면의
// 저장 시점 분기와 같다). PR 이 열린 Branch 는 quvi-data 가 거절하니 버튼이 그 까닭을 말하고 눌리지 않는다.
function writableBranch() {
    if (!canApply) return null;
    const branch = currentBranch();
    if (branch.frozen) return null;
    return branch.versionId ? branch : { versionId: null, name: I18n.t('sl_version.fork.newBranch') };
}

function needsBranchText() {
    return currentBranch().frozen ? I18n.t('suggestions.action.applyFrozen') : I18n.t('suggestions.action.applyNeedsBranch');
}

// main 위의 반영은 보내기 전에 공용 쓰기 계층이 Branch 를 묻고 판다(core/branch-write.js) — 반영은 연결이 선 Branch 에 쓴다. 판
// Branch 는 버전 막대에 앉고, 여러 건을 반영하는 중이면 나머지는 묻지 않고 그 Branch 로 간다.
let forked = null;
onFork(function (branch) { forked = branch; });

// 판 Branch 가 생겼으면 그 이름으로 알린다 — 누르기 전에는 "새 Branch" 였다.
function landedName(branch) {
    return !branch.versionId && forked ? (forked.branchName || ('#' + forked.versionId)) : branch.name;
}

function bodyVersion(branch) {
    return branch.versionId ? Number(branch.versionId) : null;
}

function syncApplyButton() {
    const btn = document.getElementById('sgApplyBtn');
    if (!btn) return;
    btn.hidden = !canApply || !viewing || viewing.status !== 'PENDING';
    const branch = writableBranch();
    btn.disabled = !branch;
    btn.textContent = branch ? I18n.t('suggestions.action.apply', branch.name) : needsBranchText();
}

function toast(message, type) {
    if (window.SemanticUtils && SemanticUtils.showAlert) SemanticUtils.showAlert(message, type || 'info');
}

// 보이는 인자 그대로 실행한다. 편집 도구가 함께 바뀌는 것을 보이며 확인을 요구하면, 그 목록을 사람에게 보이고
// 확인을 받아야 다시 보낸다 — 판정 카드의 [반영] 과 같다.
async function applyViewing() {
    const item = viewing;
    const branch = writableBranch();
    if (!item || !branch) return;
    const evalCase = item.kind === 'EVAL_CASE';
    const caseKey = item.action === 'DELETE' ? 'suggestions.confirm.evalCaseDelete'
        : item.action === 'EDIT' ? 'suggestions.confirm.evalCaseEdit' : 'suggestions.confirm.evalCase';
    const title = { title: I18n.t('suggestions.confirm.title'), confirmLabel: I18n.t('suggestions.confirm.label') };
    const ok = await ConfirmDialog.show(evalCase
        ? I18n.t(caseKey, (item.action === 'ADD' ? (item.arguments || {}).question : '') || item.place || '', branch.name)
        : I18n.t('suggestions.confirm.edit', item.tool, item.place || '', branch.name), title);
    if (!ok) return;
    const url = `${BASE}/${encodeURIComponent(item.id)}/apply`;
    const body = { versionId: bodyVersion(branch), arguments: item.arguments || null };
    const btn = document.getElementById('sgApplyBtn');
    Loading.button(btn, true);
    try {
        // 함께 바뀌는 것의 확인은 서버가 사람에게 묻는다 — 받는 것은 사람이 고른 판정이다.
        const decision = await post(url, Object.assign({ confirm: false }, body));
        picked.delete(item.id);
        toast(decision === 'dismiss' ? I18n.t('suggestions.dismissed') : I18n.t('suggestions.applied', landedName(branch)), 'success');
        close();
        refresh();
    } catch (e) {
        if (e.kept) toast(e.message, 'info');
        else if (!e.notified) toast(I18n.t('suggestions.applyFailed', e.message), 'error');
    } finally {
        Loading.button(btn, false);
        btn.disabled = !writableBranch();
    }
}

// [버림…] 은 사유 칸을 열고, 한 번 더 눌러야 닫는다. 사유는 비워 두어도 된다.
async function dismissViewing() {
    const item = viewing;
    const box = document.getElementById('sgDismissBox');
    const noteEl = document.getElementById('sgDismissNote');
    if (!item || !box || !noteEl) return;
    if (box.hidden) {
        box.hidden = false;
        document.getElementById('sgDismissBtn').textContent = I18n.t('suggestions.action.dismissConfirm');
        noteEl.focus();
        return;
    }
    const text = noteEl.value.trim();
    try {
        const decision = await post(`${BASE}/${encodeURIComponent(item.id)}/dismiss`, { note: text });
        picked.delete(item.id);
        toast(decision === 'apply' ? I18n.t('suggestions.applied', landedName(currentBranch())) : I18n.t('suggestions.dismissed'),
            'success');
        close();
        refresh();
    } catch (e) {
        if (e.kept) toast(e.message, 'info');
        else if (!e.notified) toast(I18n.t('suggestions.applyFailed', e.message), 'error');
    }
}

// ===== 고른 것 한 번에 반영·버리기 =====
function syncPicks() {
    const bar = document.getElementById('sgBulk');
    const all = document.querySelector('[data-sg-pick-all]');
    if (all) {
        const onPage = shown.filter(canPick);
        all.checked = onPage.length > 0 && onPage.every(function (it) { return picked.has(it.id); });
    }
    if (!bar) return;
    bar.hidden = picked.size === 0 || state.status !== 'PENDING';
    document.getElementById('sgPicked').textContent = I18n.t('suggestions.pick.count', picked.size);
    const btn = document.getElementById('sgBulkApplyBtn');
    const branch = writableBranch();
    document.querySelectorAll('[data-sg-batch-apply]').forEach(function (b) { b.disabled = !branch; });
    btn.hidden = !canApply;
    btn.disabled = !branch;
    btn.textContent = branch ? I18n.t('suggestions.action.applyPicked', picked.size, branch.name)
        : needsBranchText();
    const dismissBtn = document.getElementById('sgBulkDismissBtn');
    dismissBtn.hidden = !canJudge;
    dismissBtn.disabled = false;
    dismissBtn.textContent = I18n.t('suggestions.action.dismissPicked', picked.size);
}

// 한 건씩 같은 길로 보낸다 — 각자 Gold SQL 이 그 Branch 에서 돌아야 등록되고, 안 되는 건은 미판정으로 남는다.
// Batch 반영도 이 길이다 — Batch 는 모아 보는 단위일 뿐 판정은 건마다 한다.
async function applyItems(items, branch, btn) {
    const failed = [];
    Loading.button(btn, true);
    try {
        for (let i = 0; i < items.length; i++) {
            if (btn) btn.textContent = I18n.t('suggestions.pick.progress', i + 1, items.length);
            try {
                // 첫 건이 Branch 를 팠으면 나머지는 그 Branch 로 — 다시 묻지도, main 에 한 번씩 거절당하지도 않는다.
                const versionId = bodyVersion(branch) || (forked ? Number(forked.versionId) : null);
                await post(`${BASE}/${encodeURIComponent(items[i].id)}/apply`,
                    { versionId, arguments: items[i].arguments || null, confirm: false });
                picked.delete(items[i].id);
            } catch (e) {
                // 사람이 Branch 대화상자를 닫았거나 큐에 남겼다 — 남은 것도 같은 물음이라 멈춘다.
                if (e.notified || e.kept) return null;
                failed.push({ item: items[i], message: e.message });
            }
        }
    } finally {
        Loading.button(btn, false);
    }
    return failed;
}

async function applyPicked() {
    const branch = writableBranch();
    if (!branch || picked.size === 0) return;
    const items = Array.from(picked.values());
    const ok = await ConfirmDialog.show(I18n.t('suggestions.confirm.picked', items.length, branch.name),
        { title: I18n.t('suggestions.confirm.title'), confirmLabel: I18n.t('suggestions.confirm.label') });
    if (!ok) return;
    const failed = await applyItems(items, branch, document.getElementById('sgBulkApplyBtn'));
    if (failed) showResult(branch, items.length, failed);
    refresh();
}

async function dismissPicked() {
    if (picked.size === 0) return;
    const items = Array.from(picked.values());
    const note = await askDismissNote(I18n.t('suggestions.confirm.dismissPicked', items.length),
        I18n.t('suggestions.action.dismissPicked', items.length), I18n.t('suggestions.batch.dismissConfirm', items.length));
    if (note === null) return;
    const failed = await dismissItems(items, note, document.getElementById('sgBulkDismissBtn'));
    toast(failed ? I18n.t('suggestions.dismissedPartly', items.length - failed, failed)
        : I18n.t('suggestions.dismissedPicked', items.length), failed ? 'warning' : 'success');
    refresh();
}

function bind() {
    const on = function (id, ev, fn) {
        const el = document.getElementById(id);
        if (el) el.addEventListener(ev, fn);
    };
    on('sgFilterToggle', 'click', function () { setFiltersOpen(document.getElementById('sgFilters').hidden); });
    // 칸을 고르면 할 일이 끝난 것이라 닫는다. 상태·출처는 칸과 함께 고르는 일이 잦아 열어 둔다.
    on('sgGrid', 'click', function (ev) {
        const btn = ev.target.closest('[data-sg-k]');
        if (!btn) return;
        apply({ kind: btn.dataset.sgK, action: btn.dataset.sgA });
        setFiltersOpen(false);
    });
    // 상자 안의 단추는 누르는 순간 다시 그려져 문서에서 떨어진다 — closest 로는 바깥으로 읽히니 누른 때의 경로로 잰다.
    document.addEventListener('click', function (ev) {
        const inBar = ev.composedPath().some(function (n) { return n.classList && n.classList.contains('sgx-bar'); });
        if (!inBar) setFiltersOpen(false);
    });
    // 펼친 채 고른 조건이 칩으로 늘어 조건 줄이 꺾이거나 창 높이가 바뀌면 상자가 서는 자리도 바뀐다.
    window.addEventListener('resize', fitFilters);
    const bar = document.querySelector('.sgx-bar');
    if (bar && window.ResizeObserver) new ResizeObserver(fitFilters).observe(bar);
    document.addEventListener('keydown', function (ev) {
        if (ev.key !== 'Escape' || document.getElementById('sgFilters').hidden) return;
        setFiltersOpen(false);
        document.getElementById('sgFilterToggle').focus();
    });
    const segments = function (ev) {
        const btn = ev.target.closest('[data-sg-seg]');
        if (!btn) return;
        if (btn.dataset.sgSeg === 'status') picked.clear();
        apply({ [btn.dataset.sgSeg]: btn.dataset.sgV });
    };
    on('sgStatus', 'click', segments);
    on('sgSource', 'click', segments);
    on('sgActive', 'click', function (ev) {
        if (ev.target.closest('[data-sg-clear]')) {
            if (state.status !== DEFAULTS.status) picked.clear();
            apply({ status: DEFAULTS.status, view: DEFAULTS.view, kind: '', action: '', source: '', q: '', batch: '' });
            return;
        }
        const x = ev.target.closest('[data-sg-x]');
        if (!x) return;
        if (x.dataset.sgX === 'status') picked.clear();
        apply({ [x.dataset.sgX]: DEFAULTS[x.dataset.sgX] });
    });
    on('sgView', 'click', function (ev) {
        const btn = ev.target.closest('[data-sg-view]');
        if (btn) apply({ view: btn.dataset.sgView, batch: '' });
    });
    on('sgResult', 'click', function (ev) {
        if (ev.target.closest('[data-sg-result-close]')) document.getElementById('sgResult').hidden = true;
    });
    on('sgSearch', 'input', function () {
        const value = this.value.trim();
        clearTimeout(searchTimer);
        searchTimer = setTimeout(function () { apply({ q: value }); }, 300);
    });
    on('sgSort', 'change', function () { apply({ sort: this.value }); });
    on('sgCloseBtn', 'click', close);
    on('sgCloseX', 'click', close);
    on('sgApplyBtn', 'click', applyViewing);
    on('sgDismissBtn', 'click', dismissViewing);
    on('sgBulkApplyBtn', 'click', applyPicked);
    on('sgBulkDismissBtn', 'click', dismissPicked);
    on('sgList', 'click', function (ev) {
        const btn = ev.target.closest('[data-sg-open]');
        if (btn) openView(shown[parseInt(btn.dataset.sgOpen, 10) || 0]);
        const toggle = ev.target.closest('[data-sg-batch-toggle]');
        if (toggle) toggleBatch(toggle.dataset.sgBatchToggle);
        const more = ev.target.closest('[data-sg-batch-more]');
        if (more) loadBatchRows(more.dataset.sgBatchMore);
        const applyAll = ev.target.closest('[data-sg-batch-apply]');
        if (applyAll) applyBatch(applyAll.dataset.sgBatchApply);
        const dismissAll = ev.target.closest('[data-sg-batch-dismiss]');
        if (dismissAll) dismissBatch(dismissAll.dataset.sgBatchDismiss);
        const chip = ev.target.closest('[data-sg-batch-filter]');
        if (chip) apply({ batch: chip.dataset.sgBatchFilter, view: 'list' });
        const judged = ev.target.closest('[data-sg-judged]');
        if (judged) {
            picked.clear();
            apply({ status: judged.dataset.sgJudged });
        }
    });
    on('sgList', 'change', function (ev) {
        const one = ev.target.closest('[data-sg-pick]');
        const all = ev.target.closest('[data-sg-pick-all]');
        const whole = ev.target.closest('[data-sg-batch-pick]');
        if (whole) {
            pickBatch(whole.dataset.sgBatchPick, whole.checked, whole);
            return;
        }
        if (one) {
            const item = shown[parseInt(one.dataset.sgPick, 10) || 0];
            if (one.checked) picked.set(item.id, item); else picked.delete(item.id);
        } else if (all) {
            shown.filter(canPick).forEach(function (item) {
                if (all.checked) picked.set(item.id, item); else picked.delete(item.id);
            });
            document.querySelectorAll('[data-sg-pick]').forEach(function (el) { el.checked = all.checked; });
        }
        syncPicks();
    });
    // 버전 막대에서 Branch 를 바꾸면 반영할 곳이 바뀐다.
    on('versionBarSelect', 'change', function () {
        syncApplyButton();
        syncPicks();
    });
    on('sgPagination', 'click', function (ev) {
        const btn = ev.target.closest('[data-sg-page]');
        if (btn) apply({ page: parseInt(btn.dataset.sgPage, 10) || 0 });
    });
}

function show() {
    state = readState();
    syncControls();
    if (listKey(state) !== listedKey) refresh();
    followOpen();
}

export const Suggestions = {
    /** 한 번만 부른다 — web_quvi 가 문서를 읽을 때 하던 것 가운데 듣기를 건다. */
    mount() {
        bind();
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 역할과 주소를 읽고 처음부터 읽는다. */
    open() {
        canApply = canEditSl();
        canJudge = holdsAny(GATES.WORK);
        canAgent = opensAt('/admin/agent');
        canProspector = holdsAny(GATES.PROSPECTOR_SUGGESTION);
        // 새로 연 페이지에는 고른 것도, 본 큐도, 연 창도 없다.
        picked.clear();
        queueSeen = false;
        listedKey = null;
        if (viewing) hideView();
        show();
    },
    /** 같은 화면 안의 뒤로·앞으로 가기 — web_quvi 의 popstate. */
    pop() {
        show();
    }
};
