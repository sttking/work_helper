/**
 * Trace 화면들이 함께 쓰는 조각 — web_quvi trace/fragments/trace-cells.html(시계 표시·상태 배지·신호 칸)과 trace/trace.html 의 조각
 * (탭 줄·쪽 줄·발화 한 줄·정렬 머리)을 같은 markup 으로 그린다. 글은 모두 이스케이프한다 — 서버의 th:text 와 같다.
 */
import { TraceSignals, TraceQuestion, TraceFailure, durationText } from './trace-dto.js';
import { withParam } from './trace-conditions.js';

export function esc(value) {
    return DOMUtils.escapeHtml(value == null ? '' : String(value));
}

function attr(name, value) {
    return value == null ? '' : ' ' + name + '="' + esc(value) + '"';
}

/** 서버 시계로 적은 시각 — web_quvi `@timeText.text`. 값이 없으면 ''. */
export function timeText(value) {
    return value == null ? '' : TimeText.text(value, { zone: QuviServerTime.zone });
}

/** Java MessageFormat 이 정수 인자에 붙이는 자릿수 구분(1,234) — 건수 문장에 쓴다. */
export function countText(n) {
    return Number(n || 0).toLocaleString('en-US');
}

// 이 화면의 시각이 어느 시계인지 — 운영 화면은 서버 시계 KST 이고, 채팅의 대화 목록·보고서는 브라우저 시간대다.
export function zoneNote() {
    return '<span class="pill pill--neutral" translate="no" title="' + esc(I18n.t('trace.zone.title')) + '">'
        + esc(I18n.t('trace.zone')) + '</span>';
}

/** 발화 상태 배지 — Trace 목록·Session 상세·발화 상세가 이 한 벌로 상태의 이름과 색을 고른다. title 이 null 이면 붙지 않는다. */
export function statusBadge(status, title) {
    var mod = status === 'completed' ? ' status-badge--success' : status === 'error' ? ' status-badge--error' : ' status-badge--neutral';
    return '<span class="status-badge' + mod + '"' + attr('title', title) + '>'
        + esc(status != null ? I18n.t('trace.status.' + status) : '-') + '</span>';
}

/** Session 의 상태 — 열려 있으면 초록, 아니면 회색. */
export function sessionStatusBadge(status) {
    return '<span class="status-badge ' + (status === 'active' ? 'status-badge--success' : 'status-badge--neutral') + '">'
        + esc(status != null ? I18n.t('trace.status.' + status) : '-') + '</span>';
}

// 목록 한 줄의 상태 칸 — 실패 사유가 기록된 발화는 배지에 사유 한 줄을 얹는다.
export function workflowStatusBadge(w) {
    return statusBadge(w.workflowStatus, TraceFailure.summary(w.failure));
}

/**
 * 목록 한 줄의 Signals 칸 내용. `vocWorkflowIds` 는 신고가 달린 발화 id 의 Set(신고를 못 읽으면 null). 신고는 코어의 표식이 아니라
 * 다른 domain 의 사실이지만, 운영자가 이 칸에서 찾는 것("다시 볼 이유")은 같아서 같은 자리에 선다. 행 전체가 이미 상세로 가는
 * 링크라 여기에 또 링크를 넣지 않는다.
 */
export function signalsCell(w, vocWorkflowIds) {
    var badges = TraceSignals.badges(w.signals);
    var voc = !!vocWorkflowIds && vocWorkflowIds.has(w.workflowId);
    var out = badges.map(function (b) {
        return '<span class="status-badge ' + esc(b.modifier) + '"' + attr('title', b.title) + '>'
            + (b.before ? '<span class="status-badge__fixed">' + esc(b.before) + '</span>' : '')
            + (b.name != null ? '<span class="status-badge__clip">' + esc(b.name) + '</span>' : '')
            + (b.after ? '<span class="status-badge__fixed">' + esc(b.after) + '</span>' : '')
            + '</span>';
    }).join('');
    if (voc) out += '<span class="status-badge status-badge--voc">VOC</span>';
    if (badges.length === 0 && !voc) out += '<span>-</span>';
    return out;
}

/**
 * Trace 의 탭 줄 — 세 탭(Workflow · Session · Statistics)은 같은 발화를 다르게 보는 자리이고, Slow Log 는 같은 일(지연을 쫓는다)이라
 * 여기 선다. `tabHref(view)` 는 그 탭의 주소, `count` 는 켜진 목록 탭의 건수, `slowLog` 는 그 사람에게 Slow Log 가 열리는가
 * (로그는 System Admin 만 읽는다).
 */
export function traceTabs(opts) {
    function tab(view, key, withCount) {
        var on = opts.active === view;
        var label = withCount ? '<span>' + esc(I18n.t(key)) + '</span>'
            + (on && opts.count != null ? '<span class="tabs__count">' + esc(String(opts.count)) + '</span>' : '')
            : esc(I18n.t(key));
        return '<a role="tab" href="' + esc(opts.tabHref(view)) + '" class="tabs__tab' + (on ? ' tabs__tab--active' : '') + '">'
            + label + '</a>';
    }
    return '<nav class="tabs" role="tablist" translate="no">'
        + tab('workflow', 'trace.tab.workflow', true)
        + tab('session', 'trace.tab.session', true)
        + tab('stats', 'trace.tab.statistics', false)
        + (opts.slowLog ? slowLogTab(opts.active === 'slowLog') : '')
        + '</nav>';
}

// Slow Log 이 켜진 탭이면 그 화면이 받아 둔 건수(#slowCount)를 단다 — web_quvi observability/slow-log.html 의 머리 줄.
function slowLogTab(on) {
    if (!on) return '<a role="tab" href="/admin/trace/slow-log" class="tabs__tab">' + esc(I18n.t('trace.tab.slowLog')) + '</a>';
    return '<a role="tab" href="/admin/trace/slow-log" class="tabs__tab tabs__tab--active" aria-selected="true">'
        + '<span>' + esc(I18n.t('trace.tab.slowLog')) + '</span><span class="tabs__count" id="slowCount">0</span></a>';
}

/**
 * 쪽 줄 — 숫자 링크는 지금 쪽 앞뒤 둘씩 최대 5개만 그린다. 창만 돌아서 쪽 수가 아무리 많아도 한 번 그리는 값이 같다. `list` 는
 * `{ number, totalPages }`, `base` 는 쪽을 뺀 지금 주소다. 쪽이 하나 이하면 ''.
 */
export function pageBar(list, base) {
    if (!list || list.totalPages <= 1) return '';
    var last = list.totalPages - 1;
    var winFrom = list.number > 2 ? list.number - 2 : 0;
    var winTo = list.number + 2 < last ? list.number + 2 : last;
    var link = function (page, cls, text) {
        return '<a class="button ' + cls + ' button--sm" href="' + esc(withParam(base, 'page', page)) + '">' + text + '</a>';
    };
    var out = '';
    if (list.number > 0) out += link(0, 'button--dark', '&laquo;') + link(list.number - 1, 'button--dark', '&lsaquo;');
    for (var i = winFrom; i <= winTo; i++) {
        out += '<a class="button button--sm ' + (i === list.number ? 'button--primary' : 'button--dark') + '" href="'
            + esc(withParam(base, 'page', i)) + '">' + (i + 1) + '</a>';
    }
    if (list.number < last) out += link(list.number + 1, 'button--dark', '&rsaquo;') + link(last, 'button--dark', '&raquo;');
    return '<div class="admin-pagination"><div class="admin-pagination__inner">' + out + '</div></div>';
}

/**
 * 정렬 머리 — 쪽을 서버가 자르는 목록이라 손잡이가 링크다: 정렬 중인 열을 누르면 방향을 뒤집고, 다른 열은 그 열의 첫 방향(first).
 * 기본 정렬이면 주소에 싣지 않는다. `sorted` 는 quvi-data 가 실제로 건 `{ key, dir }`(없으면 null), `sortBase` 에는 쪽이 없다.
 */
export function sortHead(col, first, label, fold, sorted, sortBase, defaultSort) {
    var on = !!sorted && sorted.key === col;
    var next = on ? (sorted.dir === 'asc' ? 'desc' : 'asc') : first;
    var href = col + ',' + next === defaultSort ? sortBase : withParam(sortBase, 'sort', col + ',' + next);
    return '<th' + (fold ? ' class="trace-fold"' : '') + ' data-sort="' + esc(col) + '"'
        + (first === 'desc' ? ' data-sort-default="desc"' : '')
        + (on ? ' aria-sort="' + (sorted.dir === 'desc' ? 'descending' : 'ascending') + '"' : '') + '>'
        + '<a class="admin-table__sort" href="' + esc(href) + '">' + esc(label) + '</a></th>';
}

/** 발화 상세 주소 — 상세의 "목록으로" 가 돌아올 주소를 싣는다. */
export function workflowHref(workflowId, back) {
    var path = '/admin/trace/workflows/' + encodeURIComponent(workflowId);
    return back == null ? path : withParam(path, 'back', back);
}

/**
 * 목록의 발화 한 줄. child 면 부모 밑에 붙은 하위 발화다(AskData 로 맡긴 질문). 오류 행은 행 전체가 옅은 붉은 바탕 + 왼쪽 선이라
 * 상태 칸을 읽지 않아도 훑다가 걸린다. 종료 시각은 열이 아니라 시작 칸의 title — 시작·소요로 대부분 읽히고, 종료는 둘의 합이라
 * 폭을 내줄 만큼 자주 필요하지 않다.
 */
export function workflowRow(w, child, detailBack, vocWorkflowIds) {
    var href = esc(workflowHref(w.workflowId, detailBack));
    var question = TraceQuestion.line(w.inputQuestion);
    var duration = durationText(w.workflowStart, w.workflowEnd);
    var cls = 'hl-row' + (child ? ' hl-row--child' : '') + (w.workflowStatus === 'error' ? ' hl-row--error' : '');
    return '<tr class="' + cls + '">'
        + '<td class="row-link-cell"><a class="row-link" href="' + href + '">' + workflowStatusBadge(w) + '</a></td>'
        + '<td class="row-link-cell trace-fold"><a class="row-link" href="' + href + '">' + esc(w.userId || '-') + '</a></td>'
        + '<td class="row-link-cell cell-fill"><a class="row-link" href="' + href + '"' + attr('title', question) + '>'
        + '<span class="trace-row-question">'
        + (child ? '<span class="hl-child-mark" title="' + esc(I18n.t('trace.list.spawned')) + '">↳</span>' : '')
        + esc(question || '') + '</span>'
        + '<span class="trace-row-meta"><span>' + esc(w.userId || '-') + '</span><span>' + esc(w.workflowType || '-') + '</span></span></a></td>'
        + '<td class="row-link-cell trace-fold"><a class="row-link" href="' + href + '">' + esc(w.workflowType || '-') + '</a></td>'
        + '<td class="row-link-cell"><a class="row-link trace-signals" href="' + href + '">' + signalsCell(w, vocWorkflowIds) + '</a></td>'
        + '<td class="row-link-cell"><a class="row-link" href="' + href + '" title="'
        + esc(I18n.t('trace.list.endedAt', w.workflowEnd != null ? timeText(w.workflowEnd) : '-')) + '">'
        + esc(w.workflowStart != null ? timeText(w.workflowStart) : '-')
        + ' <span class="trace-list__mute">' + esc('· ' + (duration || '-')) + '</span></a></td>'
        + '</tr>';
}
