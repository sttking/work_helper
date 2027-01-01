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
 * Purpose: boundary — 옛 등급을 걷는 업그레이드는 배포당 한 번 돈다. 그 한 번이 끝나면 등급을 읽을 코드가 없으므로, 여기서
 * 놓친 계정은 역할 없는 사람으로 남는다.
 *
 * <p>잠그는 것: 역할 행이 없는 master·admin 계정은 그 묶음을 받고, 역할이 이미 있는 계정과 customer 는 그대로다. 옛 이전이 세운
 * Approver 는 Maintainer 가 되고 사람이 준 Approver 는 남는다. 등급 column 은 지워진다. 살아 있던 Signup Code 는 전부 폐기되고
 * 등급 column 은 역할 column 으로 바뀐다. Chat 화면 하한선의 저장 값은 같은 사람을 들이는 단계 이름이 된다.
 *
 * <p>master 전체가 아니라 이 version 파일만 적용한다 — 옛 형상은 여기서 손으로 세운다.
 *
 * Rule: AR-I20
 */
class LegacyGradesBecomeRolesChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.17.3/db.changelog-v2.17.3.xml";

    @Test
    void anAccountWithOnlyAGradeGetsItsBundleAndTheGradeColumnGoes() throws Exception {
        try (Connection conn = oldShape("grade_to_roles")) {
            exec(conn, "INSERT INTO quvi_user (user_id, role) VALUES ('m1', 'master'), ('a1', ' Admin '),"
                    + " ('c1', 'customer'), ('picked', 'admin')");
            // 이미 역할이 있는 계정 — 등급이 무엇이든 건드리지 않는다.
            role(conn, "picked", "AUDITOR", "op");

            apply(conn);

            assertThat(roles(conn, "m1")).containsExactly("ACCESS_ADMIN", "SYSTEM_ADMIN");
            assertThat(roles(conn, "a1")).containsExactly("SL_EDITOR", "SL_MAINTAINER", "UNIVERSE_ADMIN");
            assertThat(roles(conn, "c1")).isEmpty();
            assertThat(roles(conn, "picked")).containsExactly("AUDITOR");
            assertThat(rows(conn, "SELECT DISTINCT granted_by FROM quvi_user_role WHERE user_id = 'm1'"))
                    .containsExactly("migration");
            assertThat(columns(conn, "QUVI_USER")).doesNotContain("ROLE");
        }
    }

    @Test
    void anApproverTheOldMigrationWroteBecomesMaintainerButAHumanGrantStays() throws Exception {
        try (Connection conn = oldShape("approver_stage")) {
            exec(conn, "INSERT INTO quvi_user (user_id, role) VALUES ('legacy', 'admin'), ('chosen', 'customer')");
            role(conn, "legacy", "UNIVERSE_ADMIN", "migration");
            role(conn, "legacy", "SL_EDITOR", "migration");
            role(conn, "legacy", "SL_APPROVER", "migration");
            role(conn, "chosen", "SL_APPROVER", "m1");

            apply(conn);

            assertThat(roles(conn, "legacy")).containsExactly("SL_EDITOR", "SL_MAINTAINER", "UNIVERSE_ADMIN");
            assertThat(roles(conn, "chosen")).containsExactly("SL_APPROVER");
        }
    }

    @Test
    void everyLiveSignupCodeIsRevokedAndTheGradeColumnBecomesARoleSet() throws Exception {
        try (Connection conn = oldShape("signup_code_roles")) {
            exec(conn, "INSERT INTO quvi_signup_code (signup_code_id, code_hash, role, revoked_at)"
                    + " VALUES (1, 'h1', 'admin', NULL), (2, 'h2', 'customer', TIMESTAMP '2026-01-02 03:04:05')");

            apply(conn);

            assertThat(rows(conn, "SELECT signup_code_id FROM quvi_signup_code WHERE revoked_at IS NULL")).isEmpty();
            assertThat(rows(conn, "SELECT CAST(revoked_at AS VARCHAR) FROM quvi_signup_code WHERE signup_code_id = 2"))
                    .as("이미 폐기된 코드의 폐기 시각은 그대로다")
                    .singleElement().asString().startsWith("2026-01-02 03:04:05");
            assertThat(columns(conn, "QUVI_SIGNUP_CODE")).contains("ROLES").doesNotContain("ROLE");
            assertThat(rows(conn, "SELECT roles FROM quvi_signup_code")).containsOnlyNulls();
        }
    }

    @Test
    void storedChatFloorsMoveToTheRoleLevelsThatAdmitTheSamePeople() throws Exception {
        try (Connection conn = oldShape("chat_floor_levels")) {
            exec(conn, "INSERT INTO quvi_universe_config (universe_id, chat_surface_floors) VALUES"
                    + " (1, '{\"sqlEditor\":\"MASTER\",\"reportExport\":\"admin\",\"theme\":\"CUSTOMER\","
                    + "\"history\":\"NONE\",\"ADMIN\":\"somethingElse\"}'),"
                    + " (2, 'not json'), (3, NULL)");

            apply(conn);

            assertThat(rows(conn, "SELECT chat_surface_floors FROM quvi_universe_config ORDER BY universe_id"))
                    .containsExactly("{\"sqlEditor\":\"SYSTEM_ADMIN\",\"reportExport\":\"UNIVERSE_ADMIN\","
                                    + "\"theme\":\"EVERYONE\",\"history\":\"NONE\",\"ADMIN\":\"somethingElse\"}",
                            "not json", null);
        }
    }

    // ── 옛 형상 ─────────────────────────────────────────────────────────────

    private static Connection oldShape(String name) throws Exception {
        Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        exec(conn, "CREATE TABLE quvi_user (user_id VARCHAR(100) PRIMARY KEY, role VARCHAR(20) NOT NULL)");
        exec(conn, "CREATE SEQUENCE seq_quvi_user_role START WITH 1 INCREMENT BY 1");
        exec(conn, "CREATE TABLE quvi_user_role ("
                + "user_role_id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_user_role PRIMARY KEY,"
                + " user_id VARCHAR(100) NOT NULL, role_cd VARCHAR(30) NOT NULL, source_cd VARCHAR(10) NOT NULL,"
                + " granted_by VARCHAR(100) NOT NULL, granted_at TIMESTAMP NOT NULL)");
        exec(conn, "CREATE TABLE quvi_signup_code (signup_code_id BIGINT PRIMARY KEY, code_hash VARCHAR(255) NOT NULL,"
                + " role VARCHAR(20) NOT NULL, revoked_at TIMESTAMP)");
        exec(conn, "CREATE TABLE quvi_universe_config (universe_id BIGINT PRIMARY KEY,"
                + " chat_surface_floors VARCHAR(4000))");
        return conn;
    }

    private static void role(Connection conn, String userId, String role, String grantedBy) throws Exception {
        exec(conn, "INSERT INTO quvi_user_role (user_id, role_cd, source_cd, granted_by, granted_at) VALUES ('"
                + userId + "', '" + role + "', 'DIRECT', '" + grantedBy + "', CURRENT_TIMESTAMP)");
    }

    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        // Liquibase.close() 가 이 커넥션까지 닫아버리므로 Database 를 닫지 않는다 — 호출자가 계속 쓴다.
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    private static List<String> roles(Connection conn, String userId) throws Exception {
        return rows(conn, "SELECT role_cd FROM quvi_user_role WHERE user_id = '" + userId + "' ORDER BY role_cd");
    }

    private static List<String> columns(Connection conn, String table) throws Exception {
        return rows(conn, "SELECT column_name FROM information_schema.columns WHERE table_name = '" + table + "'");
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }
}
