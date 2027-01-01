package com.daquv.quvi.dto.report;

import java.util.Locale;

/**
 * 자동 갱신 스케줄의 종류 — 요청({@link ReportAutoRefreshRequest#getScheduleKind})과 응답({@link ReportAutoRefreshView#scheduleKind()})이
 * 같은 값 집합을 쓴다. 허용 값은 이 enum 이 진다.
 */
public enum ScheduleKind {
    INTERVAL, DAILY, WEEKLY, MONTHLY, CRON;

    /** 대소문자·앞뒤 공백을 가리지 않고 읽는다. 값이 없으면 {@link #INTERVAL}, 모르는 값이면 null. */
    public static ScheduleKind of(String raw) {
        if (raw == null) {
            return INTERVAL;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (ScheduleKind kind : values()) {
            if (kind.name().equals(normalized)) {
                return kind;
            }
        }
        return null;
    }
}
