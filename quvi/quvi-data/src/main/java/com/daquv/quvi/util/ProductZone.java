package com.daquv.quvi.util;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 제품이 날짜·시각을 읽고 쓰는 존 — JVM 기본 존(TZ)이 아니다. application.yml 의 {@code hibernate.jdbc.time_zone}
 * 과 같아야 한다: DB 에 적힌 벽시계 시각(lease 만료, 시간 묶음)을 이 존으로 비교하므로, 한쪽만 바꾸면 오류 없이 어긋난다.
 */
public final class ProductZone {

    // @Scheduled(zone = ...) 처럼 컴파일 시점 상수 문자열이 필요한 자리용.
    public static final String ID = "Asia/Seoul";
    public static final ZoneId ZONE = ZoneId.of(ID);

    private ProductZone() {}

    // serverZone 은 엔티티의 LocalDateTime 이 읽고 쓰이는 시계(JVM 기본 존)다 — 이 존과 다를 수 있어 시각을 비교·조회하기 전에 바꾼다.
    public static LocalDateTime toServerClock(LocalDateTime productTime, ZoneId serverZone) {
        return productTime.atZone(ZONE).withZoneSameInstant(serverZone).toLocalDateTime();
    }

    public static LocalDateTime fromServerClock(LocalDateTime serverTime, ZoneId serverZone) {
        return serverTime.atZone(serverZone).withZoneSameInstant(ZONE).toLocalDateTime();
    }
}
