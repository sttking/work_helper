/**
 * Session 상세 — web_quvi trace/trace-session.html(TraceViewController#sessionDetailPage 가 서버에서 그리던 것)을 옮겼다. 한 대화의
 * 발화(primary)와, 대화 기록이 있으면 그 말풍선(보조).
 *
 * 주소는 web_quvi 와 같다: `/admin/trace/sessions/{sessionId}?highlight=…&back=…`. 대화 기록·신고는 chat 의 것이라 그 도구가 없거나
 * 거절하면 그 자리만 빈다 — 발화 이력은 그대로 뜬다.
 */
import { frameLocation } from '../core/frame-history.js';
import { TraceAPI } from '../core/trace-api.js';
import { guard } from '../shared/ops-common.js';
import { backOrDefault, sessionDetailBack } from './trace-conditions.js';
import { TraceQuestion, durationText, sessionMessage } from './trace-dto.js';
import { esc, timeText, countText, zoneNote, sessionStatusBadge, workflowStatusBadge, signalsCell, workflowHref } from './trace-cells.js';

const ROOT = 'history-session-content';

let loadToken = 0;

function t(key, ...args) {
    return esc(I18n.t(key, ...args));
}

function sessionIdOf(path) {
    const m = /^\/admin\/trace\/sessions\/([^/]+)$/.exec(path);
    if (!m) return null;
    try { return decodeURIComponent(m[1]); } catch (e) { return m[1]; }
}

function headerHtml(backHref) {
    return `<div class="admin-page-header" translate="no"><div class="admin-page-header__left">
        <a href="${esc(backHref)}" class="button button--dark button--sm">${t('trace.session.back')}</a>
        ${zoneNote()}
    </div></div>`;
}

function metaRow(label, value) {
    return `<div class="voc-detail-meta-row"><span class="voc-detail-meta-label">${label}</span><span class="voc-detail-meta-value">${value}</span></div>`;
}

function infoHtml(s) {
    const deleted = s.deletedAt != null || s.deletedBy != null;
    return `<div class="voc-detail-section"><h2>${t('trace.session.info')}</h2><div class="voc-detail-meta">`
        + metaRow(t('trace.session.id'), esc(s.sessionId))
        + metaRow(t('trace.col.userId'), esc(s.userId || '-'))
        + metaRow('Universe', esc(s.universeName || '-'))
        + metaRow(t('trace.col.firstQuestion'), esc(s.sessionQuestion || '-'))
        + metaRow(t('trace.col.started'), esc(s.sessionStart != null ? timeText(s.sessionStart) : '-'))
        + metaRow(t('trace.col.ended'), esc(s.sessionEnd != null ? timeText(s.sessionEnd) : '-'))
        + metaRow(t('trace.col.status'), sessionStatusBadge(s.sessionStatus))
        // 사용자가 지운 session 만 — 상태값은 "지워졌다" 까지만 말하고 누가·언제는 여기서 읽는다.
        + (deleted ? metaRow(t('trace.session.deleted'),
            esc((s.deletedAt != null ? timeText(s.deletedAt) : '-') + ' / ' + (s.deletedBy || '-'))) : '')
        + '</div></div>';
}

function workflowsHtml(workflows, vocIds, highlight, detailBack) {
    let html = `<div class="voc-detail-section"><h2>${t('trace.session.workflowHistory')}
        <span class="status-badge status-badge--neutral">${t('trace.session.workflowCount', countText(workflows.length))}</span></h2>`;
    if (workflows.length === 0) {
        return html + `<div class="voc-detail-text voc-detail-text--empty">${t('trace.session.noWorkflows')}</div></div>`;
    }
    const rows = workflows.map(w => {
        const href = esc(workflowHref(w.workflowId, detailBack));
        const question = TraceQuestion.line(w.inputQuestion);
        const cell = text => `<td class="row-link-cell"><a class="row-link" href="${href}">${esc(text)}</a></td>`;
        return `<tr class="hl-row${w.workflowId === highlight ? ' highlighted' : ''}">`
            + cell(w.workflowStart != null ? timeText(w.workflowStart) : '-')
            + cell(w.workflowEnd != null ? timeText(w.workflowEnd) : '-')
            + cell(durationText(w.workflowStart, w.workflowEnd) || '-')
            + `<td class="row-link-cell"><a class="row-link" href="${href}"${question != null ? ` title="${esc(question)}"` : ''}>${esc(question || '')}</a></td>`
            + cell(w.workflowType || '-')
            + `<td class="row-link-cell"><a class="row-link" href="${href}">${workflowStatusBadge(w)}</a></td>`
            + `<td class="row-link-cell"><a class="row-link trace-signals" href="${href}">${signalsCell(w, vocIds)}</a></td>`
            + cell(w.userId || '-')
            + '</tr>';
    }).join('');
    return html + `<div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table"><thead><tr>
        <th>${t('trace.col.started')}</th><th>${t('trace.col.ended')}</th><th>${t('trace.col.elapsed')}</th>
        <th>${t('trace.col.question')}</th><th>${t('trace.col.type')}</th><th>${t('trace.col.status')}</th>
        <th>${t('trace.col.signals')}</th><th>${t('trace.col.user')}</th>
    </tr></thead><tbody>${rows}</tbody></table></div></div></div>`;
}

// 말풍선 — 대화 기록이 있을 때만 선다(보조).
function messagesHtml(messages) {
    if (!messages.length) return '';
    return `<div class="voc-detail-section"><h2>${t('trace.session.messages')}
        <span class="status-badge status-badge--neutral">${t('trace.session.messageCount', countText(messages.length))}</span></h2>
        <div class="history-message-list">${messages.map(m => `<div class="history-message-item history-message--${esc(m.role)}">
            <div class="history-message-meta">
                <span class="history-message-role">${esc(m.role)}</span>
                <span class="history-message-time">${esc(m.createdAt != null ? timeText(m.createdAt) : '')}</span>
                ${m.retracted ? `<span class="status-badge status-badge--neutral" title="${esc(m.retractedAt)}">${t('trace.session.retracted')}</span>` : ''}
            </div>
            <pre class="history-message-text">${esc(m.message || '')}</pre>
        </div>`).join('')}</div></div>`;
}

export const TraceSession = {
    /** 화면이 설 때마다 주소의 session·highlight·back 을 읽고 다시 읽는다. */
    async open() {
        const token = ++loadToken;
        const root = document.getElementById(ROOT);
        const sessionId = sessionIdOf(frameLocation.pathname);
        const params = new URLSearchParams(frameLocation.search);
        const highlight = params.get('highlight');
        const backHref = backOrDefault(params.get('back'), 'session');
        // 여기서 연 발화 상세의 "목록으로" 는 이 화면으로 — 이 화면의 "목록으로" 도 함께 싣는다.
        const detailBack = sessionDetailBack(sessionId, highlight, backHref);
        Loading.into(root);
        const detail = guard(() => TraceAPI.sessionDetail(sessionId), I18n.t('common.loadFailed'));
        // 대화 기록을 못 읽으면(chat 이 꺼진 배포의 거절 포함) 그 자리만 빈다. 신고가 달린 발화는 상세가 싣는다 — 못 읽으면 빠져 배지만 안 선다.
        const messages = TraceAPI.sessionMessages(sessionId).then(list => list.map(sessionMessage), () => []);
        const got = await detail;
        const voc = new Set(got ? got.vocWorkflowIds : []);
        const said = await messages;
        if (token !== loadToken) return;
        if (!got || !got.session) {
            root.innerHTML = headerHtml(backHref);
            return;
        }
        root.innerHTML = headerHtml(backHref) + infoHtml(got.session)
            + workflowsHtml(got.workflows || [], voc, highlight, detailBack) + messagesHtml(said);
    }
};
