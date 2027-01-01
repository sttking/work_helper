/**
 * Semantic Layer 항목의 분석 근거 모아 보기 — 읽기만 한다. web_quvi operations/analysis-evidence.js 의 사본에서 앱 밖 화면으로 가는
 * 단추(Audit Log)와 Universe 고르기를 걷어 냈다. 기록 줄의 Trace 단추는 앱 안의 발화 상세로 간다.
 *
 * 주소가 화면의 정본 상태다. `table` 만 있으면 그 Semantic Table 과 같은 답변에 오른 Expression·Join 의 단계별 집계,
 * `kind`·`key` 가 더 있으면 그 항목 하나의 기록(한 줄 = 답변 SQL 하나). 조건(기간·사용자·channel·단계)은 두 자리가 같은 칸을
 * 쓰고 주소에 함께 실린다. 정렬(`sort`)은 기록 자리에만 있고 서버가 건다. 앱은 한 문서라 화면이 설 때마다
 * {@link AnalysisEvidence.show} 가 주소를 다시 읽는다.
 */
import { guard, el, esc, clipCell, traceHref } from '../shared/ops-common.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import '../shared/clip.js';
import { parseSort, formatSort, bindSort, sortColumns } from '../shared/table-sort.js';
import { pageBar } from '../shared/paged-list.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { AnalysisEvidenceAPI } from '../core/curation-api.js';

const PATH = '/admin/analysis-evidence';
const SIZE = 50;
// 서버(quvi)의 기본 정렬과 같다 — 다르면 주소에 안 적힌 정렬과 서버가 건 정렬이 어긋난다.
const DEFAULT_SORT = { col: 'time', dir: 'desc' };
// Universe 칸은 없다 — 도구는 부른 사람의 Universe 를 읽는다.
const FILTERS = { from: 'aeFrom', to: 'aeTo', userId: 'aeUser', channel: 'aeChannel', stage: 'aeStage' };
const STAGE_COLOR = { used: 'green', selected: 'amber', looked_up: 'blue', offered: 'neutral' };
const KIND_COLOR = { M: 'blue', E: 'purple', J: 'indigo' };
const kindLabel = k => ({ M: I18n.t('analysis_evidence.kind.model'), E: 'Expression', J: 'Join' })[k];

let model = '';
let kind = '';
let key = '';
let recordsMode = false;
let page = 0;
let sort = DEFAULT_SORT;
let sorter = null;
let pager = null;
// 전체 모아 보기에서 계정을 골라 넘어오면 그 id 하나로 건다 — 사람이 사용자 칸을 고치면 조각 찾기로 돌아간다.
let exactUser = false;
// 늦게 도착한 앞 조건의 응답이 그 사이 새로 부른 결과를 덮어쓰지 않게 하는 표 — 집계는 오래 걸릴 수 있다.
let loadToken = 0;

function currentFilters() {
    const filters = {};
    Object.entries(FILTERS).forEach(([name, id]) => {
        const value = (el(id).value || '').trim();
        if (value) filters[name] = value;
    });
    if (exactUser && filters.userId) filters.exactUser = 'true';
    return filters;
}

function addressOf(filters, extra) {
    const params = new URLSearchParams({ table: model, ...extra });
    Object.entries(filters).forEach(([name, value]) => params.set(name, value));
    return params;
}

function stageLabel(stage) {
    return I18n.t('analysis_evidence.stage.' + ({ used: 'used', selected: 'selected', looked_up: 'lookedUp' }[stage] || 'offered'));
}

function stageChip(stage) {
    return `<span class="pill pill--${STAGE_COLOR[stage] || 'neutral'}">${esc(stageLabel(stage))}</span>`;
}

function kindChip(k) {
    return `<span class="pill pill--${KIND_COLOR[k] || 'neutral'}">${esc(kindLabel(k) || k)}</span>`;
}

function when(value) {
    if (!value) return '—';
    const text = String(value).replace('T', ' ');
    return text.length > 16 ? text.slice(0, 16) : text;
}

function channelLabel(channel) {
    if (channel === 'QUESTIONS') return I18n.t('analysis_evidence.channel.questions');
    if (channel === 'CHAT') return 'Chat';
    if (channel === 'NL2SQL') return 'API';
    if (channel === 'QUVI_BOT') return 'Agent';
    if (channel === 'TRIGGER') return 'Trigger';
    if (channel === 'BOT_TRIGGER') return 'Agent Trigger';
    if (channel === 'EVAL') return 'Eval';
    if (channel === 'BOT_TEST') return I18n.t('analysis_evidence.channel.botTest');
    return channel || '';
}

function reasonText(row) {
    switch (row.reason) {
        case 'rank': return I18n.t('analysis_evidence.reason.rank', row.rank);
        case 'joined_from': return I18n.t('analysis_evidence.reason.joinedFrom', row.joined_from || '');
        case 'looked_up': return I18n.t('analysis_evidence.reason.lookedUp');
        case 'outside': return I18n.t('analysis_evidence.reason.outside');
        case 'all': return I18n.t('analysis_evidence.reason.all');
        case 'all_expressions': return I18n.t('analysis_evidence.reason.allExpressions');
        case 'linked': return I18n.t('analysis_evidence.reason.linked');
        default: return I18n.t('analysis_evidence.reason.offered');
    }
}

// ── 집계 자리 ──

async function loadSummary() {
    const token = ++loadToken;
    const filters = currentFilters();
    frameHistory.replaceState(null, '', PATH + '?' + addressOf(filters, {}));
    const data = await AnalysisEvidenceAPI.summary(model, filters);
    if (token !== loadToken) return;
    const m = data.table || {};
    el('aeTotal').textContent = String(data.totalElements || 0);
    renderCounts(m);
    renderTruncated(data);
    const rows = [summaryRow('M', m.name || model, null, m), ...(data.fragments || [])
        .map(f => summaryRow(f.kind, null, f, f))];
    el('aeSummaryBody').innerHTML = rows.join('');
    const empty = el('aeEmpty');
    empty.hidden = (data.totalElements || 0) > 0;
    empty.textContent = I18n.t('analysis_evidence.empty');
}

function renderCounts(m) {
    const box = el('aeCounts');
    const label = el('aeCountsLabel');
    label.textContent = I18n.t('analysis_evidence.counts.label');
    box.replaceChildren(label);
    [['offered', m.candidates], ['looked_up', m.looked_up], ['selected', m.selected], ['used', m.used]].forEach(([stage, n]) => {
        const name = stage === 'offered' ? I18n.t('analysis_evidence.stage.candidates') : stageLabel(stage);
        box.insertAdjacentHTML('beforeend',
            `<span class="pill pill--${STAGE_COLOR[stage]} pill--rounded">${esc(name)} ${n || 0}</span>`);
    });
    box.hidden = false;
}

function renderTruncated(data) {
    const note = el('aeTruncated');
    note.hidden = !data.truncated;
    if (data.truncated) {
        note.textContent = I18n.t('analysis_evidence.truncated', data.totalElements, data.scanned);
    }
}

// 기록으로 가는 링크는 web_quvi 의 `?…`(같은 페이지) 대신 이 화면의 path 를 단다 — 앱의 화면 줄이 `/admin/…` 링크로 옮긴다.
function summaryRow(k, name, fragment, agg) {
    const isModel = k === 'M';
    const target = addressOf(currentFilters(), { kind: k, key: isModel ? name : fragment.expr });
    const title = isModel
        ? esc(name)
        : clipCell(fragment.expr, { tag: 'code', className: 'code-preview code-preview--inline', title: fragment.description ? fragment.expr + '\n' + fragment.description : fragment.expr });
    const dash = '<td>—</td>';
    return `<tr>
        <td>${kindChip(k)}</td>
        <td class="cell-wrap">${title}</td>
        <td>${agg.candidates || 0}</td>
        ${isModel ? `<td>${agg.looked_up || 0}</td><td>${agg.selected || 0}</td>` : dash + dash}
        <td>${agg.used || 0}</td>
        <td>${agg.users || 0}</td>
        <td>${esc(when(agg.last_used))}</td>
        <td class="admin-table__actions"><a class="button button--dark button--xs" href="${PATH}?${esc(target.toString())}">${esc(I18n.t('analysis_evidence.col.records'))}</a></td>
    </tr>`;
}

// ── 한 항목의 기록 ──

async function loadRecords() {
    const token = ++loadToken;
    const filters = currentFilters();
    const sortValue = formatSort(sort, DEFAULT_SORT);
    const address = addressOf(filters, { kind, key });
    if (sortValue) address.set('sort', sortValue);
    if (page > 0) address.set('page', page);
    frameHistory.replaceState(null, '', PATH + '?' + address.toString().replace(/%2C/gi, ','));
    const data = await AnalysisEvidenceAPI.records(kind, key, filters, { sort: sortValue, page, size: SIZE });
    if (token !== loadToken) return;
    // 머리는 서버가 실제로 건 정렬을 보인다 — 모르는 열을 실어 보내면 서버는 기본 정렬로 돌린다.
    if (data.sort) {
        sort = parseSort(data.sort, { defaultSort: DEFAULT_SORT });
        sorter.set(sort);
    }
    if (pager.settle(data.totalPages)) return loadRecords();
    el('aeTotal').textContent = String(data.totalElements || 0);
    const rows = data.rows || [];
    const body = el('aeRecordsBody');
    const empty = el('aeEmpty');
    empty.hidden = rows.length > 0;
    empty.textContent = I18n.t('analysis_evidence.empty');
    // 마지막 칸은 그 답변의 Trace — Trace 가 닫힌 사람에게는 서지 않는다(web_quvi 가 Trace 로 가는 링크마다 건 `can.TRACE`).
    const trace = holdsAny(GATES.TRACE);
    body.innerHTML = rows.map(r => `<tr>
        <td>${esc(when(r.at))}</td>
        <td>${esc(r.user_id || '')}</td>
        <td>${esc(channelLabel(r.channel))}</td>
        <td class="cell-wrap">${clipCell(r.question || '')}</td>
        <td>${stageChip(r.stage)}${r.used_known === false ? ` <span class="pill pill--neutral" title="${esc(I18n.t(kind === 'M' ? 'analysis_evidence.unanalyzed' : 'analysis_evidence.unmatched'))}">?</span>` : ''}</td>
        <td>${r.rank == null ? '—' : esc(String(r.rank))}</td>
        <td class="cell-wrap">${esc(reasonText(r))}</td>
        <td>${r.version_id == null ? '—' : esc(I18n.t('analysis_evidence.version', r.version_id))}</td>
        <td class="admin-table__actions">${trace ? `<a class="button button--dark button--xs" href="${esc(traceHref(r.workflow_id))}">${esc(I18n.t('analysis_evidence.trace'))}</a>` : ''}</td>
    </tr>`).join('');
}

// ── 공통 ──

function reload() {
    return guard(recordsMode ? loadRecords : loadSummary, I18n.t('analysis_evidence.loadFailed'));
}

function fromScratch() {
    page = 0;
    return reload();
}

function setupHeader() {
    el('aeTitle').textContent = recordsMode && kind !== 'M' ? '' : (recordsMode ? key : model);
    document.title = (recordsMode ? key : model) + ' — ' + I18n.t('analysis_evidence.title');
    el('aeKindPill').textContent = recordsMode ? (kindLabel(kind) || kind) : kindLabel('M');
    el('aeKindPill').className = `pill pill--${KIND_COLOR[recordsMode ? kind : 'M'] || 'neutral'}`;
    const expr = el('aeTitleExpr');
    expr.hidden = !(recordsMode && kind !== 'M');
    if (!expr.hidden) expr.textContent = key;
    const back = el('aeBack');
    if (recordsMode) {
        back.textContent = I18n.t('analysis_evidence.backToModel', model);
        back.href = PATH + '?' + addressOf(currentFilters(), {});
    } else {
        back.textContent = I18n.t('analysis_evidence.back');
        // 집계 자리는 Semantic Table 카드에서 들어온다 — 그 카드로 돌아간다.
        back.href = model ? '/admin/semantic-layer?table=' + encodeURIComponent(model) : '/admin/semantic-layer';
    }
    el('aeSummaryTable').hidden = recordsMode;
    el('aeRecordsTable').hidden = !recordsMode;
    el('aeStage').hidden = !recordsMode;
}

export const AnalysisEvidence = {
    /** 한 번만 부른다 — web_quvi 가 모듈을 실을 때 걸던 듣기. */
    mount() {
        pager = pageBar('ae', {
            get: () => page,
            set: n => { page = n; },
            reload,
            scroll: el('aeRecordsBody').closest('.admin-table-scroll')
        });
        sorter = bindSort(el('aeRecordsTable'), { sort: DEFAULT_SORT, defaultSort: DEFAULT_SORT,
            onChange(next) { sort = next; fromScratch(); } });
        Object.values(FILTERS).forEach(id => el(id).addEventListener('change', () => {
            if (id === 'aeUser') exactUser = false;
            if (recordsMode) el('aeBack').href = PATH + '?' + addressOf(currentFilters(), {});
            fromScratch();
        }));
        el('aeRefresh').addEventListener('click', fromScratch);
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소의 항목·조건·정렬·page 를 읽고 다시 읽는다. */
    show() {
        loadToken++;
        const url = new URLSearchParams(frameLocation.search);
        model = url.get('table') || '';
        kind = url.get('kind') || '';
        key = url.get('key') || '';
        recordsMode = !!(kind && key);
        page = recordsMode ? Math.max(0, parseInt(url.get('page'), 10) || 0) : 0;
        exactUser = url.get('exactUser') === 'true';
        // 다른 화면이 조건을 실어 보낸다(Semantic Table 카드 → 이 화면) — 주소의 조건으로 연다.
        Object.entries(FILTERS).forEach(([name, id]) => { el(id).value = url.get(name) || ''; });
        sort = recordsMode ? parseSort(url.get('sort'), { columns: sortColumns(el('aeRecordsTable')), defaultSort: DEFAULT_SORT })
            : DEFAULT_SORT;
        sorter.set(sort);
        el('aeSummaryBody').innerHTML = '';
        el('aeRecordsBody').innerHTML = '';
        el('aeCounts').hidden = true;
        el('aeTruncated').hidden = true;
        el('aePager').hidden = true;
        el('aeTotal').textContent = '0';
        setupHeader();
        if (model) {
            Loading.into(el('aeEmpty'));
            el('aeEmpty').hidden = false;
            return reload();
        }
        el('aeEmpty').hidden = false;
        el('aeEmpty').textContent = I18n.t('analysis_evidence.noModel');
        return Promise.resolve();
    }
};
