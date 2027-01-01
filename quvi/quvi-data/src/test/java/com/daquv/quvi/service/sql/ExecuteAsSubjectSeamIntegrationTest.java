package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — Execute as subject against real servers: the switch narrows the session to the subject's
 * grants, the revert gives the connection back as it was, and a MariaDB account holding direct privileges (which a
 * role switch cannot narrow) is refused before anything runs.
 *
 * <p>실행: {@code script/integration-test.sh dialect} (compose 서비스명이 기본 주소). Db2 를 뺀 러너면 그 케이스는 SKIP.
 *
 * Rule: DB-C6
 */
@Tag("dialect")
class ExecuteAsSubjectSeamIntegrationTest {

    private static final String ROLE = "qv_hajkim";

    private static JdbcSubjectSession session() {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(new ExecuteAsSettingDto(true, "qv_{{userId}}", false));
        when(settings.roleNameFor(any(), any())).thenReturn(ROLE);
        return new JdbcSubjectSession(settings);
    }

    private static DbSource source(DbType type) {
        return DbSource.builder().id(9L).dbType(type).connectionType(ConnectionType.JDBC).build();
    }

    private static int count(Connection c, String table) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void run(Connection c, String... sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            for (String one : sql) {
                s.execute(one);
            }
        }
    }

    // ── MariaDB ──

    static Stream<String> mariaHosts() {
        String configured = System.getProperty("dialect.maria.hosts", "maria-10-6,maria-10-11,maria-11-4");
        return Stream.of(configured.split(",")).map(String::trim).filter(h -> !h.isEmpty());
    }

    private static Connection maria(String host, String user, String password) throws SQLException {
        return DriverManager.getConnection("jdbc:mysql://" + host + ":3306/probedb?useSSL=false&allowPublicKeyRetrieval=true",
                user, password);
    }

    private static void seedMaria(String host) throws SQLException {
        try (Connection root = maria(host, "root", "probe_root_pw")) {
            run(root,
                    "CREATE OR REPLACE TABLE probedb.qv_open (x INT)",
                    "INSERT INTO probedb.qv_open VALUES (1)",
                    "CREATE OR REPLACE TABLE probedb.qv_secret (x INT)",
                    "DROP USER IF EXISTS 'qv_svc'@'%'",
                    "DROP USER IF EXISTS 'qv_svc_direct'@'%'",
                    "DROP ROLE IF EXISTS " + ROLE,
                    "CREATE ROLE " + ROLE,
                    "GRANT SELECT ON probedb.qv_open TO " + ROLE,
                    "CREATE USER 'qv_svc'@'%' IDENTIFIED BY 'svc_pw'",
                    "GRANT " + ROLE + " TO 'qv_svc'@'%'",
                    "CREATE USER 'qv_svc_direct'@'%' IDENTIFIED BY 'svc_pw'",
                    "GRANT SELECT ON probedb.* TO 'qv_svc_direct'@'%'",
                    "GRANT " + ROLE + " TO 'qv_svc_direct'@'%'");
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mariaHosts")
    @DisplayName("MariaDB: 롤로 바꾼 session 은 그 롤의 권한만 보고, 끝나면 활성 롤이 원래대로다")
    void mariadbNarrowsToTheRoleAndRestores(String host) throws Exception {
        seedMaria(host);
        try (Connection svc = maria(host, "qv_svc", "svc_pw")) {
            int open = session().run(svc, source(DbType.MARIA), "hajkim", () -> {
                assertThatThrownBy(() -> count(svc, "probedb.qv_secret")).isInstanceOf(SQLException.class);
                return count(svc, "probedb.qv_open");
            });
            assertThat(open).isEqualTo(1);
            try (Statement s = svc.createStatement(); ResultSet rs = s.executeQuery("SELECT CURRENT_ROLE()")) {
                rs.next();
                assertThat(rs.getString(1)).isNull();
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mariaHosts")
    @DisplayName("MariaDB: 직접 권한을 든 연결 계정은 롤로 좁혀지지 않아 아무것도 실행하지 않는다")
    void mariadbRefusesAnAccountWithDirectPrivileges(String host) throws Exception {
        seedMaria(host);
        try (Connection svc = maria(host, "qv_svc_direct", "svc_pw")) {
            assertThatThrownBy(() -> session().run(svc, source(DbType.MARIA), "hajkim", () -> count(svc, "probedb.qv_open")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("직접");
        }
    }

    // ── PostgreSQL ──

    @Test
    @DisplayName("PostgreSQL: SET LOCAL ROLE 로 좁히고 rollback 으로 되돌린다")
    void postgresNarrowsAndRestores() throws Exception {
        String host = System.getProperty("dialect.postgres.host", "postgres");
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://" + host + ":5432/testdb", "testuser", "testpw")) {
            run(c,
                    "DROP TABLE IF EXISTS qv_open, qv_secret",
                    "CREATE TABLE qv_open (x INT)", "INSERT INTO qv_open VALUES (1)",
                    "CREATE TABLE qv_secret (x INT)",
                    "DROP ROLE IF EXISTS " + ROLE, "CREATE ROLE " + ROLE,
                    "GRANT SELECT ON qv_open TO " + ROLE);
            int open = session().run(c, source(DbType.POSTGRESQL), "hajkim", () -> {
                int n = count(c, "qv_open");
                try (Statement s = c.createStatement()) {
                    // 권한 오류는 트랜잭션을 깨므로 savepoint 안에서 본다.
                    s.execute("SAVEPOINT probe");
                    assertThatThrownBy(() -> count(c, "qv_secret")).isInstanceOf(SQLException.class);
                    s.execute("ROLLBACK TO SAVEPOINT probe");
                }
                return n;
            });
            assertThat(open).isEqualTo(1);
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT current_user")) {
                rs.next();
                assertThat(rs.getString(1)).isEqualTo("testuser");
            }
        }
    }

    // ── Db2 ──

    @Test
    @DisplayName("Db2: SET SESSION_USER 로 좁히고 SYSTEM_USER 로 되돌린다")
    void db2NarrowsAndRestores() throws Exception {
        String host = System.getenv().getOrDefault("DIALECT_DB2_HOST", System.getProperty("dialect.db2.host", "db2"));
        assumeTrue(host != null && !host.isBlank(), "Db2 leg 를 뺐다");
        try (Connection c = DriverManager.getConnection("jdbc:db2://" + host + ":50000/probedb", "db2inst1", "probe_pw")) {
            try (Statement s = c.createStatement()) {
                for (String drop : new String[]{"DROP TABLE DB2INST1.QV_OPEN", "DROP TABLE DB2INST1.QV_SECRET"}) {
                    try {
                        s.execute(drop);
                    } catch (SQLException ignore) {
                        // 처음 도는 서버에는 없다
                    }
                }
            }
            run(c,
                    "CREATE TABLE DB2INST1.QV_OPEN (X INT)", "INSERT INTO DB2INST1.QV_OPEN VALUES (1)",
                    "CREATE TABLE DB2INST1.QV_SECRET (X INT)",
                    "GRANT SELECT ON DB2INST1.QV_OPEN TO USER QV_HAJKIM",
                    "GRANT SETSESSIONUSER ON USER QV_HAJKIM TO USER DB2INST1");
            int open = session().run(c, source(DbType.DB2), "hajkim", () -> {
                assertThatThrownBy(() -> count(c, "DB2INST1.QV_SECRET")).isInstanceOf(SQLException.class);
                return count(c, "DB2INST1.QV_OPEN");
            });
            assertThat(open).isEqualTo(1);
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("VALUES SESSION_USER")) {
                rs.next();
                assertThat(rs.getString(1).strip()).isEqualToIgnoringCase("db2inst1");
            }
        }
    }
}
