// 표·상세의 셀 렌더러. 값 하나를 배지·코드·시각 문자열로 바꾼다. 링크 셀은 주소를 읽는다 —
// 주소를 읽지 않는 판정·상태 배지는 verdict-badges.js 에 있다.
import { escapeHtml, fmtDateTime } from '../core/query-guard-helpers.js';
import { href } from '../core/query-guard-nav.js';
import { getSafetyTtlDays } from './pool-state.js';
import { verdictPill } from './verdict-badges.js';
import { Screens } from '../../core/screens.js';

/** 고르기 칸 — 체크박스라 키보드로 닿는다. 고르기와 상세 열기는 칸이 다르다(상세는 ID·SQL 의 링크). */
export function pickCell(id, checked) {
    return '<td class="admin-table__pick"><input type="checkbox" data-pick="' + id + '"'
        + (checked ? ' checked' : '') + ' aria-label="' + escapeHtml(I18n.t('query_guard.pool.cell.pick', id)) + '"></td>';
}

/** 한 SQL 의 page(?sql=<id>)로 가는 링크. 새 탭·공유가 같은 page 를 연다 — 화면 안 클릭은 entry 가 받는다. */
export function sqlLink(id, inner, cls) {
    return '<a class="' + (cls || 'query-guard__id-link') + '" href="' + escapeHtml(href({ sql: id })) + '" data-sql-link="' + id + '"'
        + ' title="' + escapeHtml(I18n.t('query_guard.pool.cell.viewDetail')) + '">' + inner + '</a>';
}

/** 판정을 부른 발화의 Trace. 화면의 Similarity Probe 판정처럼 발화가 없으면 "—". */
export function workflowLink(workflowId) {
    if (!workflowId) return '<code class="query-guard__muted">—</code>';
    const to = '/admin/trace/workflows/' + encodeURIComponent(workflowId);
    // 앱에 Trace 화면이 없으면 링크를 걸지 않는다 — 모르는 주소는 말없이 첫 화면으로 가 버린다(core/screens.js).
    if (!Screens.has(to)) return '<code>' + escapeHtml(workflowId) + '</code>';
    return '<a class="query-guard__id-link" href="' + to + '"><code>'
        + escapeHtml(workflowId) + '</code></a>';
}

/**
 * 상세 열기 칸 — <b>ID 와 SQL</b> 두 칸이 맡는다.
 * SQL 을 넣은 이유: 목록에서 상세를 열려는 순간은 대개 "이 쿼리 뭐지"라 손이 SQL 로 간다.
 */
export function idCell(id) {
    return '<td>' + sqlLink(id, String(id)) + '</td>';
}

export function sqlOpenCell(r) {
    return '<td class="cell-wrap">' + sqlLink(r.id, sqlCell(r.sqlText), 'query-guard__sql-link') + '</td>';
}

const SQL_PREVIEW_LEN = 90;

export function sqlCell(sql) {
    if (!sql) return '<span class="query-guard__muted">' + escapeHtml(I18n.t('query_guard.pool.cell.noSql')) + '</span>';
    const oneLine = String(sql).replace(/\s+/g, ' ').trim();
    const cut = oneLine.length > SQL_PREVIEW_LEN ? oneLine.slice(0, SQL_PREVIEW_LEN) + '...' : oneLine;
    return '<code class="query-guard__sql-inline" title="' + escapeHtml(oneLine) + '">' + escapeHtml(cut) + '</code>';
}

export function ms(v) {
    return v == null ? '<span class="query-guard__muted">—</span>' : Number(v).toLocaleString() + 'ms';
}

/** 실측 출처 — 무엇이 이 값을 만들었나. 같은 칸에 세 출처가 섞이므로 tooltip 에서 갈라 준다. */
const EXEC_SOURCE_LABEL = {
    NIGHTLY: I18n.t('query_guard.pool.exec.sourceNightly'),
    LIVE: I18n.t('query_guard.pool.exec.sourceLive'),
    TRIAL: I18n.t('query_guard.pool.exec.sourceTrial'),
};

/**
 * 최근 실측 한 칸 — <b>출처 무관</b> 최신 관측이다(야간·라이브·운영자 1회 실측 중 가장 최근).
 *
 * <p>timeout 을 소요시간으로 적지 않는다: 그 수는 "얼마나 걸리는지"가 아니라 "캡 안에 못 끝났다"이고,
 * 특히 BLOCKED 행에서는 이 표시가 곧 <b>"이 행이 느린 증거로 판정측에 실린다"</b>라 숫자보다 그 사실이
 * 먼저 읽혀야 한다(실측 없는 BLOCKED 는 어디에도 안 실린다 — 그래서 "—" 와 "timeout" 의 차이가 크다).</p>
 */
export function execCell(r) {
    const timedOut = !!r.lastExecutionTimedOut;
    const value = r.lastExecutionTimeMs;
    // 실측이 없어도 운영자가 내린 행은 느린 증거로 실린다 — 여기서 "—" 로 보이면 화면이 "아무 데도
    // 안 쓰임"이라고 거짓말한다. 다만 실측과 같은 칸에 같은 모양으로 두지도 않는다(근거의 종류가 다르다).
    if (!timedOut && value == null) {
        return r.slowEvidenceDeclared
            ? '<span class="query-guard__danger" title="' + escapeHtml(I18n.t('query_guard.pool.exec.declaredTitle')) + '">'
              + escapeHtml(I18n.t('query_guard.pool.exec.declared')) + '</span>'
            : '<span class="query-guard__muted">—</span>';
    }
    const title = escapeHtml(execTitle(r, timedOut));
    return timedOut
        ? '<span class="query-guard__danger" title="' + title + '">timeout</span>'
        : '<span title="' + title + '">' + Number(value).toLocaleString() + 'ms</span>';
}

function execTitle(r, timedOut) {
    const parts = [EXEC_SOURCE_LABEL[r.lastExecutionSource] || String(r.lastExecutionSource || I18n.t('query_guard.pool.exec.unknownSource'))];
    if (r.lastExecutionAt) parts.push(fmtDateTime(r.lastExecutionAt));
    if (timedOut) {
        parts.push(r.lastExecutionTimeMs != null
            ? I18n.t('query_guard.pool.exec.recordedElapsed', Number(r.lastExecutionTimeMs).toLocaleString())
            : I18n.t('query_guard.pool.exec.capReached'));
        parts.push(I18n.t('query_guard.pool.exec.slowEvidence'));
    }
    return parts.join(' · ');
}

export function addedViaBadge(v) {
    if (v === 'HUMAN_INJECTION') return verdictPill('blue', 'HUMAN', I18n.t('query_guard.pool.addedVia.human'));
    if (v === 'NIGHT_PROMOTION') return verdictPill('neutral', 'NIGHT', I18n.t('query_guard.pool.addedVia.night'));
    return '<span class="query-guard__muted">' + escapeHtml(v || '—') + '</span>';
}

/**
 * ⛔ 만료 판정을 여기서 다시 계산하지 말 것. 서버가 주는 시각은 타임존이 없는 서버 wall-clock 이라
 * `Date.now() - new Date(at)` 는 운영자 PC 타임존만큼 어긋나고, 같은 화면의 "N건 시효 초과" 배너는
 * 서버 집계라 경계에서 둘이 다른 말을 한다. 판정은 서버의 `verifiedStale` 하나만 믿는다 —
 * 시각 문자열은 사람이 읽을 표시에만 쓴다.
 */
export function verifiedCell(at, stale) {
    if (!at) return verdictPill('amber', '▲ ' + I18n.t('query_guard.pool.verified.never'), I18n.t('query_guard.pool.verified.neverTitle'));
    const text = escapeHtml(fmtDateTime(at));
    return stale
        ? '<span class="pill pill--amber pill--rounded" title="' + escapeHtml(I18n.t('query_guard.pool.verified.stale', getSafetyTtlDays())) + '">▲ ' + text + '</span>'
        : text;
}
