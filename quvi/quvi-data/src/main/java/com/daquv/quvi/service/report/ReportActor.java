package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.Report;

/**
 * 보고서를 부르는 사람과 그 사람의 소유 축 폭 — 소유자 폭은 자기 것만, 운영자 폭은 선 범위의 전 소유자 것까지.
 * 운영자 폭은 요청이 실어 온 값이 아니라 저장된 신원({@code AuthContext.hasUniverseAdminAccess()})에서 읽어 만든다.
 *
 * <p>{@code universeId} 는 게이트를 이미 지난 뒤 소유자 자리에 앉을 때만 채운다 — 그 보고서의 Universe 로 서므로, 소유자가 그 뒤
 * 다른 Universe 로 옮겨졌거나 계정이 없어졌어도 운영자가 연 보고서가 갱신·저장에서 사라지지 않는다. null 이면 {@code userId} 가
 * 지금 선 Universe 로 푼다.
 */
public record ReportActor(String userId, boolean operator, Long universeId) {

    public ReportActor(String userId, boolean operator) {
        this(userId, operator, null);
    }

    /** 게이트를 지난 보고서의 소유자 자리 — 소유자의 지금 Universe 가 아니라 보고서의 Universe 로 선다. */
    public static ReportActor ownerOf(Report report) {
        return new ReportActor(report.getUserId(), false, report.getUniverseId());
    }

    public static ReportActor owner(String userId) {
        return new ReportActor(userId, false);
    }

    public static ReportActor operator(String userId) {
        return new ReportActor(userId, true);
    }
}
