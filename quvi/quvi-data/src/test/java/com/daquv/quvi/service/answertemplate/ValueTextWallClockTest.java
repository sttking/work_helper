package com.daquv.quvi.service.answertemplate;

import java.sql.Timestamp;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.util.ProductZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 코드 점검에서 발견(재현 전): 1000행을 넘는 AskData 결과는 DB 에서 다시 읽은
 * {@code Timestamp} 가 시간대 없는 mapper 로 나가 KST 자정이 전날 15:00Z 로 찍힌다. 기본 시간대를 바꾸므로 혼자 돈다.
 */
@Isolated
class ValueTextWallClockTest {

    private final TimeZone originalZone = TimeZone.getDefault();

    @BeforeEach
    void useSeoulZone() {
        TimeZone.setDefault(TimeZone.getTimeZone(ProductZone.ID));
    }

    @AfterEach
    void restoreZone() {
        TimeZone.setDefault(originalZone);
    }

    private static String of(ColumnType type, Object value) {
        return ResultFixture.render("{v.iloc[0]}", ResultFixture.one("v", type, value));
    }

    @Test
    @DisplayName("다시 읽은 Timestamp 는 벽시계 그대로 — KST 자정이 전날로 밀리지 않는다")
    void rereadTimestampKeepsWallClock() {
        assertThat(of(ColumnType.TIMESTAMP, Timestamp.valueOf("2026-07-01 00:00:00")))
                .isEqualTo("2026-07-01T00:00:00");
        assertThat(of(ColumnType.TIMESTAMP, Timestamp.valueOf("2026-07-01 13:05:00")))
                .isEqualTo("2026-07-01T13:05:00");
    }

    @Test
    @DisplayName("다시 읽은 java.sql.Date 도 벽시계 날짜 그대로")
    void rereadSqlDateKeepsWallClock() {
        assertThat(of(ColumnType.DATE, java.sql.Date.valueOf("2026-07-01"))).isEqualTo("2026-07-01");
    }
}
