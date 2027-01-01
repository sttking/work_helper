package com.daquv.quvi.service.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 사용 기한 당일까지는 들어오고 다음 날부터 막히며, 그 날짜는 호스트 TZ 가 아니라 Asia/Seoul
 *          달력으로 정한다.
 */
class SystemExpiryTest {

    private static SystemExpiry expiringOn(String date, String instant) {
        // clock 의 zone(호스트 TZ 자리)을 UTC 로 줘도 날짜는 Asia/Seoul 로 읽어야 한다.
        return new SystemExpiry(date, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    @Test
    void lastMomentOfTheExpiryDay_StillGetsIn() {
        // 2026-03-31 23:59:59 KST
        assertThatCode(() -> expiringOn("20260331", "2026-03-31T14:59:59Z").requireNotExpired())
                .doesNotThrowAnyException();
    }

    @Test
    void firstMomentOfTheNextDay_IsRefused() {
        // 2026-04-01 00:00 KST — UTC 로는 아직 3월 31일이다.
        assertThatThrownBy(() -> expiringOn("20260331", "2026-03-31T15:00:00Z").requireNotExpired())
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.SYSTEM_EXPIRED));
    }
}
