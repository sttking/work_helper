package com.daquv.quviagent.storedtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.settings.DeploymentMarks;

/**
 * invariant — 표시가 정한 글자가 DBMS 의 칸에 그대로 적히고, 로그인 한 번이 남긴 두 시각의 차에서 옛 시간대를 읽는다. 시각 칸의 형과
 * 드라이버가 DBMS 마다 달라 같은 시험을 실제 서버에서도 돌린다.
 *
 * Rule: DL-I26
 */
@SpringBootTest
class StoredTimesInTheDatabaseTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private StoredTimeBasis basis;
    @Autowired
    private DeploymentMarks marks;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anEntityTimeIsStoredAsTheMarkSays() {
        String key = "storedTimeTest." + UUID.randomUUID();
        marks.mark(key, "test");

        Timestamp stored = jdbc.queryForObject("SELECT updated_at FROM quring_deployment_setting WHERE setting_key = ?",
                (row, n) -> row.getTimestamp(1, utc()), key);
        LocalDateTime written = LocalDateTime.ofInstant(stored.toInstant(), basis.zone());

        assertThat(Duration.between(written, LocalDateTime.now(ZoneOffset.UTC)).abs()).isLessThan(Duration.ofMinutes(2));
    }

    @Test
    void aStoredLoginTellsTheZoneTheEarlierVersionRanIn() throws Exception {
        jdbc.update("DELETE FROM quvi_login_session");
        String user = "zone-" + UUID.randomUUID();
        Instant login = Instant.parse("2026-06-15T12:00:00Z");
        jdbc.update("INSERT INTO quvi_login_session (login_session_id, user_id, opened_at, touched_at, idle_seconds)"
                + " VALUES (?, ?, ?, ?, 60)", ps -> {
                    ps.setString(1, UUID.randomUUID().toString());
                    ps.setString(2, user);
                    ps.setTimestamp(3, Timestamp.from(login.plus(Duration.ofHours(9))), utc());
                    ps.setTimestamp(4, Timestamp.from(login.plus(Duration.ofHours(9))), utc());
                });
        jdbc.update("INSERT INTO quring_audit_log (audit_log_id, logged_at, actor, verb, allowed) VALUES (?, ?, ?, 'LOGIN', 1)",
                ps -> {
                    ps.setString(1, UUID.randomUUID().toString());
                    ps.setTimestamp(2, Timestamp.from(login.minus(Duration.ofHours(9))), utc());
                    ps.setString(3, user);
                });

        try (Connection conn = dataSource.getConnection()) {
            assertThat(FormerZoneEvidence.against(conn, SEOUL)).isEmpty();
            assertThat(FormerZoneEvidence.against(conn, ZoneId.of("UTC"))).contains(ZoneOffset.ofHours(9));
        }
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }
}
