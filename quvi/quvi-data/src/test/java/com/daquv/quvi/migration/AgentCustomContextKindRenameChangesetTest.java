package com.daquv.quvi.migration;

import com.daquv.quvi.fixture.LiquibaseApply;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — custom context의 {@code kind} 저장값에 폐기 어휘가 <b>한 건도</b> 남지
 *          않는다. {@code @Enumerated(STRING)} 이라 자바 상수명이 그대로 저장되므로, 옛 값이 한 줄만
 *          남아도 그 행을 스치는 순간 읽기가 터진다 — 개수가 곧 정확성이다.
 *
 *          두 번째 잠금은 재실행 안전이다. 신규 배포는 옮길 것이 없고, 이미 옮긴 배포에 다시 돌아도
 *          이미 새 값인 행을 건드리지 않아야 한다.
 *
 *          master 전체가 아니라 이 version 파일만 적용한다 — 전체 적용은 20초짜리라 이 하나를
 *          확인하자고 치를 값이 아니다. 대신 옛 형상은 여기서 손으로 세운다.
 */
class AgentCustomContextKindRenameChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.10.11/db.changelog-v2.10.11.xml";

    @Test
    void legacyKindValuesAreGoneAndTheRestIsUntouched() throws Exception {
        try (Connection conn = freshDatabase("kind_rename_upgrade")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_agent_custom_context VALUES "
                    + "(1, 'USER', 'kim', 'ALWAYS', 'PRESENTATION', '숫자 표기', NULL), "
                    + "(2, 'USER', 'kim', 'TRIGGERED', 'PRESENTATION', '합계행', '합계가 필요할 때'), "
                    + "(3, 'GLOBAL', '*', 'ALWAYS', 'STRATEGY', 'Note', NULL), "
                    // 이미 새 값인 행 — 다시 돌려도 손대지 않는다는 것이 아래 재실행 단언의 근거다.
                    + "(4, 'USER', 'lee', 'SKILL', 'PRESENTATION', '주석', '설명이 필요할 때')");

            apply(conn);

            assertThat(rows(conn, "SELECT id || ':' || kind FROM quvi_agent_custom_context ORDER BY id"))
                    .containsExactly("1:MEMORY", "2:SKILL", "3:MEMORY", "4:SKILL");
            assertThat(count(conn, "kind IN ('ALWAYS', 'TRIGGERED')"))
                    .as("폐기 어휘가 한 건이라도 남으면 그 행을 읽는 순간 터진다")
                    .isZero();
            // 개명은 kind 만 옮긴다 — 소유·범위·적용 조건은 저작 내용이라 건드리지 않는다.
            assertThat(rows(conn, "SELECT owner_key || ':' || scope || ':' "
                    + "|| COALESCE(description, '-') FROM quvi_agent_custom_context ORDER BY id"))
                    .containsExactly("kim:PRESENTATION:-", "kim:PRESENTATION:합계가 필요할 때",
                            "*:STRATEGY:-", "lee:PRESENTATION:설명이 필요할 때");

            // 재실행 — 원장을 비워 같은 changeset 을 다시 돌린다. 멱등을 지키는 것은 원장이 아니라
            // WHERE 절이 구 값만 매칭한다는 사실이다.
            exec(conn, "DELETE FROM databasechangelog");
            apply(conn);

            assertThat(rows(conn, "SELECT id || ':' || kind FROM quvi_agent_custom_context ORDER BY id"))
                    .containsExactly("1:MEMORY", "2:SKILL", "3:MEMORY", "4:SKILL");
        }
    }

    @Test
    void freshInstallPassesWithNothingToRename() throws Exception {
        try (Connection conn = freshDatabase("kind_rename_fresh")) {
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

    /**
     * ⚠️ 적용 전에 락을 <b>강제 해제</b>한다. 이 헬퍼는 같은 커넥션에 두 번 불리는데(재실행 검증),
     * 호출마다 {@code Database} 를 새로 만들므로 Liquibase 의 락 장부가 호출 사이에 이어지지 않는다.
     * 앞 호출이 락 행을 남기면 뒤 호출은 그것을 살아 있는 홀더로 읽고 기본 대기시간(5분)을 통째로
     * 쓴 뒤 실패한다 — 죽은 행인데도 그렇다.
     */
    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        // Liquibase.close() 가 이 커넥션까지 닫아버리므로 Database 를 닫지 않는다 — 호출자가 계속 쓴다.
        // 락 해제도 Liquibase Scope 를 탄다 — 직렬화 밖에서 부르면 병렬로 도는 다른 update 와 Scope 가 엉킨다.
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** 개명이 참조하는 컬럼만 세운다 — 나머지는 이 changeset 이 보지 않는다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_agent_custom_context ("
                + "id BIGINT NOT NULL, owner_type VARCHAR(20) NOT NULL, "
                + "owner_key VARCHAR(255) NOT NULL, kind VARCHAR(20) NOT NULL, "
                + "scope VARCHAR(20) NOT NULL, title VARCHAR(200) NOT NULL, "
                + "description VARCHAR(500))");
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(Connection conn, String where) throws Exception {
        return Long.parseLong(rows(conn,
                "SELECT COUNT(*) FROM quvi_agent_custom_context WHERE " + where).get(0));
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
