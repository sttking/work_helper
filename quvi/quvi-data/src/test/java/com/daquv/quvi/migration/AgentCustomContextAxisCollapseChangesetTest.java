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
 * Purpose: incident — 축을 접는 마이그레이션이 <b>성격이 바뀌는 행을 조용히 통과시키지 않는다.</b>
 *
 * <p>두 조합이 새 축에 정확한 대응이 없다. {@code USER × STRATEGY} 는 "한 사람에게만 실리는 배포
 * 동작"이라 그냥 두면 그 사용자가 편집할 수 있게 되고 상한이 좁아진다. {@code GLOBAL × PRESENTATION}
 * 은 반대 방향이다 — 지금은 개인 컨텍스트 토글이 꺼진 배포에서 안 실리는데, 새 축에서는 universe
 * 소유라 토글과 무관하게 실린다. 운영자가 켠 적 없는 배포에 지시가 새로 실리는 것이 이 마이그레이션의
 * 유일한 확대 방향이다.
 *
 * <p>에어갭이라 배포 DB 에 그런 행이 몇 건인지 <b>볼 수 없다.</b> 그래서 보수적으로 내린다: 행과
 * 본문은 남기고 꺼 두어, 운영자가 발견해 다시 켜게 한다.
 *
 * <p>함께 잠그는 property — 옮긴 뒤 {@code owner_type} 에 {@code GLOBAL}·{@code TEAM} 이 0건이고
 * {@code scope} 컬럼이 없다. {@code @Enumerated(STRING)} 이라 옛 값이 한 줄만 남아도 그 행을 스치는
 * 순간 읽기가 터진다 — 개수가 곧 정확성이다.
 *
 * <p>master 전체가 아니라 이 version 파일만 적용한다 — 전체 적용은 20초짜리다. 옛 형상은 손으로 세운다.
 */
class AgentCustomContextAxisCollapseChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.10.12/db.changelog-v2.10.12.xml";

    @Test
    void rowsWhoseMeaningWouldChangeAreTurnedOff_andTheRestKeepsItsState() throws Exception {
        try (Connection conn = freshDatabase("axis_collapse_upgrade")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_agent_custom_context VALUES "
                    // 대응이 없는 둘 — 꺼진다
                    + "(1, 'USER', 'kim', 'MEMORY', 'STRATEGY', '한 사람용 배포 동작', 'ACTIVE'), "
                    + "(2, 'GLOBAL', '*', 'MEMORY', 'PRESENTATION', '전역 표기', 'ACTIVE'), "
                    // 무손실인 둘 — 그대로다
                    + "(3, 'GLOBAL', '*', 'MEMORY', 'STRATEGY', '배포 지시', 'ACTIVE'), "
                    + "(4, 'USER', 'kim', 'SKILL', 'PRESENTATION', '합계행', 'ACTIVE'), "
                    // 이미 꺼져 있던 행은 다시 켜지지 않는다
                    + "(5, 'GLOBAL', '*', 'MEMORY', 'STRATEGY', '꺼둔 지시', 'DEACTIVE')");

            apply(conn);

            assertThat(rows(conn, "SELECT id || ':' || owner_type || ':' || status"
                    + " FROM quvi_agent_custom_context ORDER BY id"))
                    .containsExactly("1:USER:DEACTIVE", "2:UNIVERSE:DEACTIVE",
                            "3:UNIVERSE:ACTIVE", "4:USER:ACTIVE", "5:UNIVERSE:DEACTIVE");
            assertThat(count(conn, "owner_type IN ('GLOBAL', 'TEAM')"))
                    .as("폐기 어휘가 한 건이라도 남으면 그 행을 읽는 순간 터진다")
                    .isZero();
            assertThat(columnExists(conn, "SCOPE"))
                    .as("컬럼을 남기고 무시하면 다음 사람이 그것을 '아직 안 쓰는 기능'으로 읽는다")
                    .isFalse();
        }
    }

    /**
     * {@code TEAM} 은 만들 수 있는 경로가 없어 정상 배포에는 0건이다. 그럼에도 옮기는 이유는 enum 에서
     * 값이 사라지기 때문이다 — 손으로 넣은 행이 하나라도 있으면 그 행을 읽는 순간 부팅이 죽는다.
     */
    @Test
    void aHandInsertedTeamRowDoesNotBreakBoot() throws Exception {
        try (Connection conn = freshDatabase("axis_collapse_team")) {
            createShape(conn);
            exec(conn, "INSERT INTO quvi_agent_custom_context VALUES "
                    + "(1, 'TEAM', 'sales', 'MEMORY', 'STRATEGY', '팀 지시', 'ACTIVE')");

            apply(conn);

            assertThat(rows(conn, "SELECT owner_type || ':' || status FROM quvi_agent_custom_context"))
                    .containsExactly("USER:DEACTIVE");
        }
    }

    /** 신규 배포에는 옮길 것이 없다 — 컬럼만 없어지고 끝난다. */
    @Test
    void freshInstallPassesWithNothingToMove() throws Exception {
        try (Connection conn = freshDatabase("axis_collapse_fresh")) {
            createShape(conn);

            apply(conn);

            assertThat(count(conn, "1 = 1")).isZero();
            assertThat(columnExists(conn, "SCOPE")).isFalse();
        }
    }

    // ===== helpers =====

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    /**
     * ⚠️ 적용 전에 락을 <b>강제 해제</b>한다. 호출마다 {@code Database} 를 새로 만들어 Liquibase 의
     * 락 장부가 호출 사이에 이어지지 않으므로, 앞 호출이 남긴 죽은 락 행을 살아 있는 홀더로 읽고
     * 기본 대기시간(5분)을 통째로 쓴 뒤 실패한다.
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

    /** 이 changeset 이 참조하는 컬럼만 세운다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_agent_custom_context ("
                + "id BIGINT NOT NULL, owner_type VARCHAR(20) NOT NULL, "
                + "owner_key VARCHAR(255) NOT NULL, kind VARCHAR(20) NOT NULL, "
                + "scope VARCHAR(20) NOT NULL, title VARCHAR(200) NOT NULL, "
                + "status VARCHAR(20) NOT NULL)");
    }

    private static boolean columnExists(Connection conn, String column) throws Exception {
        try (ResultSet rs = conn.getMetaData()
                .getColumns(null, null, "QUVI_AGENT_CUSTOM_CONTEXT", column)) {
            return rs.next();
        }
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
