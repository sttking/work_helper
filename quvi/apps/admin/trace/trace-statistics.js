/**
 * Trace 의 Statistics 탭 — web_quvi trace/trace-statistics.html 과 trace-statistics.js. 읽기만 한다. 조건은 Trace 의 조건 줄이 주소에
 * 싣고, 목록 화면(trace-list.js)이 푼 값을 root 의 data-* 로 받는다. 이 화면이 주소에 더 싣는 것은 안쪽 탭(statsTab) 하나다.
 *
 * 숫자를 판정하지 않는다 — 건수·비율의 분모는 quvi-data 가 보낸 값 그대로다. 세 표는 같은 답변을 다른 자리로 묶은 것이라 안쪽 탭을
 * 옮겨도 조건은 그대로다. ⛔ 쓰기를 붙이지 말 것 — 기록은 답변이 남긴 그 시점의 모습이다.
 */
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { TraceAPI } from '../core/trace-api.js';
import { guard, el, esc, clipCell, infoTip } from '../shared/ops-common.js';
import { traceHref as traceLink, groupHref as groupLink, percent } from './trace-statistics-links.js';
import { workflowHref } from './trace-cells.js';

const TYPES = ['SINGLE_VALUE', 'GROUPED', 'TOP_N', 'LIST', 'COMPOUND', 'UNKNOWN', 'UNRECORDED'];
// 기록된 질의 유형이 없는 UNRECORDED 는 모델 보기·필터 대상이 아니다.
const FILTERABLE_TYPES = TYPES.filter(t => t !== 'UNRECORDED');
// 분류 칩 — 색은 유형을 가를 뿐 성패가 아니다.
const TYPE_COLOR = {
    SINGLE_VALUE: 'blue', GROUPED: 'indigo', TOP_N: 'purple', LIST: 'green', COMPOUND: 'amber',
    UNKNOWN: 'neutral', UNRECORDED: 'neutral'
};
const TABS = ['questions', 'types', 'tables'];
// 안쪽 탭의 i — Table 선택률 탭의 문장 key 는 `models` 다(web_quvi 는 `tables` 로 찾아 key 가 그대로 보였다).
const NOTE_KEY = { questions: 'questions', types: 'types', tables: 'models' };

let tab = 'questions';
// 늦게 도착한 앞 주소의 응답이 그 사이 새로 그린 탭을 덮지 않게 하는 표.
let loadToken = 0;

function root() {
    return el('traceStatistics');
}

function t(key, ...args) {
    return esc(I18n.t(key, ...args));
}

function dataAttr(name, value) {
    return value == null || value === false ? '' : ' data-' + name + '="' + esc(String(value)) + '"';
}

/**
 * 탭의 몸 — web_quvi trace-statistics.html 그대로. `f` 는 trace-conditions.js 의 traceFields(서버가 푼 값과 같은 것)다. 숫자는 한 줄
 * 띠다 — 위를 카드로 채우면 표가 노트북 높이에서 서너 줄만 남는다. 숫자의 내역은 항목의 tooltip 이다.
 */
export function statisticsHtml(f) {
    const th = (key, num) => `<th${num ? ' class="admin-table__num"' : ''}>${t(key)}</th>`;
    const kpi = (id, key, goto, href) => `<a href="${href || '#'}" class="ae-overview__kpi"${goto ? ` data-goto="${goto}"` : ''}${id === 'aoKpiAsked' ? ' id="aoKpiAskedLink"' : ''}>
            <span class="ae-overview__kpi-label">${t(key)}</span>
            <span class="ae-overview__kpi-value" id="${id}">—</span>
        </a>`;
    return `<div id="traceStatistics" class="trace-statistics"${dataAttr('from', f.statsFrom)}${dataAttr('to', f.statsTo)}`
        + `${dataAttr('universe-id', f.filterUniverseId)}${dataAttr('user-id', f.filterUserId)}${dataAttr('channel', f.filterChannel)}`
        + `${dataAttr('type', f.filterQueryType)}${dataAttr('exclude-starter', f.filterExcludeStarter)}${dataAttr('tab', f.filterStatsTab)}>
    <div class="ae-overview__kpis">
        ${kpi('aoKpiAsked', 'analysis_evidence.overview.kpi.asked', null, '/admin/trace?view=workflow')}
        ${kpi('aoKpiAnswers', 'analysis_evidence.overview.kpi.answers', 'questions')}
        ${kpi('aoKpiGroups', 'analysis_evidence.overview.kpi.groups', 'questions')}
        ${kpi('aoKpiSelection', 'analysis_evidence.overview.kpi.selection', 'tables')}
        ${kpi('aoKpiCompound', 'analysis_evidence.overview.kpi.compound', 'types')}
    </div>
    <div class="ae-overview__tabs tabs-head">
        <div class="tabs" role="tablist" translate="no" id="aoInnerTabs">
            <button type="button" class="tabs__tab tabs__tab--active" data-tab="questions">${t('analysis_evidence.overview.tab.questions')}</button>
            <button type="button" class="tabs__tab" data-tab="types">${t('analysis_evidence.overview.tab.types')}</button>
            <button type="button" class="tabs__tab" data-tab="tables">${t('analysis_evidence.overview.tab.models')}</button>
        </div>
        <span id="aoNote"></span>
    </div>
    <div id="aoTruncated" class="alert alert--info alert--compact" hidden></div>
    <div class="admin-table-wrapper">
        <div class="admin-table-scroll">
            <table data-pane="questions" class="admin-table admin-table--inert-rows">
                <thead><tr>
                    ${th('analysis_evidence.overview.col.question')}${th('analysis_evidence.overview.col.share')}
                    ${th('analysis_evidence.overview.col.answers', true)}${th('analysis_evidence.overview.col.accounts', true)}
                    ${th('analysis_evidence.overview.type')}${th('analysis_evidence.overview.col.usedModels')}
                    ${th('analysis_evidence.overview.col.gold')}${th('analysis_evidence.overview.col.actions')}
                </tr></thead>
                <tbody id="aoQuestions"></tbody>
            </table>
            <table data-pane="types" class="admin-table admin-table--inert-rows" hidden>
                <thead><tr>
                    ${th('analysis_evidence.overview.type')}${th('analysis_evidence.overview.col.share')}
                    ${th('analysis_evidence.overview.col.answers', true)}${th('analysis_evidence.overview.col.topModels')}
                    ${th('analysis_evidence.overview.col.actions')}
                </tr></thead>
                <tbody id="aoTypes"></tbody>
            </table>
            <table data-pane="tables" class="admin-table admin-table--inert-rows" hidden>
                <thead><tr>
                    ${th('analysis_evidence.overview.col.model')}${th('analysis_evidence.overview.col.selectionRate')}
                    ${th('analysis_evidence.stage.used', true)}${th('analysis_evidence.stage.candidates', true)}
                    ${th('analysis_evidence.stage.lookedUp', true)}${th('analysis_evidence.stage.selected', true)}
                    ${th('analysis_evidence.overview.col.accounts', true)}${th('analysis_evidence.overview.col.actions')}
                </tr></thead>
                <tbody id="aoModels"></tbody>
            </table>
        </div>
        <div id="aoEmpty" class="admin-table-empty"></div>
    </div>
</div>`;
}

// ── 조건 ──

// 목록 화면이 주소에서 푼 값 — 기간은 날짜로, 나머지는 칸에 든 그대로. 비운 칸은 싣지 않는다.
function currentFilters() {
    const d = root().dataset;
    const filters = {};
    if (d.from) filters.from = d.from;
    if (d.to) filters.to = d.to;
    if (d.universeId) filters.universeId = d.universeId;
    if (d.userId) filters.userId = d.userId;
    if (d.channel) filters.channel = d.channel;
    if (d.type) filters.type = d.type;
    if (d.excludeStarter === 'true') filters.excludeStarter = 'true';
    return filters;
}

function period() {
    const f = currentFilters();
    return { from: f.from || '', to: f.to || '' };
}

// 안쪽 탭만 주소에 싣는다 — 나머지 조건은 조건 줄이 이미 실었다. 쉼표·쌍점은 목록의 링크처럼 그대로 둔다.
function syncAddress() {
    const params = new URLSearchParams(frameLocation.search);
    if (tab !== 'questions') params.set('statsTab', tab);
    else params.delete('statsTab');
    const qs = params.toString().replace(/%2C/gi, ',').replace(/%3A/gi, ':');
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + (qs ? '?' + qs : ''));
    const hidden = document.querySelector('#traceFilters input[name="statsTab"]');
    if (hidden) hidden.value = tab;
}

// ── 그리기 ──

export function typeLabel(type) {
    return I18n.t('analysis_evidence.overview.typeName.' + (TYPES.includes(type) ? type : 'UNKNOWN'));
}

function typeChip(type) {
    return `<span class="pill pill--${TYPE_COLOR[type] || 'neutral'}">${esc(typeLabel(type))}</span>`;
}

function modelChips(names) {
    if (!names || !names.length) return '<span class="pill pill--neutral">—</span>';
    return names.map(n => `<span class="pill pill--blue">${esc(n)}</span>`).join(' ');
}

// 막대는 크기 하나만 말한다. 정확한 값은 옆 숫자와 tooltip 이 말한다.
function bar(value, max, label, tip) {
    const width = max > 0 ? Math.max(2, Math.round(value / max * 100)) : 0;
    return `<div class="ae-overview__bar" data-tooltip="${esc(tip)}">
        <span class="ae-overview__bar-track"><span class="ae-overview__bar-fill" style="width:${width}%"></span></span>
        <span class="ae-overview__bar-num">${esc(label)}</span>
    </div>`;
}

// 표의 첫 칸 — 그 행이 무엇인가. 굵게는 이것 하나뿐이고 보조 설명은 그 아래 둘째 줄이다.
function subject(main, sub, rank) {
    return `<td class="cell-wrap">${rank ? `<span class="ae-overview__rank">${esc(rank)}</span>` : ''}`
        + `<span class="ae-overview__subject">${main}</span>`
        + (sub ? `<div class="ae-overview__sub">${sub}</div>` : '') + '</td>';
}

function traceHref(extra) {
    return traceLink(frameLocation.search, period(), extra);
}

function groupHref(q) {
    return groupLink(frameLocation.search, period(), q);
}

function goldCell(gold) {
    if (gold === null || gold === undefined) return '<span class="status-badge status-badge--neutral">?</span>';
    return gold
        ? `<span class="status-badge status-badge--success">${esc(I18n.t('analysis_evidence.overview.gold.yes'))}</span>`
        : `<span class="status-badge status-badge--neutral">${esc(I18n.t('analysis_evidence.overview.gold.no'))}</span>`;
}

function renderQuestions(data) {
    const total = data.answers || 0;
    const max = Math.max(...(data.questions || []).map(q => q.answers), 1);
    el('aoQuestions').innerHTML = (data.questions || []).map((q, i) => {
        const starter = q.starter ? ` <span class="pill pill--amber">Starter Question</span>` : '';
        const similar = (q.similar || []).join(' · ');
        const more = q.variants > 1 + (q.similar || []).length
            ? ' ' + I18n.t('analysis_evidence.overview.moreVariants', q.variants - 1 - q.similar.length) : '';
        return `<tr>
            ${subject(clipCell(q.question || '—') + starter, clipCell(similar + more), i + 1)}
            <td>${bar(q.answers, max, percent(q.answers, total, 1),
                    I18n.t('analysis_evidence.overview.tip.answers', q.answers, percent(q.answers, total, 1)))}</td>
            <td class="admin-table__num"><a href="${esc(groupHref(q))}">${q.answers}</a></td>
            <td class="admin-table__num">${q.accounts}</td>
            <td>${typeChip(q.type)}</td>
            <td class="cell-wrap">${modelChips(q.tables)}</td>
            <td>${data.gold_unavailable ? goldCell(null) : goldCell(q.gold)}</td>
            <td class="admin-table__actions"><a class="button button--dark button--xs" href="${esc(workflowHref(q.latest_workflow_id || ''))}">Trace</a></td>
        </tr>`;
    }).join('');
}

function renderTypes(data) {
    const total = data.answers || 0;
    const max = Math.max(...(data.types || []).map(x => x.answers), 1);
    el('aoTypes').innerHTML = (data.types || []).map(x => `<tr>
        ${subject(esc(typeLabel(x.type)), esc(I18n.t('analysis_evidence.overview.typeRule.' + (TYPES.includes(x.type) ? x.type : 'UNKNOWN'))))}
        <td>${bar(x.answers, max, percent(x.answers, total, 0),
                I18n.t('analysis_evidence.overview.tip.answers', x.answers, percent(x.answers, total, 1)))}</td>
        <td class="admin-table__num">${x.answers}</td>
        <td class="cell-wrap">${modelChips(x.tables)}</td>
        <td class="admin-table__actions">${FILTERABLE_TYPES.includes(x.type)
            ? `<button type="button" class="button button--dark button--xs" data-type="${esc(x.type)}">${esc(I18n.t('analysis_evidence.overview.seeModels'))}</button>`
            : ''}</td>
    </tr>`).join('');
}

function renderModels(data) {
    el('aoModels').innerHTML = (data.tables || []).map(m => {
        const rate = m.candidates ? m.selected / m.candidates * 100 : 0;
        // 후보로 자주 오르는데 선택이 드문 Table — 설명·이름을 손볼 자리다.
        const warn = m.candidates >= 20 && rate < 15
            ? ` <span class="status-badge status-badge--warning">${esc(I18n.t('analysis_evidence.overview.candidateOnly'))}</span>` : '';
        const last = m.last_used ? I18n.t('analysis_evidence.overview.lastUsed', String(m.last_used).replace('T', ' ').slice(0, 16)) : '';
        // 분석 근거 화면은 channel 을 비우면 테스트까지 센다 — 이 화면의 기본(사용자 질문)을 그대로 실어 같은 것을 센다
        const f = currentFilters();
        const records = new URLSearchParams({ table: m.name, ...period(), channel: f.channel || 'QUESTIONS' });
        if (f.universeId) records.set('universeId', f.universeId);
        if (f.userId) {
            records.set('userId', f.userId);
            records.set('exactUser', 'true');
        }
        return `<tr>
            ${subject(clipCell(m.name) + warn, esc(last))}
            <td>${bar(rate, 100, rate.toFixed(0) + '%',
                    I18n.t('analysis_evidence.overview.tip.selection', m.selected, m.candidates))}</td>
            <td class="admin-table__num">${m.used}</td>
            <td class="admin-table__num">${m.candidates}</td>
            <td class="admin-table__num">${m.looked_up}</td>
            <td class="admin-table__num">${m.selected}</td>
            <td class="admin-table__num">${m.accounts}</td>
            <td class="admin-table__actions"><a class="button button--dark button--xs" href="/admin/analysis-evidence?${esc(records.toString())}">${esc(I18n.t('analysis_evidence.col.records'))}</a></td>
        </tr>`;
    }).join('');
}

// 띠의 한 칸 — 숫자는 눈에, 그 내역은 칸의 tooltip 에.
function kpi(id, value, meta) {
    const cell = el(id);
    cell.textContent = value;
    cell.closest('.ae-overview__kpi').dataset.tooltip = meta;
}

function renderKpis(data) {
    const asked = data.asked || 0;
    const askedAnswered = data.asked_answered || 0;
    const askedErrors = data.asked_errors || 0;
    kpi('aoKpiAsked', asked.toLocaleString(), I18n.t('analysis_evidence.overview.kpi.askedMeta',
        askedAnswered.toLocaleString(), Math.max(asked - askedAnswered - askedErrors, 0).toLocaleString(),
        askedErrors.toLocaleString()));
    el('aoKpiAskedLink').setAttribute('href', traceHref({}));
    const answers = data.answers || 0;
    kpi('aoKpiAnswers', answers.toLocaleString(), I18n.t('analysis_evidence.overview.kpi.answersMeta',
        (data.answer_accounts || 0).toLocaleString()));
    kpi('aoKpiGroups', (data.groups || 0).toLocaleString(),
        I18n.t('analysis_evidence.overview.kpi.groupsMeta', percent(data.top10_answers || 0, answers, 0)));
    kpi('aoKpiSelection', percent(data.table_selected || 0, data.table_candidates || 0, 0),
        I18n.t('analysis_evidence.overview.kpi.selectionMeta',
            (data.table_candidates || 0).toLocaleString(), (data.table_selected || 0).toLocaleString()));
    const compound = ((data.types || []).find(x => x.type === 'COMPOUND') || {}).answers || 0;
    kpi('aoKpiCompound', percent(compound, answers, 0), I18n.t('analysis_evidence.overview.kpi.compoundMeta', compound));
}

// 계정 목록은 quvi-data 가 계정을 고르기 전의 것으로 준다 — 사용자 칸이 고를 후보(datalist)로 쓴다.
function renderAccounts(data) {
    const list = el('traceUserList');
    if (!list) return;
    list.innerHTML = (data.accounts || []).map(a => `<option value="${esc(a.user_id)}">${esc(I18n.t('analysis_evidence.overview.accountOption',
        a.user_id, a.asked, a.answered))}</option>`).join('');
}

function renderTab() {
    root().querySelectorAll('#aoInnerTabs .tabs__tab').forEach(b => b.classList.toggle('tabs__tab--active', b.dataset.tab === tab));
    root().querySelectorAll('[data-pane]').forEach(p => { p.hidden = p.dataset.pane !== tab; });
    el('aoNote').innerHTML = infoTip(I18n.t('analysis_evidence.overview.note.' + NOTE_KEY[tab]));
    const body = el({ questions: 'aoQuestions', types: 'aoTypes', tables: 'aoModels' }[tab]);
    const empty = el('aoEmpty');
    empty.hidden = body.children.length > 0;
    empty.textContent = I18n.t('analysis_evidence.empty');
}

async function load(token) {
    syncAddress();
    const data = await TraceAPI.statistics(currentFilters());
    if (token !== loadToken || !root()) return;
    renderAccounts(data);
    renderKpis(data);
    renderQuestions(data);
    renderTypes(data);
    renderModels(data);
    const note = el('aoTruncated');
    note.hidden = !data.truncated;
    if (data.truncated) {
        note.textContent = I18n.t('analysis_evidence.truncated', data.totalElements, data.scanned);
    }
    renderTab();
    return true;
}

/**
 * 목록 화면이 이 탭의 몸(statisticsHtml)을 그린 뒤 부른다 — 칸을 채우고, 손잡이를 달고, 읽는다. `go(href)` 는 같은 화면 안의 주소
 * 이동이다(조건이 바뀌는 [Table 보기]).
 */
export async function openStatistics(go) {
    const token = ++loadToken;
    tab = TABS.includes(root().dataset.tab) ? root().dataset.tab : 'questions';

    // 질의 유형 칸은 조건 줄에 있지만 그 갈래 이름은 이 화면의 것이다.
    const typeSelect = el('traceQueryType');
    if (typeSelect) {
        typeSelect.insertAdjacentHTML('beforeend',
            FILTERABLE_TYPES.map(x => `<option value="${x}">${esc(typeLabel(x))}</option>`).join(''));
        typeSelect.value = typeSelect.dataset.selected || '';
    }

    root().querySelectorAll('#aoInnerTabs .tabs__tab').forEach(b => b.addEventListener('click', () => {
        tab = b.dataset.tab;
        syncAddress();
        renderTab();
    }));
    root().querySelectorAll('[data-goto]').forEach(card => card.addEventListener('click', e => {
        e.preventDefault();
        tab = card.dataset.goto;
        syncAddress();
        renderTab();
    }));
    // 유형 한 줄에서 [Table 보기] — 그 유형으로 거른 Table 표로 간다(조건이 바뀌므로 주소를 다시 연다).
    el('aoTypes').addEventListener('click', e => {
        const button = e.target.closest('[data-type]');
        if (!button) return;
        const params = new URLSearchParams(frameLocation.search);
        params.set('queryType', button.dataset.type);
        params.set('statsTab', 'tables');
        return go(frameLocation.pathname + '?' + params.toString().replace(/%2C/gi, ',').replace(/%3A/gi, ':'));
    });

    Loading.into(el('aoEmpty'));
    const done = await guard(() => load(token), I18n.t('analysis_evidence.loadFailed'));
    // 못 읽었으면 기다림을 남기지 않는다 — 「불러오지 못했습니다」 와 0 건은 다른 사실이다.
    if (!done && token === loadToken && root()) el('aoEmpty').textContent = I18n.t('common.loadFailed');
}
