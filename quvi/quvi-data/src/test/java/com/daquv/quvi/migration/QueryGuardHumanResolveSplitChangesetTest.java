package com.daquv.quvi.migration;

import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.fixture.LiquibaseApply;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 되메운 뒤 {@code quvi_yaja_state_change.reason} 에 {@code HUMAN_RESOLVE} 는
 *          운영자 조작이 남긴 형태(to_state BLOCKED/CANDIDATE)로는 <b>한 건도</b> 남지 않고,
 *          그 밖의 행은 사유든 다른 컬럼이든 손대지 않는다. 이력 테이블은 purge 되지 않아 옛
 *          문자열이 영구히 남으므로 개수가 곧 정확성이다.
 *
 *          두 번째 잠금은 재실행 안전 — 원장을 비우고 다시 돌려도 이미 새 값인 행은 그대로다.
 *
 *          master 전체가 아니라 이 version 파일만 적용한다. 옛 형상은 여기서 손으로 세운다.
 */
class QueryGuardHumanResolveSplitChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.11.8/db.changelog-v2.11.8.xml";

    @Test
    void humanResolveIsSplitByToStateAndTheRestIsUntouched() throws Exception {
        try (Connection conn = freshDatabase("yaja_human_resolve_split")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_yaja_state_change "
                    + "(id, sql_id, from_state, to_state, reason, execution_id, note) VALUES "
                    // 운영자 강등(demoteSafe) — SAFE → BLOCKED
                    + "(1, 11, 'SAFE', 'BLOCKED', 'HUMAN_RESOLVE', NULL, '느림 확신'), "
                    // 재실측 요청(requeueBlocked) — BLOCKED → CANDIDATE
                    + "(2, 12, 'BLOCKED', 'CANDIDATE', 'HUMAN_RESOLVE', NULL, '다시 재보라'), "
                    // 같은 to_state 라도 다른 사유는 그대로
                    + "(3, 13, 'SAFE', 'BLOCKED', 'NIGHT_DEMOTION', 77, NULL), "
                    + "(4, 14, 'PENDING', 'CANDIDATE', 'LIVE_PASS', 78, NULL), "
                    // 이미 새 값인 행 — 재실행 단언의 근거
                    + "(5, 15, 'SAFE', 'BLOCKED', 'HUMAN_DECLARE_SLOW', NULL, NULL), "
                    + "(6, 16, 'BLOCKED', 'CANDIDATE', 'HUMAN_REQUEUE', NULL, NULL), "
                    // 코드가 남긴 적 없는 형태(to_state 가 둘 다 아님) — 손대지 않고 남긴다
                    + "(7, 17, NULL, 'SAFE', 'HUMAN_RESOLVE', NULL, NULL)");

            apply(conn);

            assertThat(rows(conn, "SELECT id || ':' || reason FROM quvi_yaja_state_change ORDER BY id"))
                    .containsExactly("1:HUMAN_DECLARE_SLOW", "2:HUMAN_REQUEUE", "3:NIGHT_DEMOTION",
                            "4:LIVE_PASS", "5:HUMAN_DECLARE_SLOW", "6:HUMAN_REQUEUE", "7:HUMAN_RESOLVE");
            assertThat(count(conn, "reason = 'HUMAN_RESOLVE' AND to_state IN ('BLOCKED', 'CANDIDATE')"))
                    .as("운영자 조작이 남긴 형태의 HUMAN_RESOLVE 가 남으면 그 행은 느린 증거 판정에서 빠진다")
                    .isZero();
            // 되메우기는 reason 만 옮긴다 — 어느 행에서 어디로 언제 왜 옮겼는지는 사실이라 건드리지 않는다.
            assertThat(rows(conn, "SELECT sql_id || ':' || COALESCE(from_state, '-') || ':' || to_state || ':' "
                    + "|| COALESCE(CAST(execution_id AS VARCHAR), '-') || ':' || COALESCE(note, '-') "
                    + "FROM quvi_yaja_state_change ORDER BY id"))
                    .containsExactly("11:SAFE:BLOCKED:-:느림 확신", "12:BLOCKED:CANDIDATE:-:다시 재보라",
                            "13:SAFE:BLOCKED:77:-", "14:PENDING:CANDIDATE:78:-", "15:SAFE:BLOCKED:-:-",
                            "16:BLOCKED:CANDIDATE:-:-", "17:-:SAFE:-:-");

            exec(conn, "DELETE FROM databasechangelog");
            apply(conn);

            assertThat(rows(conn, "SELECT id || ':' || reason FROM quvi_yaja_state_change ORDER BY id"))
                    .containsExactly("1:HUMAN_DECLARE_SLOW", "2:HUMAN_REQUEUE", "3:NIGHT_DEMOTION",
                            "4:LIVE_PASS", "5:HUMAN_DECLARE_SLOW", "6:HUMAN_REQUEUE", "7:HUMAN_RESOLVE");
        }
    }

    @Test
    void freshInstallPassesWithNothingToSplit() throws Exception {
        try (Connection conn = freshDatabase("yaja_human_resolve_fresh")) {
            createShape(conn);

            apply(conn);

            assertThat(count(conn, "1 = 1")).isZero();
        }
    }

    // ===== helpers =====

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    /** 같은 커넥션에 두 번 불린다(재실행 검증) — 호출마다 Database 가 새로 만들어져 락 장부가 이어지지 않으므로 먼저 푼다. */
    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** v2.5.5 가 세운 컬럼 그대로 — changed_at 은 기본값에 맡긴다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_yaja_state_change ("
                + "id BIGINT NOT NULL, sql_id BIGINT NOT NULL, "
                + "from_state VARCHAR(16), to_state VARCHAR(16) NOT NULL, "
                + "reason VARCHAR(24) NOT NULL, execution_id BIGINT, note VARCHAR(1000), "
                + "changed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL)");
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(Connection conn, String where) throws Exception {
        return Long.parseLong(rows(conn,
                "SELECT COUNT(*) FROM quvi_yaja_state_change WHERE " + where).get(0));
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
