package com.daquv.quvi.util;

import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.Date;

/**
 * 날짜/시각 JVM scalar → 사람이 읽는 표시 문자열.
 *
 * <p>변환은 <b>벽시계 값을 그대로</b> 옮긴다 — 타임존 재해석을 하지 않는다. {@code Timestamp} 를
 * ObjectMapper 의 ISO 직렬화에 맡기면 KST 자정이 전날 15:00Z 로 나가 <b>날짜가 하루 밀린다</b>.
 * 그래서 mapper 설정이 아니라 여기서 문자열을 만든다.
 */
public final class TemporalDisplay {

    /**
     * temporal 이 아니면 <b>null</b> — "이 값은 원본 그대로 두라"는 신호다(호출자가 표시 문자열
     * 없음과 값 자체의 null 을 섞지 않도록 null 입력도 null 을 돌려준다).
     *
     * <p>자정이면 시각부를 뗀다. {@code date_trunc('month')} 같은 기간 경계값이 주 사용처고,
     * {@code 2026-07-01 00:00:00} 은 읽는 쪽에 없는 정밀도를 암시한다.
     *
     * <p>offset 을 가진 타입은 offset 을 남기고 자정 축약도 하지 않는다 — offset 이 값의 일부라
     * 떼면 다른 시각이 된다.
     */
    public static String format(Object value) {
        Object wall = wallClock(value);
        if (wall instanceof LocalDateTime ldt) {
            return ofLocalDateTime(ldt);
        }
        if (wall instanceof LocalDate ld) {
            return ld.toString();
        }
        if (wall instanceof LocalTime lt) {
            return lt.toString();
        }
        if (wall instanceof OffsetDateTime odt) {
            return odt.toString().replace('T', ' ');
        }
        if (wall instanceof OffsetTime ot) {
            return ot.toString();
        }
        if (wall instanceof Instant instant) {
            return instant.toString();
        }
        return null;
    }

    /**
     * JDBC·legacy 날짜 타입({@code Timestamp}·{@code java.sql.Date}·{@code Time}·{@code java.util.Date})은 같은 벽시계의
     * {@code java.time} 값으로, 그 밖의 값은 <b>그대로</b> 돌려준다. ObjectMapper 에 넘기기 전에 거치는 자리다 — 시간대 설정이
     * 없는 mapper 는 {@code Timestamp} 를 UTC 로 옮겨 쓴다.
     */
    public static Object wallClock(Object value) {
        // java.sql.Timestamp/Date/Time 은 모두 java.util.Date 하위 — 구체 타입을 먼저 본다.
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        if (value instanceof Time t) {
            // Time.toLocalTime 은 밀리초를 버린다 — 같은 epoch 밀리초를 Timestamp 로 읽으면 벽시계가 밀리초째 남는다.
            return new Timestamp(t.getTime()).toLocalDateTime().toLocalTime();
        }
        if (value instanceof Date legacy) {
            return new Timestamp(legacy.getTime()).toLocalDateTime();
        }
        return value;
    }

    private static String ofLocalDateTime(LocalDateTime ldt) {
        return ldt.toLocalTime().equals(LocalTime.MIDNIGHT)
                ? ldt.toLocalDate().toString()
                : ldt.toString().replace('T', ' ');
    }

    private TemporalDisplay() {
    }
}
