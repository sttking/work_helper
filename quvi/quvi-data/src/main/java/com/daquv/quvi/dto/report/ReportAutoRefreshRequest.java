package com.daquv.quvi.dto.report;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * 화면이 보내는 자동 갱신 설정. <b>cron 문자열이 아니라 사용자가 고른 것</b>을 보낸다 — 조립은
 * 서버가 한다(콘솔 슬래시와 같은 규칙을 쓰기 위해서다: {@code ReportRefreshSchedule}).
 *
 * <p>{@code scheduleKind} 가 어느 필드를 읽을지 정한다. {@code INTERVAL} 이면 {@link #intervalMinutes}
 * (null = 배포 하한), {@code DAILY/WEEKLY/MONTHLY} 면 {@link #time} 과 그 종류의 날짜 필드,
 * {@code CRON} 이면 {@link #cron}.
 */
@Getter
@Setter
@NoArgsConstructor
public class ReportAutoRefreshRequest {

    private boolean enabled;

    private String scheduleKind;

    private Integer intervalMinutes;

    /** {@code "HH:mm"}. */
    private String time;

    /** {@code MONDAY} … {@code SUNDAY}. */
    private String dayOfWeek;

    private Integer dayOfMonth;

    private String cron;

    /**
     * 감시할 테이블의 한정 이름. 비면 스케줄마다 무조건 갱신한다. <b>워터마크 식은 받지 않는다</b> —
     * 화면이 보낸 SQL 조각을 그대로 실행하면 이 창구가 임의 SQL 통로가 된다. 식은 서버가 후보
     * 목록에서 다시 찾아 붙인다.
     */
    private List<String> watchTables;

    /** 자동 정지를 푼다. 저장과 한 번에 받는 이유: 사유를 고친 사람이 곧바로 다시 켜기 때문이다. */
    private boolean resume;
}
