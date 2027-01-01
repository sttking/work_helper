/**
 * Query Guard shared — Schedule step metrics(JSON) → 칩 렌더. Schedule 탭의 단계 상세 창이 쓴다.
 *
 * 각 분기는 quvi `QueryGuardScheduleService` 의 해당 step 메서드가 직렬화하는 모양과 1:1 이다.
 * 서버가 모양을 바꾸면 여기도 같이 바꿔야 한다 — 모르는 키는 조용히 빠지므로 화면이
 * 비어 보일 뿐 오류가 나지 않는다(그래서 눈치채기 어렵다).
 */
import { escapeHtml } from '../core/query-guard-helpers.js';
import { connectionName } from '../core/query-guard-connection.js';

function chip(label, value, kind) {
    const cls = kind === 'err' ? 'pill pill--red'
            : kind === 'warn' ? 'pill pill--amber'
            : kind === 'ok' ? 'pill pill--green'
            : 'pill pill--neutral';
    return '<span class="' + cls + '">' + escapeHtml(label) + ' ' + escapeHtml(String(value)) + '</span>';
}

/**
 * 실측 건수와 실측 없이 넘긴 건수(오류·예외·관문 제외). 건수 칩의 0 이 "다 재고 바뀐 것이 없다"인지
 * "하나도 못 쟀다"인지는 이 둘로만 갈린다. 두 키가 없는 옛 행은 그리지 않는다.
 */
function pushMeasurementChips(chips, m) {
    if (m.measured != null) chips.push(chip(I18n.t('query_guard.metrics.measured'), m.measured, ''));
    if (m.skipped) chips.push(chip(I18n.t('query_guard.metrics.skipped'), m.skipped, 'warn'));
}

function errChip(msg) {
    return '<span class="pill pill--red">' + escapeHtml(I18n.t('query_guard.metrics.err', String(msg))) + '</span>';
}

/** step 별 metricsJson → 행 배열. 연결별 list 라 그대로 편다. */
function toRows(parsed) {
    return Array.isArray(parsed) ? parsed : [parsed];
}

export function renderStepMetricsChips(stepName, metricsJson) {
    if (!metricsJson) return '';
    let rows;
    try {
        rows = toRows(JSON.parse(metricsJson));
    } catch (e) {
        return '<span class="query-guard__muted">' + escapeHtml(I18n.t('query_guard.metrics.parseFailed')) + '</span>';
    }
    if (!rows.length) return '';

    return rows.map(function (m) {
        if (!m || typeof m !== 'object') return '';
        // 이 줄이 어느 DB 의 결과인지는 여기서만 말한다 — 내부 id 로는 운영자가 대조할 대상이 없어
        // 카탈로그 라벨(접속 좌표 한 줄)을 쓰고, 읽을 수 없는 DB Source 는 그렇다고 부른다(connectionName).
        // id 는 로그와 대조할 때 필요하므로 title 로 남긴다.
        const connId = m.dbConnectionId;
        const label = connId != null ? connectionName(connId) : '';
        const chips = [];

        if (stepName === 'revalidate') {
            // 제외 0 이 정상(=재검증 통과). 제외가 나오면 데이터가 자라 안전이 깨진 것이라 주의 색.
            // 단 하나도 재지 못한 0 은 통과가 아니라 측정 없음이라 정상 색으로 칠하지 않는다.
            if (m.demoted != null) {
                const kind = m.demoted > 0 ? 'warn' : (m.measured === 0 ? '' : 'ok');
                chips.push(chip(I18n.t('query_guard.metrics.demoted'), m.demoted, kind));
            }
            pushMeasurementChips(chips, m);

        } else if (stepName === 'promote_candidate') {
            if (m.promoted != null) chips.push(chip(I18n.t('query_guard.metrics.promoted'), m.promoted, m.promoted > 0 ? 'ok' : ''));
            pushMeasurementChips(chips, m);

        } else if (stepName === 'tune_blocked') {
            // Phase 1 은 하네스만 있고 에이전트가 없어 0 이 정상이다.
            if (m.tuningAttempts != null) chips.push(chip(I18n.t('query_guard.metrics.tuningAttempts'), m.tuningAttempts, ''));

        } else if (stepName === 'resync_pool') {
            if (m.poolResynced) chips.push(chip(I18n.t('query_guard.metrics.pool'), I18n.t('query_guard.metrics.resynced'), 'ok'));

        } else if (stepName === 'purge') {
            // 연결별이 아닌 전역 1행. 실행 관측은 검증 유효기간 때문에 판정보다 컷오프가 길 수 있어
            // 보존 일수를 각각 같이 보여준다 — 숫자만 보면 왜 다른지 알 수 없다.
            if (m.verdictsDeleted != null) {
                chips.push(chip(I18n.t('query_guard.metrics.verdictsPurged'), I18n.t('query_guard.metrics.purgedValue', m.verdictsDeleted, m.verdictRetentionDays), ''));
            }
            if (m.executionsDeleted != null) {
                chips.push(chip(I18n.t('query_guard.metrics.executionsPurged'), I18n.t('query_guard.metrics.purgedValue', m.executionsDeleted, m.executionRetentionDays), ''));
            }
        }

        // 그 연결만 멈춘 사유(담당자 없음·실행 주체 전환 거부). 단계는 SUCCESS 로 끝나므로 이 칩이 없으면
        // 아무것도 안 돈 밤이 정상으로 보인다 — 건수 칩과 상관없이 경고색으로 항상 그린다.
        if (m.haltReason) chips.push(chip(I18n.t('query_guard.metrics.halted'), m.haltReason, 'warn'));
        // transport 가 측정 실행을 못 하는 DbSource(PROXY) — 건수 칩이 없는 행이라 이 칩이 그 DbSource 의 전부다.
        if (m.unsupportedReason) chips.push(chip(I18n.t('query_guard.metrics.unsupported'), m.unsupportedReason, 'warn'));
        if (m.error) chips.push(errChip(m.error));
        if (!chips.length) return '';

        return '<div class="query-guard__step-metric-row">'
                + (label
                    ? '<span class="query-guard__muted" title="dbConnectionId=' + escapeHtml(String(connId)) + '">'
                        + escapeHtml(label) + '</span> '
                    : '')
                + chips.join(' ')
                + '</div>';
    }).join('');
}
