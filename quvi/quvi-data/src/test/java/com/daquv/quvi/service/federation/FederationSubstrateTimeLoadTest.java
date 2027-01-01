package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.util.ProductZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.sql.Time;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-26 코드 점검에서 발견: JVM 기본 존이 UTC 가 아니면 소스의 TIME 열이 substrate 에 그 offset 만큼
 * 밀려 적재됐다(KST 에서 09:30:00 → 00:30:00). 기본 시간대를 바꾸므로 혼자 돈다.
 *
 * Rule: FED-I2
 */
@Isolated
class FederationSubstrateTimeLoadTest {

    private final TimeZone originalZone = TimeZone.getDefault();
    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());

    @BeforeEach
    void useSeoulZone() {
        // 소스 드라이버는 java.sql.Time 을 JVM 기본 존의 벽시계로 만든다 — 그 존이 UTC 가 아니어야 밀림이 드러난다.
        TimeZone.setDefault(TimeZone.getTimeZone(ProductZone.ID));
    }

    @AfterEach
    void restore() {
        substrate.shutdown();
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("TIME 열은 벽시계 값 그대로, 밀리초까지 적재된다")
    void timeLoadsAsItsWallClockValue() {
        String wf = "wf-time";
        Time withMillis = new Time(Time.valueOf("09:30:00").getTime() + 123);
        substrate.materialize(wf, "t_time", new SqlResult(
                List.of(new ColumnHeader("id", ColumnType.BIGINT), new ColumnHeader("t", ColumnType.TIME)),
                List.<Object[]>of(new Object[]{1L, Time.valueOf("09:30:00")},
                        new Object[]{2L, Time.valueOf("18:05:00")},
                        new Object[]{3L, withMillis},
                        new Object[]{4L, null})));

        SqlResult result = substrate.query(wf, "SELECT typeof(t) AS ty, CAST(t AS VARCHAR) AS v FROM t_time ORDER BY id");

        assertThat(result.rows()).extracting(row -> result.value(row, "v"))
                .containsExactly("09:30:00", "18:05:00", "09:30:00.123", null);
        assertThat(result.value(result.rows().get(0), "ty")).isEqualTo("TIME");
    }
}
