// 판정·상태 배지와 판정 근거 표시. 값 하나를 pill·문장으로 바꾸기만 한다 — 주소·DOM·서버 상태를 읽지 않는다.
// 링크를 만드는 셀(sqlLink·idCell …)은 주소(query-guard-nav.js)를 읽으므로 cell-format.js 에 남는다.
import { escapeHtml } from '../core/query-guard-helpers.js';

/**
 * 판정 배지. <b>BLOCK 만 비교하면 안 된다</b> — BLOCK_INFRA(인프라 장애 fail-closed 차단)가
 * else 로 새서 초록 PASS 로 보이면, 게이트가 고장나 질의를 막고 있는데 화면은 "통과"라고 말한다.
 * PASS_IMMATURE/PASS_NO_BASELINE 도 "통과했지만 판정 근거는 없었다"라 그냥 PASS 와 구분한다.
 */
export function verdictBadge(v) {
    if (v === 'BLOCK') return verdictPill('red', v, I18n.t('query_guard.pool.verdict.block'));
    if (v === 'BLOCK_INFRA') return verdictPill('red', v, I18n.t('query_guard.pool.verdict.blockInfra'));
    if (v === 'RULE_BLOCK') return verdictPill('purple', v, I18n.t('query_guard.pool.verdict.ruleBlock'));
    if (v === 'PASS_IMMATURE') return verdictPill('amber', v, I18n.t('query_guard.pool.verdict.passImmature'));
    if (v === 'PASS_NO_BASELINE') return verdictPill('amber', v, I18n.t('query_guard.pool.verdict.passNoBaseline'));
    if (v === 'PASS') return verdictPill('green', v, I18n.t('query_guard.pool.verdict.pass'));
    return '<span class="pill pill--neutral pill--rounded">' + escapeHtml(v || '—') + '</span>';
}

export function verdictPill(color, v, desc) {
    return '<span class="pill pill--' + color + ' pill--rounded" title="' + escapeHtml(desc) + '">'
        + escapeHtml(v) + '</span>';
}

/**
 * 왜 막혔나 — 마지막 상태 전이의 사유(QueryGuardStateChangeReason)다. 저장된 라벨 컬럼이 아니라
 * 전이 이력에서 파생한 값이므로, 값 domain 은 서버 enum 과 일치해야 한다.
 */
export function blockCauseBadge(c) {
    if (c === 'GATE_BLOCK') return verdictPill('amber', c, I18n.t('query_guard.pool.cause.gateBlock'));
    if (c === 'NIGHT_TIMEOUT') return verdictPill('red', c, I18n.t('query_guard.pool.cause.nightTimeout'));
    if (c === 'NIGHT_DEMOTION') return verdictPill('red', c, I18n.t('query_guard.pool.cause.nightDemotion'));
    if (c === 'HUMAN_DECLARE_SLOW') return verdictPill('blue', c, I18n.t('query_guard.pool.cause.humanDeclareSlow'));
    // 재실측 요청은 행을 CANDIDATE 로 옮기므로 BLOCKED 목록엔 보통 없지만, 사유 domain 은 서버 enum 전체를 덮는다.
    if (c === 'HUMAN_REQUEUE') return verdictPill('neutral', c, I18n.t('query_guard.pool.cause.humanRequeue'));
    if (c === 'GATE_RULE_REFUSE' || c === 'NIGHT_RULE_REJECT') return verdictPill('purple', c, I18n.t('query_guard.pool.cause.ruleRefuse'));
    return '<span class="query-guard__muted">' + escapeHtml(c || '—') + '</span>';
}

/**
 * 최고 점수와 그 판정 때 기록된 차단 임계 — 판정 근거가 아니다. 판정은 Verdict 가 정하고 임계는 PASS·BLOCK 을
 * 바꾸지 않으므로, BLOCK 행이 `≥` 로, PASS 행이 `&lt;` 로 보일 수 있다.
 *
 * <p>부등호는 <b>고정값이 아니라 실제 비교에서 파생</b>한다 — 늘 `&lt;` 를 찍으면 어느 행이든 같은 문장이 된다.
 * 표시용 반올림이 아니라 원본 값으로 비교한다.</p>
 */
export function scoreVsThreshold(score, threshold) {
    if (score == null) return '<span class="query-guard__muted">—</span>';
    if (threshold == null) {
        return '<code>' + Number(score).toFixed(4) + '</code> <span class="query-guard__muted">vs ?</span>';
    }
    const s = Number(score), t = Number(threshold);
    const op = s < t ? '&lt;' : '≥';
    return '<code>' + s.toFixed(4) + '</code> <span class="query-guard__muted">' + op + ' ' + t.toFixed(2) + '</span>';
}

/**
 * 실행 이력 한 건의 시간 초과 여부. {@code label} 은 지금 임계로 다시 계산한 값이고 판정측도 이것을 쓴다 —
 * {@code timedOut} 은 그때 기록된 사실일 뿐이다. ⛔ 기록이 라벨을 이기게 하지 말 것: 임계를 올려 normal 이 된
 * 실행은 판정측에 빠른 쪽으로 실리는데(BLOCKED 면 pool 에서 빠진다), 화면이 timeout 으로 세우면 판정과 반대를 말한다.
 */
export function executionLabelBadge(label, timedOut) {
    if (label === 'timeout') return '<span class="pill pill--red pill--rounded">timeout</span>';
    const normal = '<span class="pill pill--green pill--rounded">normal</span>';
    if (timedOut !== true) return normal;
    return normal + ' <span class="query-guard__muted" title="'
        + escapeHtml(I18n.t('query_guard.pool.detail.timeoutRaisedTitle')) + '">'
        + escapeHtml(I18n.t('query_guard.pool.detail.timeoutRecorded')) + '</span>';
}

export function stateBadge(st) {
    if (st === 'SAFE') return '<span class="pill pill--green pill--rounded">SAFE</span>';
    if (st === 'CANDIDATE') return '<span class="pill pill--blue pill--rounded">CANDIDATE</span>';
    if (st === 'BLOCKED') return '<span class="pill pill--red pill--rounded">BLOCKED</span>';
    // 대기는 "아직 어느 풀도 아님" — 중립 톤으로 둔다. 초록(안전)도 빨강(차단)도 거짓이 된다.
    if (st === 'PENDING') return verdictPill('amber', 'PENDING', I18n.t('query_guard.pool.state.pendingTitle'));
    if (st === 'REFUSED') return verdictPill('purple', 'REFUSED', I18n.t('query_guard.pool.state.refusedTitle'));
    return '<span class="pill pill--neutral pill--rounded">' + escapeHtml(st || '—') + '</span>';
}
