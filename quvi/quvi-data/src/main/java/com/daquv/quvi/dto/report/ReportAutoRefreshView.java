package com.daquv.quvi.dto.report;

import java.util.List;

/**
 * 보고서 화면이 자동 갱신 설정을 한 번에 그리기 위해 받는 것 — 저장된 정책 + 그 위에 걸린 배포
 * 상한 + 고를 수 있는 감시 대상.
 *
 * <p><b>세 덩이가 한 응답에 있는 이유</b>: 정책만 주면 화면이 "10초로 정했는데 왜 5분마다 도나" 를
 * 설명하지 못하고, 후보를 따로 부르면 모달이 두 번의 왕복 뒤에야 완성된다.
 *
 * @param scheduleKind   {@code INTERVAL|DAILY|WEEKLY|MONTHLY|CRON} — 저장된 cron 을 되읽은 결과다.
 *                       프리셋 모양이 아니면 {@code CRON} 이고 그때만 {@link #cron} 이 화면에 나온다
 * @param blockedReason  켜져 있는데도 지금 안 도는 이유. null 이면 막힌 것이 없다
 */
public record ReportAutoRefreshView(
        Long reportId,
        String title,
        boolean enabled,
        String scheduleKind,
        Integer intervalMinutes,
        String time,
        String dayOfWeek,
        Integer dayOfMonth,
        String cron,
        int effectiveIntervalSec,
        int floorSec,
        List<String> watchTables,
        List<Candidate> candidates,
        String lastCheckedAt,
        String lastRefreshedAt,
        String suspendedReason,
        String allowedWindow,
        boolean withinWindow,
        String blockedReason) {

    /**
     * 고를 수 있는 감시 대상 하나.
     *
     * @param hasTimestamp false 면 행 수만 본다 — 제자리 수정(UPDATE)은 못 잡는다는 뜻이라 화면이
     *                     그 한계를 말해야 한다
     */
    public record Candidate(String table, String label, String note, boolean hasTimestamp) {}
}
