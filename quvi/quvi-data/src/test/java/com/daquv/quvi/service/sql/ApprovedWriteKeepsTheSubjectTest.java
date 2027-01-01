package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;

/**
 * Purpose: invariant — an approved write on a connection with Execute as subject on never runs a statement that ends
 * the transaction or switches the session identity, because what follows it would run under the connection account
 * instead of the subject. Nothing of the write runs when one statement is refused; a connection with it off is
 * unchanged.
 *
 * Rule: SX-I10
 */
class ApprovedWriteKeepsTheSubjectTest {

    private static final DbSource SOURCE = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).build();

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private JdbcTemplateResolver resolver;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:h2:mem:write-subject-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "", true);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE orders (id INT PRIMARY KEY, status VARCHAR(10))");
        jdbc.execute("INSERT INTO orders VALUES (1, 'open')");
        resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(jdbc);
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private SqlExecutor executor(JdbcSubjectSession session) {
        return new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class),
                mock(ProxyService.class), session, 0, 0);
    }

    private static JdbcSubjectSession on() {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(new ExecuteAsSettingDto(true, "{{userId}}", false));
        return new JdbcSubjectSession(settings);
    }

    @Test
    void aWriteHoldingATransactionEndIsRefusedBeforeAnyStatementRuns() {
        SqlExecutor executor = executor(on());
        try {
            assertThatThrownBy(() -> executor.executeWrites(List.of(
                    ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed'"),
                    ExecutableSqlFixtures.of("COMMIT"),
                    ExecutableSqlFixtures.of("DELETE FROM orders")), SOURCE, "user1", Exemption.because("test")))
                    .isInstanceOf(ExecuteAsRefusedException.class);
        } finally {
            executor.shutdownWatchdog();
        }
        assertThat(jdbc.queryForList("SELECT status FROM orders", String.class)).containsExactly("open");
    }

    @Test
    void aConnectionWithItOffStillRunsTheSameStatements() {
        SqlExecutor executor = executor(JdbcSubjectSessions.off());
        try {
            SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                    ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed'"),
                    ExecutableSqlFixtures.of("COMMIT")), SOURCE, "user1", Exemption.because("test"));
            assertThat(run.committed()).isTrue();
        } finally {
            executor.shutdownWatchdog();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "COMMIT", "commit work", "ROLLBACK", "BEGIN", "START TRANSACTION", "SAVEPOINT s1", "RELEASE SAVEPOINT s1",
            "END", "/* note */ COMMIT",
            "RESET ROLE", "RESET SESSION AUTHORIZATION", "DISCARD ALL", "SET LOCAL ROLE admin", "SET ROLE NONE",
            "SET SESSION AUTHORIZATION postgres", "SET ROLE ALL", "REVERT", "EXECUTE AS USER = 'x'",
            "EXEC AS LOGIN = 'x'", "SETUSER", "USE ROLE accountadmin", "USE SECONDARY ROLES ALL",
            "SET SESSION_USER = SYSTEM_USER", "set proxy sa",
            // 같은 전환의 다른 표기
            "SET LOCAL \"role\" = 'user2'", "SET \"role\" TO user2", "SET LOCAL \"session_authorization\" = user2",
            "SET LOCAL U&\"\\0072ole\" = 'user2'", "SET LOCAL u&\"!0072ole\" UESCAPE '!' = 'user2'",
            "SET/**/LOCAL/* x */role/**/=/**/'user2'", "sEt lOcAl RoLe user2",
            "SELECT set_config('role', 'user2', true)", "SELECT pg_catalog.\"set_config\"('role', 'user2', true)",
            "INSERT INTO orders SELECT 2, SET_CONFIG ('role', 'user2', true)",
            "WITH s AS (SELECT set_config('role', 'user2', true)) UPDATE orders SET status = 'x' FROM s",
            "UPDATE pg_settings SET setting = 'user2' WHERE name = 'role'",
            "UPDATE \"pg_catalog\".\"pg_settings\" SET setting = 'user2' WHERE name = 'role'",
            "CREATE VIEW v AS SELECT * FROM pg_settings",
            "INSERT INTO orders SELECT 2, query_to_xml('select set_config(1)', true, true, '')",
            "SELECT ts_stat('select set_config(1)')",
            "UPDATE orders SET status = 'x'; SET LOCAL \"role\" = 'user2'; DELETE FROM orders",
            // 안을 읽을 수 없는 코드
            "DO $$ BEGIN SET LOCAL ROLE user2; END $$", "CALL switch()", "PREPARE p AS SET ROLE user2", "EXECUTE p",
            "CREATE FUNCTION f() RETURNS void LANGUAGE plpgsql AS $$ BEGIN SET LOCAL ROLE user2; END $$",
            "CREATE OR REPLACE PROCEDURE f() LANGUAGE sql AS 'SET ROLE user2'",
            "CREATE TRIGGER t BEFORE INSERT ON orders FOR EACH ROW EXECUTE FUNCTION f()",
            "CREATE RULE r AS ON INSERT TO orders DO ALSO SELECT f()", "CREATE EXTENSION dblink",
            // 뒤 session 의 신원을 바꾸는 설정, 모르는 설정과 모르는 문장
            "ALTER ROLE user1 SET role = 'user2'", "ALTER DATABASE app SET \"role\" = 'user2'",
            "ALTER SYSTEM SET \"role\" = 'user2'", "SET unknown_setting = 1", "FROB orders"})
    void controlStatementsAreRecognised(String sql) {
        assertThat(WriteBreakdown.controlsSession(sql, "postgres")).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "tsql|INSERT INTO t VALUES (1) REVERT",
            "tsql|SET NOCOUNT ON EXECUTE AS USER = 'user2'",
            "tsql|INSERT INTO t EXEC('REVERT')",
            "tsql|EXEC sp_setapprole 'app', 'x'",
            "tsql|SET [role] = 1",
            "oracle|BEGIN dbms_session.set_role('X'); END;",
            "oracle|ALTER SESSION SET \"ROLE\" = X",
            "mysql|SET ROLE `user2`",
            "mysql|SET @a = 1, `role` = 2",
            "snowflake|USE ROLE IDENTIFIER('X')"})
    void controlIsRecognisedInOtherDialects(String dialect, String sql) {
        assertThat(WriteBreakdown.controlsSession(sql, dialect)).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "tsql|SET NOCOUNT ON", "tsql|INSERT INTO [t] ([role]) VALUES (1)", "oracle|ALTER SESSION SET CURRENT_SCHEMA = APP",
            "mysql|REPLACE INTO t VALUES (1)", "mysql|SET foreign_key_checks = 0", "snowflake|USE SCHEMA app"})
    void ordinaryWritesAreNotControlInOtherDialects(String dialect, String sql) {
        assertThat(WriteBreakdown.controlsSession(sql, dialect)).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "UPDATE orders SET status = 'closed' WHERE id = 1",
            "INSERT INTO orders VALUES (2, 'role')",
            "DELETE FROM orders",
            "SET search_path TO app",
            "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE",
            "USE sales",
            "ALTER TABLE orders ADD COLUMN note VARCHAR(10)",
            "CREATE ROLE reader",
            "SET LOCAL statement_timeout = 1000",
            "SET search_path = app, public",
            "UPDATE orders SET status = 'SET ROLE user2'",
            "UPDATE staff SET role = 'lead', \"role\" = 'lead' WHERE id = 1",
            "INSERT INTO staff (id, role) VALUES (1, 'x') ON CONFLICT (id) DO UPDATE SET role = excluded.role",
            "ALTER TABLE staff ADD COLUMN role TEXT",
            "ALTER TABLE staff RENAME COLUMN role TO duty",
            "CREATE TABLE t (id INT PRIMARY KEY, role TEXT DEFAULT 'x')",
            "CREATE TABLE t AS SELECT * FROM orders",
            "CREATE INDEX i ON orders (status)",
            "CREATE MATERIALIZED VIEW m AS SELECT * FROM orders",
            "DROP FUNCTION f()",
            "TRUNCATE orders",
            "GRANT SELECT ON orders TO user2",
            "GRANT EXECUTE ON FUNCTION f() TO user2",
            "COMMENT ON TABLE orders IS 'x'",
            "SELECT nextval('s')",
            "SELECT * FROM orders FOR UPDATE",
            "WITH d AS (DELETE FROM orders RETURNING *) INSERT INTO old SELECT * FROM d",
            "REFRESH MATERIALIZED VIEW m"})
    void ordinaryWritesAreNotControl(String sql) {
        assertThat(WriteBreakdown.controlsSession(sql, "postgres")).isFalse();
    }
}
