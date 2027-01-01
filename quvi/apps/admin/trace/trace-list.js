/**
 * Trace 목록 — web_quvi trace/trace.html(TraceViewController#loadTracePage 가 서버에서 그리던 것)과 trace.js 의 목록 동작(넘어온 조건
 * 칩의 ×·[직접] 기간)을 옮겼다. 세 탭은 같은 발화를 다르게 보는 자리다: 한 건씩(Workflow) · 대화로 묶어(Session) · 한 기간을 세어
 * (Statistics). 그래서 조건 줄을 함께 쓰고, 탭을 옮겨도 조건은 그대로다(탭 링크가 조건을 싣는다).
 *
 * 주소가 화면의 정본 상태다 — web_quvi 처럼 칸·링크·쪽 이동이 모두 `/admin/trace?…` 주소이고, 화면은 설 때마다 그 주소를 읽어
 * 새로 연 페이지처럼 다시 그린다. Statistics 의 몸(숫자 띠·안쪽 탭·표)은 trace-statistics.js 가 그리고 읽는다 — 이 모듈은 그 자리와
 * 조건 줄까지만 세운다.
 */
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { TraceAPI } from '../core/trace-api.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import { guard, notify } from '../shared/ops-common.js';
import { TRACE_PATH, PERIOD_PRESETS, traceRequest, traceLinks, traceFields, traceUrl, withParam, parseSort, rangeText,
    parseDateTime, serverToday } from './trace-conditions.js';
import { toPage, durationText } from './trace-dto.js';
import { esc, timeText, zoneNote, traceTabs, pageBar, sortHead, workflowRow, sessionStatusBadge } from './trace-cells.js';
import { statisticsHtml, openStatistics, typeLabel as queryTypeLabel } from './trace-statistics.js';

const ROOT = 'history-content';
const DEFAULT_SORT = 'time,desc';
const SINCE_PRESETS = ['10m', '1h', '24h'];

// 늦게 도착한 앞 주소의 응답이 그 사이 새로 연 주소의 화면을 덮지 않게 하는 표.
let loadToken = 0;

function can(gate) {
    return !!GATES[gate] && holdsAny(GATES[gate]);
}

function t(key, ...args) {
    return esc(I18n.t(key, ...args));
}

function selectedAttr(on) {
    return on ? ' selected' : '';
}

function valueAttr(value) {
    return value == null ? '' : ' value="' + esc(value) + '"';
}

function setClass(on) {
    return on ? ' admin-filter-input--set' : '';
}

function toggle(name, label, checked, title) {
    return '<label class="toggle toggle--mini"' + (title ? ' title="' + esc(title) + '"' : '') + '>'
        + '<span class="toggle__label">' + esc(label) + '</span>'
        + '<span class="toggle__switch">'
        + '<input type="checkbox" name="' + name + '" value="true" class="toggle__input"' + (checked ? ' checked' : '') + '>'
        + '<span class="toggle__track"></span><span class="toggle__thumb"></span></span></label>';
}

function hidden(name, value, extra) {
    return '<input type="hidden" name="' + name + '"' + valueAttr(value) + (extra || '') + '>';
}

// ===== 머리 줄 — 왼쪽은 무엇을 볼지(탭), 오른쪽은 지금 상황(최근 창의 요약) =====

// 목록 위 요약 — 목록을 거르지 않는다. 분모(turns)가 같이 서야 "5건" 이 87건 중인지 5건 중인지 읽힌다. 숫자를 누를 때만 그 창이
// 목록 조건이 된다(그 시점의 절대 시각으로 굳어 링크가 공유된다).
function summaryHtml(m) {
    const s = m.summary;
    const f = m.fields;
    const from = parseDateTime(s.from);
    const fromStr = from ? rangeText(from) : null;
    const metric = (extra, cls, count, key) => {
        const href = traceUrl([['view', 'workflow'], ['since', s.since], ['startFrom', fromStr]].concat(extra,
            [['universeId', f.filterUniverseId]]));
        return `<a class="trace-summary__metric${cls}" href="${esc(href)}"><b>${esc(String(count))}</b> ${t(key)}</a>`;
    };
    return `<div class="trace-summary" translate="no">
        <div class="trace-summary__windows">
            <div class="segmented segmented--sm">${SINCE_PRESETS.map(w =>
                `<a class="segmented__option${s.since === w ? ' segmented__option--active' : ''}" href="${esc(withParam(m.links.sinceBase, 'since', w))}">${esc(w)}</a>`).join('')}</div>
            <input type="text" name="since" class="trace-summary__since" maxlength="6"${valueAttr(f.filterSince)} placeholder="45m" title="${t('trace.summary.since.title')}">
            <button type="button" class="button button--dark button--xs trace-summary__set" data-trace-submit>${t('trace.summary.set')}</button>
        </div>
        <div class="trace-summary__counts" title="${t('trace.summary.counts.title', s.since)}">
            <span class="trace-summary__label">${t('trace.summary.last', s.since)}</span>
            ${metric([], '', s.turns, 'trace.summary.turns')}
            ${metric([['status', 'error']], s.errors > 0 ? ' trace-metric--alert' : ' trace-metric--quiet', s.errors, 'trace.summary.error')}
            ${metric([['hasSignal', 'true']], s.signals > 0 ? ' trace-metric--warn' : ' trace-metric--quiet', s.signals, 'trace.summary.signals')}
            ${s.turns === 0 ? `<span class="trace-summary__idle">${t('trace.summary.idle')}</span>` : ''}
        </div>
    </div>`;
}

function headHtml(m) {
    const tab = m.req.tab;
    const list = tab === 'workflow' ? m.workflows : tab === 'session' ? m.sessions : null;
    return '<div class="trace-head tabs-head">'
        + traceTabs({ active: tab, tabHref: view => withParam(m.links.tabBase, 'view', view),
            count: list ? list.totalElements : null, slowLog: can('SLOW_LOG') })
        + zoneNote()
        + (m.summary ? summaryHtml(m) : '')
        + '</div>';
}

// ===== 조건 — 질문·기간은 줄에 늘 서고, 나머지 칸은 [조건 더하기] 판에 있다. 걸린 것은 줄 아래 칩으로 서서 하나씩 푼다.
// 그 탭에 없는 조건은 칸 대신 숨은 값으로 실려, 탭을 오가도 풀리지 않는다. =====

const CHANNELS = [
    ['QUESTIONS', 'trace.filter.type.questions'], ['CHAT', 'Chat'], ['NL2SQL', 'API'], ['MCP', 'MCP'], ['QUVI_BOT', 'Agent'],
    ['TRIGGER', 'Trigger'], ['BOT_TRIGGER', 'Agent Trigger'], ['BOT_TEST', 'trace.filter.type.quviBotTest'],
    ['EVAL', 'Eval'], ['REPORT', 'trace.filter.type.report']
];
const SESSION_STATUSES = ['active', 'closed', 'deleted'];
const WORKFLOW_STATUSES = ['active', 'completed', 'error', 'waiting', 'canceled'];

function channelLabel(label) {
    return label.indexOf('trace.') === 0 ? I18n.t(label) : label;
}

function field(label, control) {
    return '<label class="trace-more__field"><span class="admin-filter-label">' + label + '</span>' + control + '</label>';
}

// 걸린 조건 하나. `drop` 이 없으면 풀 수 없는 조건이라 × 도 없다.
function chip(label, value, drop) {
    return '<span class="pill pill--blue pill--rounded trace-chip"><span class="trace-chip__text">' + label
        + (value == null ? '' : ' <b>' + esc(value) + '</b>') + '</span>'
        + (drop ? '<a class="trace-chip__x" href="#" data-drop="' + drop + '" aria-label="' + label + ' — ' + t('trace.carried.remove') + '">×</a>' : '')
        + '</span>';
}

// 지금 탭의 목록에 실제로 걸린 것만 — 다른 탭의 것이라 값만 실린 조건은 세우지 않는다.
function chipsHtml(m) {
    const f = m.fields;
    const tab = m.req.tab;
    const chips = [];
    if (tab === 'workflow' && f.filterGroup != null) chips.push(chip(t('trace.carried.group'), f.filterGroupLabel || f.filterGroup, 'group'));
    if (tab === 'workflow' && f.filterExactUser && f.filterUserId != null) chips.push(chip(t('trace.carried.exactUser'), f.filterUserId, 'exactUser'));
    else if (f.filterUserId != null) chips.push(chip(t('trace.filter.userId'), f.filterUserId, 'userId'));
    if (tab !== 'session' && f.filterChannel != null) {
        const known = CHANNELS.find(([value]) => value === f.filterChannel);
        // Statistics 가 비워 둔 종류 대신 거는 기본값은 주소에 없어 풀 것이 없다.
        chips.push(chip(t('trace.filter.type'), known ? channelLabel(known[1]) : f.filterChannel,
            m.req.conditions.channel != null ? 'channel' : null));
    }
    // 상태값은 축마다 다르고, 그 축에 없는 값은 목록을 거르지 않는다.
    const statuses = tab === 'session' ? SESSION_STATUSES : tab === 'workflow' ? WORKFLOW_STATUSES : [];
    if (statuses.includes(f.filterStatus)) chips.push(chip(t('trace.filter.status'), I18n.t('trace.status.' + f.filterStatus), 'status'));
    if (tab === 'workflow' && f.filterHasSignal) chips.push(chip(t('trace.filter.signal.only'), null, 'hasSignal'));
    if (tab === 'stats') {
        if (f.filterQueryType != null) {
            chips.push(chip(t('analysis_evidence.overview.type'), queryTypeLabel(f.filterQueryType), 'queryType'));
        }
        if (f.filterExcludeStarter) chips.push(chip(t('analysis_evidence.overview.excludeStarter'), null, 'excludeStarter'));
    }
    if (!chips.length) return '';
    return '<div class="trace-chips"><span class="trace-chips__label">' + t('trace.filter.applied') + '</span>' + chips.join('')
        + '<a class="trace-chips__clear" href="' + esc(TRACE_PATH + '?view=' + f.view) + '">' + t('trace.filter.clearAll') + '</a></div>';
}

// 드물게 쓰는 칸들. 그 탭에 없는 조건은 판 안에 숨은 값으로 둔다.
function moreHtml(m) {
    const f = m.fields;
    const tab = m.req.tab;
    const isWorkflow = tab === 'workflow';
    const isSession = tab === 'session';
    const isStats = tab === 'stats';
    // Statistics 에서는 계정 하나를 정확히 고른다 — 목록(datalist)은 그 화면이 채운다. Workflow·Session 에서는 조각으로 찾는다.
    let html = field(t('trace.filter.userId'),
        '<input type="text" name="userId" list="traceUserList" autocomplete="off" class="admin-filter-input'
        + setClass(f.filterUserId != null) + '"' + valueAttr(f.filterUserId) + '>')
        + '<datalist id="traceUserList"></datalist>';
    // 종류 — 발화 행의 진입 유형. Session 축에는 종류가 없다.
    if (!isSession) {
        html += field(t('trace.filter.type'), '<select name="channel" class="admin-filter-input'
            + setClass(f.filterChannel != null) + '"><option value="">' + t('trace.filter.any') + '</option>'
            + CHANNELS.filter(([value]) => !(isStats && value === 'REPORT')).map(([value, label]) =>
                '<option value="' + value + '"' + selectedAttr(f.filterChannel === value) + '>' + esc(channelLabel(label)) + '</option>').join('')
            + '</select>');
    } else if (f.filterChannel != null) {
        html += hidden('channel', f.filterChannel);
    }
    if (!isStats) {
        const statuses = isSession ? SESSION_STATUSES : WORKFLOW_STATUSES;
        html += field(t('trace.filter.status'), '<select name="status" class="admin-filter-input'
            + setClass(f.filterStatus != null) + '"><option value="">' + t('trace.filter.any') + '</option>'
            + statuses.map(s => '<option value="' + s + '"' + selectedAttr(f.filterStatus === s) + '>' + t('trace.status.' + s) + '</option>').join('')
            + '</select>');
    } else if (f.filterStatus != null) {
        // 상태값은 축마다 다른 enum 이라 Statistics 로 옮겨도 값만 싣는다(Statistics 는 상태로 거르지 않는다).
        html += hidden('status', f.filterStatus);
    }
    // 재검토 표식이 붙은 발화만 — 켬/끔이라 스위치다. 발화 축에만 있다.
    if (isWorkflow) html += toggle('hasSignal', I18n.t('trace.filter.signal.only'), f.filterHasSignal, I18n.t('trace.filter.signal.title'));
    else if (f.filterHasSignal) html += hidden('hasSignal', 'true');
    // Statistics 에만 있는 조건 — 답변의 것이라 발화 목록에는 걸리지 않는다.
    if (isStats) {
        html += field(t('analysis_evidence.overview.type'), '<select name="queryType" id="traceQueryType" class="admin-filter-input'
            + setClass(f.filterQueryType != null) + '"' + (f.filterQueryType != null ? ' data-selected="' + esc(f.filterQueryType) + '"' : '') + '>'
            + '<option value="">' + t('trace.filter.any') + '</option></select>')
            + toggle('excludeStarter', I18n.t('analysis_evidence.overview.excludeStarter'), f.filterExcludeStarter, null);
    } else {
        if (f.filterQueryType != null) html += hidden('queryType', f.filterQueryType);
        if (f.filterExcludeStarter) html += hidden('excludeStarter', 'true');
    }
    return '<div class="menu trace-more"><button type="button" class="button button--dark button--sm menu__trigger" id="traceMore"'
        + ' aria-expanded="false" aria-controls="traceMorePanel">' + t('trace.filter.add') + '</button>'
        + '<div class="menu__list trace-more__panel" id="traceMorePanel" role="group" aria-label="' + t('trace.filter.add') + '" hidden>'
        + html
        + '<button type="button" class="button button--dark button--sm trace-more__set" data-trace-submit>' + t('trace.summary.set') + '</button>'
        + '</div></div>';
}

function filtersHtml(m) {
    const f = m.fields;
    const tab = m.req.tab;
    const isSession = tab === 'session';
    const isStats = tab === 'stats';
    const searchLabel = I18n.t(isSession ? 'trace.filter.questionOrSessionId' : 'trace.filter.questionOrWorkflowId');
    let html = '<div id="traceFilters" class="admin-filters admin-filters--stacked">'
        + hidden('view', f.view)
        // 기간 프리셋은 링크(아래 segmented)다. 이 값은 검색을 눌러도 프리셋을 지키려고 싣는다 — [직접] 을 열면 꺼진다.
        + hidden('days', f.filterDays, ' id="tracePeriodDays"' + (f.periodCustom ? ' disabled' : ''))
        + (f.filterExactUser ? hidden('exactUser', 'true') : '')
        + (f.filterGroup != null ? hidden('group', f.filterGroup) : '')
        + (f.filterGroupLabel != null ? hidden('groupLabel', f.filterGroupLabel) : '')
        // 옛 링크의 종류 값(Report 등) — 칸은 channel 하나로 합쳤고, 이 값은 실려 온 그대로 둔다.
        + (f.filterWorkflowType != null ? hidden('workflowType', f.filterWorkflowType) : '')
        + (f.filterStatsTab != null ? hidden('statsTab', f.filterStatsTab) : '');

    html += '<div class="admin-filters__row">';
    // Statistics 는 질문 문장으로 거르지 못한다(묶음은 문장이 아니라 SQL 의 모양으로 정한다) — 값만 싣는다.
    if (!isStats) {
        html += '<label class="admin-filter-search">'
            + '<svg class="admin-filter-search__icon" fill="none" stroke="currentColor" viewBox="0 0 24 24" stroke-width="2" stroke-linecap="round" aria-hidden="true">'
            + '<circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>'
            // 오류 문구·로그에서 본 ID 를 붙여 넣어도 찾는다 — 그 앞부분이 맞는 행.
            + '<input type="text" name="question" class="admin-filter-input"' + valueAttr(f.filterQuestion)
            + ' placeholder="' + esc(searchLabel) + '" aria-label="' + esc(searchLabel) + '"></label>';
    } else if (f.filterQuestion != null) {
        html += hidden('question', f.filterQuestion);
    }
    html += '<div class="segmented" id="tracePeriod" role="group" aria-label="' + t('trace.filter.period') + '">'
        + PERIOD_PRESETS.map(d => '<a class="segmented__option' + (!f.periodCustom && f.filterDays === d ? ' segmented__option--active' : '')
            + '" href="' + esc(withParam(m.links.periodBase, 'days', d)) + '">'
            + (d === 1 ? t('trace.filter.period.today') : t('trace.filter.period.days', d)) + '</a>').join('')
        + '<button type="button" id="tracePeriodCustom" class="segmented__option' + (f.periodCustom ? ' segmented__option--active' : '') + '">'
        + t('trace.filter.period.custom') + '</button></div>'
        + '<div class="trace-range" id="traceRange"' + (f.periodCustom ? '' : ' hidden') + '>'
        + '<input type="datetime-local" class="admin-filter-input" name="startFrom" value="' + esc(f.rangeFrom) + '"'
        + (f.periodCustom ? '' : ' disabled') + ' title="' + t('trace.filter.startFrom') + '">'
        + '<span class="trace-range__sep">~</span>'
        + '<input type="datetime-local" class="admin-filter-input" name="startTo" value="' + esc(f.rangeTo) + '"'
        + (f.periodCustom ? '' : ' disabled') + ' title="' + t('trace.filter.startTo') + '">'
        + '</div>'
        + moreHtml(m)
        + '<div class="admin-filter-actions"><button type="button" class="button button--primary button--sm" data-trace-submit>'
        + t('trace.filter.search') + '</button></div>'
        + '</div>'
        + chipsHtml(m);
    return html + '</div>';
}

// ===== 목록 =====

function sessionRows(m) {
    return m.sessions.content.map(s => {
        const href = esc(withParam(TRACE_PATH + '/sessions/' + encodeURIComponent(s.sessionId), 'back', m.links.detailBack));
        const start = s.sessionStart != null ? timeText(s.sessionStart) : '-';
        const end = s.sessionEnd != null ? timeText(s.sessionEnd) : '-';
        const duration = durationText(s.sessionStart, s.sessionEnd) || '-';
        const cell = (text, fold) => `<td class="row-link-cell${fold ? ' trace-fold' : ''}"><a class="row-link" href="${href}">${esc(text)}</a></td>`;
        return '<tr class="hl-row">'
            + cell(s.userId || '-')
            + cell(s.universeName || '-', true)
            + `<td class="row-link-cell"><a class="row-link" href="${href}"${s.sessionQuestion != null ? ` title="${esc(s.sessionQuestion)}"` : ''}>${esc(s.sessionQuestion || '')}`
            + `<span class="trace-row-meta"><span>${esc(s.universeName || '-')}</span><span>${esc(start)}</span>`
            + `<span class="trace-row-meta__end">${esc(end)}</span><span>${esc(duration)}</span></span></a></td>`
            + cell(start, true) + cell(end, true) + cell(duration, true)
            + `<td class="row-link-cell"><a class="row-link" href="${href}">${sessionStatusBadge(s.sessionStatus)}</a></td>`
            + '</tr>';
    }).join('');
}

function sessionTable(m) {
    const head = (col, first, key, fold) => sortHead(col, first, I18n.t(key), fold, m.sorted, m.links.sortBase, DEFAULT_SORT);
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll">
        <table class="admin-table trace-table trace-table--session"><thead><tr>
            ${head('user', 'asc', 'trace.col.userId', false)}
            <th class="trace-fold">Universe</th>
            <th>${t('trace.col.firstQuestion')}</th>
            ${head('time', 'desc', 'trace.col.started', true)}
            ${head('ended', 'desc', 'trace.col.ended', true)}
            <th class="trace-fold">${t('trace.col.elapsed')}</th>
            ${head('status', 'asc', 'trace.col.status', false)}
        </tr></thead><tbody>${sessionRows(m)}</tbody></table></div>
        ${listEnd(m, m.sessions)}</div>`;
}

function workflowTable(m) {
    const head = (col, first, key, fold) => sortHead(col, first, I18n.t(key), fold, m.sorted, m.links.sortBase, DEFAULT_SORT);
    const rows = m.workflows.content.map(root => workflowRow(root, false, m.links.detailBack, m.vocIds)
        + (root.children || []).map(kid => workflowRow(kid, true, m.links.detailBack, m.vocIds)).join('')).join('');
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll">
        <table class="admin-table trace-table trace-table--workflow"><thead><tr>
            ${head('status', 'asc', 'trace.col.status', false)}
            ${head('user', 'asc', 'trace.col.userId', true)}
            <th>${t('trace.col.question')}</th>
            ${head('type', 'asc', 'trace.col.type', true)}
            <th>${t('trace.col.signals')}</th>
            ${head('time', 'desc', 'trace.col.startedElapsed', false)}
        </tr></thead><tbody>${rows}</tbody></table></div>
        ${listEnd(m, m.workflows)}</div>`;
}

// 목록을 못 읽었으면 「결과 없음」 이 아니라 못 읽었다고 말한다 — 0 건과 못 본 것은 다른 사실이다.
function listEnd(m, list) {
    if (m.failed) return `<div class="admin-table-empty"><p>${t('common.loadFailed')}</p></div>`;
    return list.content.length === 0 ? `<div class="admin-table-empty"><p>${t('trace.list.noResults')}</p></div>` : '';
}

function render(m) {
    const tab = m.req.tab;
    const list = tab === 'workflow' ? m.workflows : tab === 'session' ? m.sessions : null;
    return headHtml(m) + filtersHtml(m)
        // Statistics — 한 기간에 들어온 질문을 묶어 센다. 조회는 trace-statistics.js 가 한다.
        + (tab === 'stats' ? statisticsHtml(m.fields) : '')
        + (tab === 'session' ? sessionTable(m) : '')
        + (tab === 'workflow' ? workflowTable(m) : '')
        // 쪽 줄 — 모든 조건 + 탭 유지(listBase 가 쪽을 뺀 지금 주소다).
        + pageBar(list, m.links.listBase);
}

// ===== 동작 — web_quvi trace.js 의 목록 몫 =====

// 걸린 조건의 칩 — × 는 그 조건만 빼고 같은 목록을 다시 연다(쪽은 처음으로).
function initChips(root) {
    root.querySelectorAll('a[data-drop]').forEach(link => {
        const params = new URLSearchParams(frameLocation.search);
        params.delete(link.dataset.drop);
        if (link.dataset.drop === 'group') params.delete('groupLabel');
        params.delete('page');
        const qs = params.toString();
        link.setAttribute('href', frameLocation.pathname + (qs ? '?' + qs : ''));
    });
}

// [직접] — 프리셋을 끄고 날짜 칸을 연다. 칸은 지금 보던 기간으로 차 있다 — 빈 칸으로 열면 조건이 통째로 풀린다.
function initCustomPeriod(root) {
    const button = root.querySelector('#tracePeriodCustom');
    const range = root.querySelector('#traceRange');
    if (!button || !range) return;
    button.addEventListener('click', () => {
        range.hidden = false;
        range.querySelectorAll('input').forEach(input => { input.disabled = false; });
        const days = root.querySelector('#tracePeriodDays');
        if (days) days.disabled = true;
        root.querySelectorAll('#tracePeriod .segmented__option')
            .forEach(o => o.classList.toggle('segmented__option--active', o === button));
        const first = range.querySelector('input');
        if (first) first.focus();
    });
}

// [조건 더하기] 판 — 적용하지 않고 닫으면 열 때의 값으로 되돌린다. 바꾼 채 닫힌 칸이 다음 검색에 보이지 않게 실리지 않는다.
let undoMore = null;

function closeMore() {
    const panel = document.getElementById('traceMorePanel');
    if (!panel || panel.hidden) return false;
    panel.hidden = true;
    document.getElementById('traceMore').setAttribute('aria-expanded', 'false');
    if (undoMore) undoMore();
    undoMore = null;
    return true;
}

function initMore(root) {
    const button = root.querySelector('#traceMore');
    const panel = root.querySelector('#traceMorePanel');
    undoMore = null;
    button.addEventListener('click', () => {
        if (closeMore()) return;
        const before = [...panel.querySelectorAll('input[name], select[name]')].map(el => [el, el.value, el.checked]);
        undoMore = () => before.forEach(([el, value, checked]) => {
            if (el.getAttribute('type') === 'checkbox') el.checked = checked;
            else el.value = value;
        });
        panel.hidden = false;
        button.setAttribute('aria-expanded', 'true');
        panel.querySelector('input[name="userId"]').focus();
    });
}

// 화면은 주소가 바뀔 때마다 다시 그려지므로 문서에 거는 것은 한 번만 건다.
let dismissBound = false;

function bindDismiss() {
    if (dismissBound) return;
    dismissBound = true;
    document.addEventListener('click', ev => {
        // [검색] 은 판 밖에 서지만 판의 값을 싣는 단추다.
        if (!ev.target.closest('.trace-more, [data-trace-submit]')) closeMore();
    });
    document.addEventListener('keydown', ev => {
        if (ev.key === 'Escape' && !ev.isComposing && closeMore()) document.getElementById('traceMore').focus();
    });
}

/**
 * 조건 칸의 값 — web_quvi 의 조건 form 이 GET 으로 싣던 것(꺼진 칸은 빼고, 켜진 스위치만). 빈 값은 싣지 않는다 — 서버도 빈 칸을
 * 없는 조건으로 읽었다. 요약의 창 칸은 form 밖에 서지만 그 form 의 칸이었다(form 속성).
 */
export function conditionQuery(root) {
    const params = new URLSearchParams();
    root.querySelectorAll('input[name], select[name]').forEach(field => {
        if (field.disabled) return;
        if (field.getAttribute('type') === 'checkbox' && !field.checked) return;
        const value = field.getAttribute('type') === 'checkbox' ? (field.getAttribute('value') || 'on') : field.value;
        if (value != null && String(value) !== '') params.append(field.getAttribute('name'), value);
    });
    return params.toString().replace(/%2C/gi, ',').replace(/%3A/gi, ':');
}

// 앱 frame 은 form 제출을 막는다(sandbox 에 allow-forms 가 없다) — 검색·적용 단추와 칸의 Enter 가 그 GET 을 대신 주소로 옮긴다.
function initSubmit(root) {
    const submit = () => {
        const qs = conditionQuery(root);
        return go(TRACE_PATH + (qs ? '?' + qs : ''));
    };
    root.querySelectorAll('[data-trace-submit]').forEach(b => b.addEventListener('click', submit));
    root.querySelectorAll('input[type="text"], input[type="datetime-local"]').forEach(input => {
        input.addEventListener('keydown', ev => {
            if (ev.key !== 'Enter' || ev.isComposing) return;
            ev.preventDefault();
            return submit();
        });
    });
}

// 같은 화면 안의 주소 이동 — 앱의 화면 줄(core/screens.js)이 `/admin/…` 링크를 옮기는 것과 같다: frame 의 history 에 쌓고 다시 연다.
function go(href) {
    frameHistory.pushState(null, '', href);
    return TraceList.open();
}

// ===== 읽기 =====

async function load(req) {
    const list = req.tab === 'workflow' ? TraceAPI.workflows(req.filter, req.sort, req.page, req.size)
        : req.tab === 'session' ? TraceAPI.sessions(req.filter, req.sort, req.page, req.size) : null;
    // 요약은 목록 질의와 따로 돈다. 없거나 못 읽어도 목록은 뜬다 — 숫자 한 줄 때문에 목록을 못 보게 되는 쪽이 더 나쁘다.
    const summary = TraceAPI.summary(req.conditions.since).catch(() => null);
    let page = null;
    let failed = false;
    if (list) {
        page = await guard(() => list.then(toPage), I18n.t('common.loadFailed'));
        if (!page) {
            failed = true;
            page = toPage(null);
        }
    }
    if (page && page.windowCut) notify(I18n.t('trace.list.windowCut'), 'info');
    // 신고가 달린 행은 목록이 표시로 싣는다. 신고를 못 읽으면(chat 이 꺼진 배포·읽는 역할이 아닌 사람) 표시가 빠져 배지만 안 선다.
    const vocIds = new Set(req.tab === 'workflow' && !failed
        ? page.content.filter(w => w.hasVoc).map(w => w.workflowId) : []);
    return { page, failed, vocIds, summary: await summary };
}

export const TraceList = {
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소의 탭·기간·조건·정렬·쪽을 읽고 다시 읽는다. */
    async open() {
        const token = ++loadToken;
        const root = document.getElementById(ROOT);
        const today = serverToday(QuviServerTime.zone);
        const req = traceRequest(new URLSearchParams(frameLocation.search), today);
        // 처음 서는 화면만 기다림을 그린다 — 주소를 옮길 때는 브라우저가 페이지를 옮기듯 앞 화면이 새 화면이 설 때까지 남는다.
        if (!root.firstElementChild) Loading.into(root);
        const got = await load(req);
        if (token !== loadToken) return;
        const m = {
            req, summary: got.summary, failed: got.failed, vocIds: got.vocIds,
            workflows: req.tab === 'workflow' ? got.page : null,
            sessions: req.tab === 'session' ? got.page : null,
            // 머리 칸이 그리는 정렬은 quvi-data 가 실제로 건 것이다 — 모르는 값을 보냈으면 기본 정렬이 돌아온다.
            sorted: got.page ? parseSort(got.page.sort) : null,
            links: traceLinks(req, got.page ? got.page.sort : null),
            fields: traceFields(req, got.summary, today)
        };
        root.innerHTML = render(m);
        initChips(root);
        initCustomPeriod(root);
        initMore(root);
        bindDismiss();
        initSubmit(root);
        if (req.tab === 'stats') await openStatistics(go);
    },
    pop() {
        return TraceList.open();
    }
};
