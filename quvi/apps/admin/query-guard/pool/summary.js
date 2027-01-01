// 상태 filter 의 건수 · 게이트 경고 · 실측 담당자 — 종전 "개요" 탭의 KPI 카드가 있던 자리.
import { fetchJson, escapeHtml, fmtDateTime } from '../core/query-guard-helpers.js';
import { resolveDbConnectionId } from '../core/query-guard-connection.js';
import { setSafetyTtlDays } from './pool-state.js';
import { infoTip } from '../../shared/ops-common.js';

/** 상태 filter 옆 건수. 값이 없으면 기다림(–) — 0 과 결측을 구분하고, 비우면 칩이 줄어 뒤의 칩이 옮겨 간다. */
function renderStateCounts(s) {
    const pairs = [
        ['count-safe', s.safeCount],
        ['count-candidate', s.candidateCount],
        ['count-blocked', s.blockedPendingCount]
    ];
    pairs.forEach(function (p) {
        const el = document.getElementById(p[0]);
        if (!el) return;
        el.textContent = p[1] == null ? '–' : Number(p[1]).toLocaleString();
    });
}

/**
 * 손봐야 할 것만 한 줄씩.
 *
 * <p>통과 후 실측이 안 붙은 건은 <b>총량이 아니라 1시간을 넘긴 건수</b>로만 경고한다 — 통과와 실행
 * 사이의 짧은 창은 정상 트래픽에서도 늘 열려 있어서, 총량으로 경고하면 항상 켜져 있고 곧 무시하게
 * 된다. 1시간을 넘겼다면 그 사이의 배선이 끊긴 것이다(요청 중단·프로세스 종료).</p>
 */
function renderGateWarnings(s) {
    const items = [];
    // 재동기 실패는 다른 경고와 성격이 다르다 — pool 은 맞는데 판정측이 그걸 못 받은 상태라,
    // 화면의 모든 건수가 정상으로 보이면서 실제 판정만 옛 집합으로 돌아간다. 그래서 맨 위다.
    if (s.poolResyncFailed) {
        items.push((s.poolResyncFailedSince
                ? I18n.t('query_guard.pool.warn.resyncSince', fmtDateTime(s.poolResyncFailedSince))
                : I18n.t('query_guard.pool.warn.resync'))
            + (s.poolResyncError ? ' ' + I18n.t('query_guard.pool.warn.reason', s.poolResyncError) : ''));
    }
    // 담당자가 없으면 밤마다 아무것도 재지 않는다 — 건수는 정상으로 보이면서 재검증만 멈춘 상태라,
    // 재동기 실패 다음으로 먼저 말해야 한다. 화면에 고르는 칸은 없다: 담당자는 Safe Pool 을 차단
    // 시작 최소 건수 위로 올린 사람이라, 다시 넘긴 사람이 그 자리에 선다.
    // 최소 건수 아래에서는 담당자가 없는 것이 처음부터의 모양이라 경고하지 않는다 — 늘 켜진 경고는 곧
    // 무시된다. 그 사실은 Schedule 탭의 담당자 자리가 회색 한 줄로 말한다(renderOperator).
    if (s.measurementHaltReason && s.mature) {
        items.push({ text: I18n.t('query_guard.pool.warn.halted', s.measurementHaltReason),
                     tip: I18n.t('query_guard.pool.warn.haltedTip') });
    }
    // 한 줄 요약만 눈에 두고, 야간 사이클이 하는 일은 i 로 접는다 — 몰라도 틀리거나 되돌릴 수 없는 일이 없다.
    // 검증된 적 없는 것을 유효기간이 지난 것과 합쳐 말하지 않는다 — 방금 등록한 SQL 까지 기간이 지난 것으로 읽히고, 목록의 "검증 없음" 과 어긋난다.
    if (s.safeNeverVerifiedCount > 0) {
        items.push({ text: I18n.t('query_guard.pool.warn.neverVerified', s.safeNeverVerifiedCount),
                     tip: I18n.t('query_guard.pool.warn.neverVerifiedTip') });
    }
    // 두 수를 나눠 주지 않는 이전 quvi-data 에서는 합계로 말한다 — 경고가 말없이 사라지지 않게.
    const expired = s.safeExpiredCount ?? s.safeStaleCount;
    if (expired > 0) {
        items.push({ text: I18n.t('query_guard.pool.warn.stale', expired, s.safetyTtlDays),
                     tip: I18n.t('query_guard.pool.warn.staleTip') });
    }
    if (s.pendingStale1hCount > 0) {
        items.push(I18n.t('query_guard.pool.warn.pendingStale', s.pendingStale1hCount));
    }
    showWarnings(items);
}

function showWarnings(items) {
    const box = document.getElementById('query-guard-gate-warnings');
    const text = document.getElementById('query-guard-gate-warnings-text');
    if (!box || !text) return;
    text.innerHTML = items.map(function (t) {
        return typeof t === 'string' ? '<p>' + escapeHtml(t) + '</p>'
            : '<p>' + escapeHtml(t.text) + infoTip(t.tip) + '</p>';
    }).join('');
    box.hidden = items.length === 0;
}

/** 담당자는 조작 대상이 아니라 사실이다 — 읽기만 한다. */
function renderOperator(s) {
    const box = document.getElementById('query-guard-measurement-operator');
    if (!box) return;
    let line = '';
    if (!s.measurementHaltReason) {
        line = s.measurementOperatorUserId
            ? I18n.t('query_guard.pool.warn.operator', s.measurementOperatorUserId) : '';
    } else if (!s.mature) {
        line = I18n.t('query_guard.pool.warn.operatorPending');
    }
    // 최소 건수 위에서 멈췄으면 화면 바닥 경고가 말한다 — 여기 옛 담당자 이름을 두면 실측이 도는 것처럼 읽힌다.
    box.hidden = !line;
    box.textContent = line;
}

/** 건수·경고는 목록과 독립이라 실패해도 목록 로드를 막지 않는다. */
export async function loadPoolSummary() {
    const connId = await resolveDbConnectionId();
    if (connId == null) return;
    let summary;
    try {
        summary = await fetchJson('/api/query-guard/pool/summary?dbConnectionId=' + connId);
    } catch (e) {
        console.warn('[Query Guard] pool summary lookup failed — counts cleared, failure shown:', e);
        // 탭 전환·새로고침·조작 뒤마다 다시 부르므로, 지난 성공의 건수·경고를 남기면 지금 값처럼 읽힌다 —
        // 비우고 조회 실패를 경고 자리에 한 줄로 띄운다.
        renderStateCounts({});
        renderOperator({});
        showWarnings([I18n.t('query_guard.pool.warn.summaryFailed')
            + (e && e.message ? ' ' + I18n.t('query_guard.pool.warn.reason', e.message) : '')]);
        return;
    }
    // 검증 유효기간은 서버 소유 — 목록의 "▲ N일 초과" 표기가 같은 값을 쓰도록 먼저 반영.
    if (summary.safetyTtlDays != null) setSafetyTtlDays(summary.safetyTtlDays);
    renderStateCounts(summary);
    renderGateWarnings(summary);
    renderOperator(summary);
}
