package com.daquv.quviagent.apps;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/** UTC 벽시계로 저장한 시각을 선에 싣는 모양 — ISO-8601 UTC instant. */
final class AppTimes {

    // 늘 세 자리를 채운다 — 글자 순서가 시간 순서와 같아야 읽는 쪽이 문자열로 견줘도 틀리지 않는다.
    private static final DateTimeFormatter MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");

    private AppTimes() {
    }

    /** 초 단위 — {@code null} 은 {@code null}. */
    static String seconds(LocalDateTime utc) {
        return utc == null ? null : utc.truncatedTo(ChronoUnit.SECONDS).toInstant(ZoneOffset.UTC).toString();
    }

    /** 밀리초 단위 — {@code null} 은 {@code null}. */
    static String millis(LocalDateTime utc) {
        return utc == null ? null : MILLIS.format(utc);
    }
}
