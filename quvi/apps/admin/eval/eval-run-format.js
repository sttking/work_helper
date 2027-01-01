/**
 * Eval Runs 목록과 Run 페이지가 같이 쓰는 run 표시 — 걸린 시간·version·상태. web_quvi eval/eval/eval-run-format.js 의 사본.
 */
import '../shared/server-time.js';

const STATUS_CLASS = { COMPLETED: 'success', RUNNING: 'info', CANCELLED: 'warning', ERROR: 'error' };
const STATUS_KEY = { COMPLETED: 'completed', RUNNING: 'running', CANCELLED: 'stopped', ERROR: 'error' };

function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }

/** `tenths` 는 Run 페이지 띠처럼 행의 '답' 시간(소수 한 자리)과 나란히 서는 자리용이다 — 1분 미만만 소수로 적는다. */
export function duration(from, to, tenths) {
    if (!from || !to) return '';
    const ms = globalThis.QuviServerTime.instantOf(to) - globalThis.QuviServerTime.instantOf(from);
    if (!(ms >= 0)) return '';
    if (tenths && ms < 59500) return (ms / 1000).toFixed(1) + 's';
    const s = Math.round(ms / 1000);
    return s >= 60 ? Math.floor(s / 60) + 'm ' + (s % 60) + 's' : s + 's';
}

/** 시간 옆에 무엇을 잰 것인지 적는 이름표 — '전체'(Eval Run 을 시작해서 끝낼 때까지) · '답'(Eval Case 의 답을 만드는 데 걸린 시간). */
export function timeLabel(kind, tip) {
    return '<span class="eval__time-label"' + (tip ? ' data-tooltip="' + esc(tip) + '"' : '') + '>'
        + esc(t('eval_run.time.label.' + kind)) + '</span>';
}

/** main 은 commit 마다 version 이 갈려 이름으로는 시점을 모른다 — v 번호를 붙인다. 지워진 version 의 run 은 id 로 남긴다. */
export function versionPill(r) {
    if (!r.branchName) {
        return r.versionId ? '<span class="pill pill--neutral">' + esc(t('eval_result.history.branch.deleted', r.versionId)) + '</span>' : '—';
    }
    if (r.branchName === 'main') {
        return '<span class="pill pill--neutral">main</span>' + (r.versionNumber != null ? ' <span class="eval__muted">v' + r.versionNumber + '</span>' : '');
    }
    return '<span class="pill pill--blue" title="' + esc(r.branchName) + '">' + esc(r.branchName) + '</span>';
}

/** versionPill 의 글자 그대로 — 문장 안에 Version 을 적는 자리. `r` 은 run 요약(branchName·versionNumber)이나 Version 행(branchName·version). */
export function versionLabel(r) {
    const number = r.versionNumber != null ? r.versionNumber : r.version;
    if (!r.branchName) return t('eval_result.history.branch.deleted', r.versionId);
    if (r.branchName === 'main') return number != null ? 'main v' + number : 'main';
    return r.branchName;
}

export function statusBadge(status) {
    const key = STATUS_KEY[status];
    return '<span class="status-badge status-badge--' + (STATUS_CLASS[status] || 'neutral') + '">'
        + esc(key ? t('eval_result.history.status.' + key) : (status || '')) + '</span>';
}
