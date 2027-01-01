// safe/candidate/blocked 는 API 의 state 와 열 구성만 다르고 목록·페이지·상세가 같다.
// 그래서 화면 3벌이 아니라 이 한 벌 + 공용 렌더러로 처리한다. 상태는 조건 줄의 filter 다(탭이 아니다).
// 열의 `sort` 는 서버의 정렬 열 이름이다 — core/query-guard-address.js SORTS 의 그 상태 열과 같아야 한다.
import { escapeHtml, fmtDateTime } from '../core/query-guard-helpers.js';
import { idCell, sqlOpenCell, execCell, verifiedCell, addedViaBadge } from './cell-format.js';
import { blockCauseBadge, scoreVsThreshold } from './verdict-badges.js';

const ID = { label: 'ID', sort: 'id' };
const LAST_EXEC = { key: 'query_guard.pool.col.lastExec', titleKey: 'query_guard.pool.col.lastExecTitle' };

export const POOL_DESCRIPTORS = {
    safe: {
        key: 'safe',
        state: 'SAFE',
        empty: 'query_guard.pool.safe.empty',
        hint: 'query_guard.pool.safe.panelTitle',
        cols: [ID, { label: 'SQL' }, LAST_EXEC,
               { key: 'query_guard.pool.col.lastVerified' }, { key: 'query_guard.common.source' }],
        row: function (r) {
            return idCell(r.id)
                + sqlOpenCell(r)
                + '<td>' + execCell(r) + '</td>'
                + '<td>' + verifiedCell(r.lastVerifiedAt, r.verifiedStale) + '</td>'
                + '<td>' + addedViaBadge(r.addedVia) + '</td>';
        }
    },
    candidate: {
        key: 'candidate',
        state: 'CANDIDATE',
        empty: 'query_guard.pool.candidate.empty',
        hint: 'query_guard.pool.candidate.panelTitle',
        cols: [ID, { label: 'SQL' }, LAST_EXEC,
               { key: 'query_guard.pool.col.candidateSince', sort: 'changed', sortDefault: 'desc' },
               { key: 'query_guard.common.created', sort: 'created', sortDefault: 'desc' }],
        row: function (r) {
            // stateChangedAt = 후보로 들어온 시각.
            return idCell(r.id)
                + sqlOpenCell(r)
                + '<td>' + execCell(r) + '</td>'
                + '<td>' + escapeHtml(fmtDateTime(r.stateChangedAt)) + '</td>'
                + '<td>' + escapeHtml(fmtDateTime(r.createdAt)) + '</td>';
        }
    },
    blocked: {
        key: 'blocked',
        state: 'BLOCKED',
        empty: 'query_guard.pool.blocked.empty',
        hint: 'query_guard.pool.blocked.panelTitle',
        cols: [ID, { label: 'SQL' },
               { key: 'query_guard.pool.col.lastExec', titleKey: 'query_guard.pool.col.lastExecBlockedTitle' },
               { key: 'query_guard.pool.col.blockReason' }, { key: 'query_guard.common.verdict' },
               { key: 'query_guard.pool.col.blocks' }, { key: 'query_guard.pool.col.blockedAt', sort: 'changed', sortDefault: 'desc' }],
        row: function (r) {
            // 처리 여부 열은 따로 두지 않는다 — 상태가 곧 처리 여부이고(BLOCKED 면 미해소), 해소하면
            // 상태 자체가 CANDIDATE 로 바뀌어 이 목록에서 빠진다.
            //
            // 실측 열이 여기 있는 이유: BLOCKED 는 timeout 실측이 붙은 행만 느린 증거로 판정측에 실린다.
            // 즉 이 칸이 "—" 냐 "timeout" 이냐가 그 행이 모델에 쓰이는지를 가르는데, 그게 안 보이면
            // 운영자는 Requeue·1회 실측 중 무엇을 해야 하는지 화면에서 알 수 없다.
            return idCell(r.id)
                + sqlOpenCell(r)
                + '<td>' + execCell(r) + '</td>'
                + '<td>' + blockCauseBadge(r.stateReason) + '</td>'
                + '<td>' + scoreVsThreshold(r.topScore, r.appliedThreshold) + '</td>'
                + '<td>' + (r.blockCount != null ? r.blockCount : '—') + '</td>'
                + '<td>' + escapeHtml(fmtDateTime(r.stateChangedAt)) + '</td>';
        }
    },
};

/** 상세의 제목·조작은 목록이 아니라 그 SQL 의 지금 상태가 정한다(판정 로그·이웃에서 열어도 같다). */
export function descriptorOfState(state) {
    return POOL_DESCRIPTORS[String(state || '').toLowerCase()] || null;
}
