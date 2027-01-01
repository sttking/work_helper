package com.daquv.quviagent.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 로그인 세션을 열 때 거는 유휴 시간과 계정당 동시 한도 — quvi-data 의 배포 행에 운영자가 정한 값이 있으면 그 값이고, 그 칸이 비었으면
 * env 의 기본이다. quvi-data 의 설정 화면이 쓴 값을 읽기만 한다(PID-A1).
 *
 * <p>계약: 열 때마다 읽는다 — 저장한 값은 그 뒤에 여는 세션부터 선다(AR-I27). 범위를 벗어난 칸 값은 비었다고 보고 기본을 쓴다.
 */
@Slf4j
@Component
public class LoginTerms {

    private static final int MIN_IDLE_MINUTES = 5;
    private static final int MAX_IDLE_MINUTES = 1440;
    // 배포 행은 실재하는 Universe 가 아니라 quvi-data 가 배포 자신에게 붙인 관례 좌표다.
    private static final long DEPLOYMENT_ROW_ID = 0L;
    private static final String READ = "SELECT login_idle_minutes, login_concurrent_limit FROM quvi_universe_config"
            + " WHERE universe_id = ?";

    /** @param concurrentLimit 0 이면 한도 없음 */
    public record Terms(int idleMinutes, int concurrentLimit) {
        public int idleSeconds() {
            return idleMinutes * 60;
        }
    }

    private final JdbcTemplate jdbc;
    private final int defaultIdleMinutes;
    private final int defaultConcurrentLimit;

    LoginTerms(JdbcTemplate jdbc, @Value("${quvi.agent.login.idle-minutes:120}") int idleMinutes,
               @Value("${quvi.agent.login.concurrent-limit:0}") int concurrentLimit) {
        if (!validIdle(idleMinutes)) {
            throw new IllegalStateException("quvi.agent.login.idle-minutes must be within 5..1440");
        }
        this.jdbc = jdbc;
        this.defaultIdleMinutes = idleMinutes;
        this.defaultConcurrentLimit = Math.max(concurrentLimit, 0);
    }

    public Terms current() {
        List<Integer[]> rows = jdbc.query(READ, (rs, i) -> new Integer[] {nullableInt(rs, 1), nullableInt(rs, 2)},
                DEPLOYMENT_ROW_ID);
        Integer idle = rows.isEmpty() ? null : rows.get(0)[0];
        Integer limit = rows.isEmpty() ? null : rows.get(0)[1];
        if (idle != null && !validIdle(idle)) {
            log.warn("the deployment's login idle time {} is outside 5..1440 minutes; using the default", idle);
            idle = null;
        }
        if (limit != null && limit < 1) {
            log.warn("the deployment's concurrent login limit {} is below 1; using the default", limit);
            limit = null;
        }
        return new Terms(idle != null ? idle : defaultIdleMinutes, limit != null ? limit : defaultConcurrentLimit);
    }

    private static Integer nullableInt(ResultSet rs, int column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static boolean validIdle(int minutes) {
        return minutes >= MIN_IDLE_MINUTES && minutes <= MAX_IDLE_MINUTES;
    }
}
