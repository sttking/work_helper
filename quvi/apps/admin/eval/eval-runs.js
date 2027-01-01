/**
 * Eval Runs — 실행 이력 목록. 행마다 그 run 의 점수(분모는 대상 전부)와, 직전 run(같은 version, 없으면 갈라져 나온 version)
 * 대비 나빠진·나아진 수. 둘을 골라 견주면 Run 페이지가 그 둘을 case 마다 짝지어 보인다.
 *
 * 실행 중인 run 이 보이는 동안만 다시 읽는다 — 중지가 실제로 먹혔는지(RUNNING → CANCELLED) 새로고침 없이 보여야 한다.
 *
 * web_quvi eval/eval/eval-runs.js 의 사본. 다른 것은 다섯이다: 표는 결과를 앞 칸에, 실행 조건을 끝 칸 한 줄에 둔다, 읽기는 도구(core/eval-api.js), 주소는 frame-history,
 * 앱은 한 문서라 화면이 설 때마다 {@link EvalRuns.open} 이 주소를 다시 읽고 손잡이는 이 화면의 뿌리에만 건다. 고른 run 지우기는
 * 없다 — 채팅에서 에이전트가 한다. 고르기는 둘을 견주는 링크를 위해 남는다.
 */
import { parseRunsAddress, runsAddress, noiseRange, RUNS_SORT, legacyEvalAddress } from './eval-address.js';
import { restoreCasesTabLink } from './cases-tab-link.js';
import { redirect } from '../core/screens.js';
import { duration, timeLabel, versionLabel, statusBadge } from './eval-run-format.js';
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalAPI } from '../core/eval-api.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { parseSort, formatSort, bindSort } from '../shared/table-sort.js';
import '../shared/time-text.js';

const PAGE_SIZE = 20;
const POLL_MS = 5000;
const ROOT = 'evalRuns-content';
// 메뉴 줄의 주소 — web_quvi 처럼 집인 Eval Runs 가 받고, 옛 한 장 화면의 거르기·고른 run 은 그 화면으로 옮긴다(registry.js).
const MENU_PATH = '/admin/eval';
const RUNS_PATH = '/admin/eval/runs';

let state = parseRunsAddress('');
let data = null;
let picked = new Set();
let pollTimer = null;
let loadSeq = 0;
let sorter = null;

function sortOf(value) { return parseSort(value, RUNS_SORT); }

function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
function el(id) { return document.getElementById(id); }
function base() { return EvalUIHelpers.getViewBasePath(); }
// 다른 화면이 서 있으면 이 화면은 숨어 있다 — 그동안은 다시 읽지 않는다(다시 설 때 open 이 읽는다).
function shown() { const root = el(ROOT); return !root || !root.hidden; }

function judged(r) {
    return (r.passCount || 0) + (r.failCount || 0) + (r.grainMismatchCount || 0) + (r.rangeWiderCount || 0) + (r.undecidableCount || 0);
}

function passCount(r) {
    const total = r.totalCount || 0;
    const pass = r.passCount || 0;
    const tip = t('eval_run.list.passTooltip', pass, r.grainMismatchCount || 0, r.rangeWiderCount || 0,
        r.undecidableCount || 0, r.failCount || 0, Math.max(0, total - judged(r)));
    return '<span data-tooltip="' + esc(tip) + '"><b>' + pass + '</b> / ' + total + '</span>';
}

function passCell(r) {
    const total = r.totalCount || 0;
    const pct = total ? Math.round((r.passCount || 0) / total * 1000) / 10 : 0;
    return '<span class="eval__mini" aria-hidden="true"><i style="width:' + pct + '%"></i></span>' + passCount(r)
        + (total ? ' <span class="eval__muted">' + pct + '%</span>' : '');
}

function deltaCell(r) {
    if (r.baseRunId == null || r.worseCount == null) return '<span class="eval__muted">—</span>';
    const href = base() + '/eval/runs/' + r.id + '?compare=' + r.baseRunId;
    const arrow = (kind, mark, n) => '<span class="eval__arrow eval__arrow--' + (n ? kind : 'none') + '">' + mark + ' ' + n + '</span>';
    return '<a class="eval__delta" href="' + esc(href) + '" data-tooltip="' + esc(t('eval_run.list.deltaTooltip', r.baseRunId)) + '">'
        + arrow('worse', '▼', r.worseCount) + ' ' + arrow('better', '▲', r.betterCount || 0)
        + '<div class="eval__muted eval__small">' + esc(t('eval_run.list.deltaLegend')) + '</div></a>';
}

/** 실행 조건 한 줄 — Version · LLM · 단계 · 실행한 사람. 없는 것은 빠진다. */
function conditions(r) {
    const version = r.branchName || r.versionId ? versionLabel(r) : '';
    return [
        version && '<span class="eval__runs-version" title="' + esc(version) + '">' + esc(version) + '</span>',
        esc(r.llmModelName),
        r.effortPreset && esc(t('common.effortPreset.' + r.effortPreset)),
        esc(r.triggeredBy)
    ].filter(Boolean).join(' · ');
}

function rowHtml(r) {
    const runHref = esc(base() + '/eval/runs/' + r.id);
    const dur = duration(r.startedAt, r.finishedAt);
    // 행 어디를 눌러도 그 run 으로 간다 — 고르기 칸과 비교 링크를 가진 직전 run 대비 칸만 빼고 칸마다 같은 링크를 덮는다.
    const cell = (html, cls) => '<td class="row-link-cell' + (cls ? ' ' + cls : '') + '"><a class="row-link" href="' + runHref + '">' + html + '</a></td>';
    return '<tr>'
        + '<td class="admin-table__pick"><input type="checkbox" data-run-pick="' + r.id + '"' + (picked.has(r.id) ? ' checked' : '')
            + ' aria-label="' + esc(t('eval_run.list.pickRun', r.id)) + '"></td>'
        // 끝까지 돈 run 에는 상태를 적지 않는다 — Pass 수를 그대로 믿으면 안 되는 run 만 눈에 띄게.
        + cell('<b>#' + r.id + '</b>' + (r.status && r.status !== 'COMPLETED' ? ' ' + statusBadge(r.status) : '')
            + (r.label ? '<div class="eval__muted eval__small eval__runs-label" title="' + esc(r.label) + '">' + esc(r.label) + '</div>' : ''), 'eval__runs-run')
        + cell(passCell(r), 'eval__nowrap')
        + '<td class="eval__nowrap">' + deltaCell(r) + '</td>'
        + cell('<span class="eval__nowrap">' + TimeText.html(r.startedAt, { zone: globalThis.QuviServerTime.zone }) + '</span>'
            + (dur ? ' <span class="eval__muted eval__small eval__nowrap">' + timeLabel('total') + esc(dur) + '</span>' : '')
            + '<div class="eval__muted eval__small">' + conditions(r) + '</div>', 'cell-wrap eval__runs-when')
        + '</tr>';
}

function setCount(inner) {
    const count = el('evalRunsCount');
    if (count) count.innerHTML = t('eval_run.list.total', inner);
}

function render() {
    const body = el('evalRunsBody');
    const empty = el('evalRunsEmpty');
    const emptyText = el('evalRunsEmptyText');
    const rows = (data && data.content) || [];
    setCount('<strong>' + ((data && data.totalElements) || 0) + '</strong>');
    if (body) body.innerHTML = rows.map(rowHtml).join('');
    if (empty) empty.hidden = rows.length > 0;
    if (emptyText && !rows.length) emptyText.textContent = t('eval_result.history.empty');
    const wrapper = body ? body.closest('.admin-table-wrapper') : null;
    if (wrapper) wrapper.hidden = rows.length === 0;
    renderPager();
    renderNoise(rows);
    renderBulkbar();
    renderByOptions();
}

function renderPager() {
    const pager = el('evalRunsPager');
    const pages = (data && data.totalPages) || 0;
    if (!pager) return;
    pager.hidden = pages <= 1;
    el('evalRunsPage').textContent = (state.page + 1) + ' / ' + Math.max(pages, 1);
    el('evalRunsPrev').disabled = state.page <= 0;
    el('evalRunsNext').disabled = state.page >= pages - 1;
}

function renderNoise(rows) {
    const box = el('evalRunsNoise');
    const text = el('evalRunsNoiseText');
    if (!box || !text) return;
    const n = noiseRange(rows);
    box.hidden = !n;
    if (!n) return;
    const version = n.branchName === 'main' && n.versionNumber != null ? 'main v' + n.versionNumber : (n.branchName || ('#' + n.versionId));
    text.textContent = t('eval_run.list.noise', n.count, version, n.min, n.max, n.total, n.max - n.min);
}

function renderBulkbar() {
    const bar = el('evalRunsBulkbar');
    if (!bar) return;
    bar.hidden = picked.size === 0;
    el('evalRunsPicked').textContent = t('eval_run.list.picked', picked.size);
    const cmp = el('evalRunsCompare');
    if (picked.size === 2) {
        const [a, b] = Array.from(picked).sort((x, y) => y - x);
        cmp.href = base() + '/eval/runs/' + a + '?compare=' + b;
        cmp.textContent = t('eval_run.list.compare', a, b);
        cmp.hidden = false;
    } else {
        cmp.hidden = true;
    }
}

function renderByOptions() {
    const sel = el('evalRunsBy');
    if (!sel || !data) return;
    const options = (data.triggeredByOptions || []);
    if (state.by && options.indexOf(state.by) < 0) options.push(state.by);
    const first = '<option value="">' + esc(t('eval_run.list.anyone')) + '</option>';
    sel.innerHTML = first + options.map(o => '<option value="' + esc(o) + '">' + esc(o) + '</option>').join('');
    sel.value = state.by || '';
    sel.classList.toggle('admin-filter-input--set', !!state.by);
}

async function loadVersions() {
    const sel = el('evalRunsVersion');
    if (!sel) return;
    try {
        const versions = await SemanticLayerAPI.listVersions();
        const list = Array.isArray(versions) ? versions : [];
        const branches = list.filter(v => v.branchName && v.branchName !== 'main');
        const mains = list.filter(v => v.branchName === 'main').sort((a, b) => (b.version || 0) - (a.version || 0)).slice(0, 30);
        const opt = (v, label) => '<option value="' + v.versionId + '">' + esc(label) + '</option>';
        sel.innerHTML = '<option value="">' + esc(t('eval_run.list.allVersions')) + '</option>'
            + (branches.length ? '<optgroup label="' + esc(t('eval_run.list.branches')) + '">' + branches.map(v => opt(v, v.branchName)).join('') + '</optgroup>' : '')
            + (mains.length ? '<optgroup label="main">' + mains.map(v => opt(v, 'main v' + v.version)).join('') + '</optgroup>' : '');
    } catch (e) { /* 고를 것이 없어도 목록은 선다 */ }
    if (state.version && !sel.querySelector('option[value="' + state.version + '"]')) {
        sel.insertAdjacentHTML('beforeend', '<option value="' + state.version + '">#' + state.version + '</option>');
    }
    sel.value = state.version ? String(state.version) : '';
    sel.classList.toggle('admin-filter-input--set', !!state.version);
}

async function load(quiet) {
    const emptyText = el('evalRunsEmptyText');
    const seq = ++loadSeq;
    const body = el('evalRunsBody');
    if (!quiet && !data && body) {
        // 건수 칸도 값이 올 때까지 불러오는 중이다 — '—' 는 Eval Run 이 없다는 말로 읽힌다. strong 이 숫자 자리의 폭을 잡아 조건 줄이 밀리지 않는다.
        setCount('<strong>' + Loading.html({ inline: true }) + '</strong>');
        body.innerHTML = Loading.rowHtml(body.closest('table').querySelectorAll('thead th').length);
        body.closest('.admin-table-wrapper').hidden = false;
        el('evalRunsEmpty').hidden = true;
    }
    const p = { page: state.page, size: PAGE_SIZE };
    if (state.version) p.versionId = state.version;
    if (state.by) p.triggeredBy = state.by;
    if (state.sort) p.sort = state.sort;
    try {
        const next = await EvalAPI.runPage(p);
        if (seq !== loadSeq) return;
        data = next || { content: [] };
        // 머리는 서버가 실제로 건 정렬을 보인다 — 모르는 열을 실어 보내면 서버는 기본 정렬로 돌린다.
        if (data.sort && sorter) sorter.set(sortOf(data.sort));
        render();
        schedulePoll();
    } catch (e) {
        if (seq !== loadSeq) return;
        // 한 번 못 읽었다고 실행 중인 run 을 그만 지켜보지 않는다 — data 는 지난 목록 그대로라 RUNNING 행을 아직 본다.
        if (quiet) { schedulePoll(); return; }
        data = null;
        setCount('<strong>—</strong>');
        if (body) body.innerHTML = '';
        if (emptyText) emptyText.textContent = t('eval_result.history.failed', e.message);
        el('evalRunsEmpty').hidden = false;
    }
}

function schedulePoll() {
    if (pollTimer) { clearTimeout(pollTimer); pollTimer = null; }
    const running = ((data && data.content) || []).some(r => r.status === 'RUNNING');
    if (!running || !shown()) return;
    pollTimer = setTimeout(() => { pollTimer = null; if (document.visibilityState === 'visible' && shown()) load(true); else schedulePoll(); }, POLL_MS);
}

function go(patch, push) {
    state = Object.assign({}, state, patch);
    const url = frameLocation.pathname + runsAddress(state);
    if (push) frameHistory.pushState(null, '', url); else frameHistory.replaceState(null, '', url);
    load(false);
}

// 주소를 다시 읽는다 — web_quvi 가 페이지를 열 때와 popstate 에 하던 것.
function readAddress() {
    state = parseRunsAddress(frameLocation.search);
    if (sorter) sorter.set(sortOf(state.sort));
}

export const EvalRuns = {
    /** 한 번만 부른다 — web_quvi 의 init 이 하던 것 가운데 듣기를 건다. */
    mount() {
        const root = el(ROOT);
        root.addEventListener('change', (e) => {
            const pick = e.target.closest('[data-run-pick]');
            if (pick) {
                const id = parseInt(pick.dataset.runPick, 10);
                if (pick.checked) picked.add(id); else picked.delete(id);
                renderBulkbar();
                return;
            }
            if (e.target.id === 'evalRunsVersion') go({ version: e.target.value ? parseInt(e.target.value, 10) : null, page: 0 }, true);
            else if (e.target.id === 'evalRunsBy') go({ by: e.target.value, page: 0 }, true);
        });
        root.addEventListener('click', (e) => {
            if (e.target.closest('#evalRunsPrev')) go({ page: Math.max(0, state.page - 1) }, true);
            else if (e.target.closest('#evalRunsNext')) go({ page: state.page + 1 }, true);
            else if (e.target.closest('#evalRunsRefresh')) load(false);
        });
        const table = el('evalRunsBody') && el('evalRunsBody').closest('table');
        if (table) {
            // 정렬을 바꾸면 첫 page 부터다 — 남의 page 번호는 다른 순서에서 다른 행을 가리킨다.
            sorter = bindSort(table, {
                sort: sortOf(state.sort), defaultSort: RUNS_SORT.defaultSort,
                onChange: next => go({ sort: formatSort(next, RUNS_SORT.defaultSort), page: 0 }, true)
            });
        }
        document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && pollTimer === null) schedulePoll(); });
    },

    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소를 읽고 목록을 읽는다. 고른 것은 남지 않는다. */
    open() {
        // 메뉴 줄의 주소로 왔으면 web_quvi evalHome 처럼 옮긴다 — 그 자리가 이 화면이면 이 화면의 주소로 갈아 적는다.
        if (frameLocation.pathname === MENU_PATH) {
            const target = legacyEvalAddress(frameLocation.search);
            if (target.indexOf(RUNS_PATH + '/') === 0 || target.indexOf('/admin/eval/cases') === 0) return redirect(target);
            frameHistory.replaceState(null, '', target);
        }
        restoreCasesTabLink(el(ROOT));
        data = null;
        picked = new Set();
        readAddress();
        loadVersions();
        return load(false);
    },

    /** 같은 화면 안의 뒤로 가기 — web_quvi 의 popstate. */
    pop() {
        readAddress();
        loadVersions();
        return load(false);
    }
};
