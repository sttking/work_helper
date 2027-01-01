package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;

/**
 * Purpose: invariant — <b>직결에서 주체로 실행하기로 한 연결은 전환 없이는 나가지 않는다.</b>
 * 연결이 켜져 있으면 본문(문장 실행)은 session 신원이 그 주체로 바뀐 뒤에만 돌고, 전환에 실패하면 돌지
 * 않으며, 되돌리지 못한 session 은 풀로 돌아가지 않는다(abort). 켜지 않은 연결은 종전과 같다.
 *
 * <p>커넥션은 가짜다 — 실행된 문장을 순서대로 기록하고, autoCommit·rollback·abort 를 관측한다. 방언
 * 문장의 실제 가용성은 여기서 보지 않는다(그건 실물 배포가 닫는다). 여기서 잠그는 것은 <b>순서와
 * 처분</b>이다.
 *
 * Rule: SX-C2, SX-I10
 */
class JdbcSubjectSessionTest {

    /** 실행된 SQL 과 session 상태를 기록하는 커넥션 대역. */
    private static final class FakeConnection {
        final Connection connection = mock(Connection.class);
        final List<String> executed = new ArrayList<>();
        boolean autoCommit = true;
        int rollbacks;
        final AtomicBoolean aborted = new AtomicBoolean(false);
        /** 이 문장이 오면 DB 가 거부한다. */
        String rejects;
        /** 되돌림 문장이 실패해야 하는가. */
        boolean revertFails;
        /** 조회 문장 → 첫 행의 값들. 없는 조회는 0행이다. */
        final java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        /** SHOW GRANTS 가 돌려줄 줄들. */
        final List<String> grants = new ArrayList<>();

        FakeConnection() throws SQLException {
            when(connection.getAutoCommit()).thenAnswer(inv -> autoCommit);
            lenient().doAnswer(inv -> { autoCommit = inv.getArgument(0); return null; })
                    .when(connection).setAutoCommit(any(Boolean.class));
            lenient().doAnswer(inv -> { rollbacks++; return null; }).when(connection).rollback();
            lenient().doAnswer(inv -> { aborted.set(true); return null; }).when(connection).abort(any());
            when(connection.createStatement()).thenAnswer(inv -> {
                Statement stmt = mock(Statement.class);
                when(stmt.execute(anyString())).thenAnswer(call -> {
                    String sql = call.getArgument(0);
                    if (sql.equals(rejects)) {
                        throw new SQLException("permission denied to set role");
                    }
                    if (revertFails && sql.equals("REVERT")) {
                        throw new SQLException("cannot revert");
                    }
                    executed.add(sql);
                    return false;
                });
                lenient().when(stmt.executeQuery(anyString())).thenAnswer(call -> {
                    String sql = call.getArgument(0);
                    executed.add(sql);
                    List<String[]> result = new ArrayList<>();
                    if (sql.startsWith("SHOW GRANTS")) {
                        grants.forEach(g -> result.add(new String[]{g}));
                    } else if (rows.containsKey(sql)) {
                        result.add(rows.get(sql));
                    }
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    int[] at = {-1};
                    when(rs.next()).thenAnswer(n -> ++at[0] < result.size());
                    lenient().when(rs.getString(any(Integer.class)))
                            .thenAnswer(g -> result.get(at[0])[(int) g.getArgument(0) - 1]);
                    return rs;
                });
                return stmt;
            });
        }
    }

    private static DbSource jdbc(DbType type) {
        return DbSource.builder().id(7L).dbType(type).connectionType(ConnectionType.JDBC).build();
    }

    private static JdbcSubjectSession session(boolean enabled, String roleOrNull) {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(enabled
                ? new ExecuteAsSettingDto(true, "{{userId}}", false) : ExecuteAsSettingDto.OFF);
        if (roleOrNull != null) {
            lenient().when(settings.roleNameFor(any(), any())).thenReturn(roleOrNull);
        } else {
            lenient().when(settings.roleNameFor(any(), any())).thenThrow(
                    new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED,
                            "실행 주체가 비어 있어 실행하지 않았습니다"));
        }
        return new JdbcSubjectSession(settings);
    }

    @Test
    @DisplayName("켜지 않은 연결은 session 을 건드리지 않고 본문이 그대로 돈다")
    void offConnectionRunsBodyUntouched() throws Exception {
        FakeConnection fake = new FakeConnection();
        String out = session(false, null).run(fake.connection, jdbc(DbType.MYSQL), "hajkim", () -> "ran");
        assertThat(out).isEqualTo("ran");
        assertThat(fake.executed).isEmpty();
        assertThat(fake.autoCommit).isTrue();
        assertThat(fake.rollbacks).isZero();
    }

    @Test
    @DisplayName("PostgreSQL — 트랜잭션 안에서 SET LOCAL ROLE 뒤에 본문이 돌고, rollback 이 되돌림이며 autoCommit 이 복구된다")
    void postgresSwitchesInsideTransaction() throws Exception {
        FakeConnection fake = new FakeConnection();
        List<Boolean> autoCommitDuringBody = new ArrayList<>();
        String out = session(true, "hajkim@daquv.com").run(fake.connection, jdbc(DbType.POSTGRESQL), "x", () -> {
            autoCommitDuringBody.add(fake.autoCommit);
            return "ran";
        });
        assertThat(out).isEqualTo("ran");
        assertThat(fake.executed).containsExactly("SET LOCAL ROLE \"hajkim@daquv.com\"");
        assertThat(autoCommitDuringBody).containsExactly(false);
        assertThat(fake.rollbacks).isEqualTo(1);
        assertThat(fake.autoCommit).as("풀로 돌아가기 전에 autoCommit 이 원래대로").isTrue();
        assertThat(fake.aborted).isFalse();
    }

    @Test
    @DisplayName("DB 가 전환을 거부하면 본문은 돌지 않고 사유가 그대로 올라간다")
    void refusedSwitchDoesNotRunBody() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.rejects = "SET LOCAL ROLE \"nobody\"";
        AtomicBoolean bodyRan = new AtomicBoolean(false);
        assertThatThrownBy(() -> session(true, "nobody").run(fake.connection, jdbc(DbType.POSTGRESQL), "x",
                () -> { bodyRan.set(true); return null; }))
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessageContaining("permission denied to set role");
        assertThat(bodyRan).isFalse();
        assertThat(fake.autoCommit).isTrue();
    }

    @Test
    @DisplayName("주체를 롤 이름으로 만들 수 없으면 session 을 만지기 전에 거부한다")
    void unresolvableSubjectRefusesBeforeTouchingSession() throws Exception {
        FakeConnection fake = new FakeConnection();
        assertThatThrownBy(() -> session(true, null).run(fake.connection, jdbc(DbType.POSTGRESQL), null,
                () -> "ran"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("실행 주체가 비어");
        assertThat(fake.executed).isEmpty();
        assertThat(fake.autoCommit).isTrue();
    }

    @Test
    @DisplayName("전환 문장이 없는 방언이 켜진 채 들어오면 연결 계정으로 계속하지 않고 거부한다")
    void unsupportedDialectRefusesInsteadOfFallingBack() throws Exception {
        FakeConnection fake = new FakeConnection();
        AtomicBoolean bodyRan = new AtomicBoolean(false);
        assertThatThrownBy(() -> session(true, "hajkim").run(fake.connection, jdbc(DbType.DUCKDB), "x",
                () -> { bodyRan.set(true); return null; }))
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessageContaining("전환할 수 없어");
        assertThat(bodyRan).isFalse();
        assertThat(fake.executed).isEmpty();
    }

    @Test
    @DisplayName("SQL Server — EXECUTE AS 뒤에 본문이 돌고, 본문이 실패해도 REVERT 는 반드시 돈다")
    void sqlServerRevertsEvenWhenBodyFails() throws Exception {
        FakeConnection fake = new FakeConnection();
        assertThatThrownBy(() -> session(true, "hajkim").run(fake.connection, jdbc(DbType.MSSQL), "x",
                () -> { throw new SQLException("boom"); }))
                .isInstanceOf(SQLException.class);
        assertThat(fake.executed).containsExactly("EXECUTE AS USER = 'hajkim'", "REVERT");
        assertThat(fake.aborted).isFalse();
    }

    @Test
    @DisplayName("되돌리지 못한 session 은 풀로 돌려보내지 않는다 — abort")
    void failedRevertAbortsTheConnection() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.revertFails = true;
        String out = session(true, "hajkim").run(fake.connection, jdbc(DbType.MSSQL), "x", () -> "ran");
        assertThat(out).as("본문 결과는 살아 있다 — 되돌림 실패는 커넥션의 문제지 결과의 문제가 아니다")
                .isEqualTo("ran");
        assertThat(fake.aborted).isTrue();
    }

    @Test
    @DisplayName("PostgreSQL — rollback 을 못 하면 남의 신원을 든 session 이라 abort 한다")
    void postgresRollbackFailureAborts() throws Exception {
        FakeConnection fake = new FakeConnection();
        doThrow(new SQLException("connection lost")).when(fake.connection).rollback();
        session(true, "hajkim").run(fake.connection, jdbc(DbType.POSTGRESQL), "x", () -> "ran");
        assertThat(fake.aborted).isTrue();
    }

    @Test
    @DisplayName("PostgreSQL — 스트리밍 커서가 먼저 autoCommit 을 껐으면 전환은 그것을 건드리지 않는다")
    void postgresLeavesCallerOwnedAutoCommitAlone() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.autoCommit = false;
        session(true, "hajkim").run(fake.connection, jdbc(DbType.POSTGRESQL), "x", () -> "ran");
        assertThat(fake.autoCommit).isFalse();
        assertThat(fake.rollbacks).isEqualTo(1);
    }

    @Test
    @DisplayName("식별자·리터럴 인용 — 안의 따옴표는 두 번 (허용 문자 검사 뒤의 둘째 겹)")
    void quoting() {
        assertThat(JdbcSubjectSession.quoteIdentifier("a\"b")).isEqualTo("\"a\"\"b\"");
        assertThat(JdbcSubjectSession.quoteLiteral("a'b")).isEqualTo("'a''b'");
    }

    @Test
    @DisplayName("MySQL 은 연결 계정에 직접 권한이 없을 때만 롤로 바꾸고, 끝나면 기본 롤로 되돌린다")
    void mysqlSwitchesRoleOnlyWithoutDirectPrivileges() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.grants.add("GRANT USAGE ON *.* TO `svc`@`%`");
        fake.grants.add("GRANT `qv_hajkim`@`%` TO `svc`@`%`");

        session(true, "qv_hajkim").run(fake.connection, jdbc(DbType.MYSQL), "hajkim", () -> "ran");

        assertThat(fake.executed).containsSubsequence(
                "SHOW GRANTS FOR CURRENT_USER()", "SET ROLE `qv_hajkim`", "SET ROLE DEFAULT");
        assertThat(fake.aborted).isFalse();
    }

    @Test
    @DisplayName("MySQL 연결 계정이 데이터 권한을 직접 들고 있으면 롤로 바꿔도 좁혀지지 않아 실행하지 않는다")
    void mysqlRefusesWhenTheAccountHoldsDirectPrivileges() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.grants.add("GRANT SELECT ON `probedb`.* TO `svc`@`%`");
        AtomicBoolean bodyRan = new AtomicBoolean(false);

        assertThatThrownBy(() -> session(true, "qv_hajkim").run(fake.connection, jdbc(DbType.MYSQL), "hajkim",
                () -> { bodyRan.set(true); return null; }))
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessageContaining("직접");
        assertThat(bodyRan).isFalse();
        assertThat(fake.executed).noneMatch(sql -> sql.startsWith("SET ROLE"));
    }

    @Test
    @DisplayName("MariaDB 는 SET ROLE DEFAULT 가 없어 바꾸기 전의 활성 롤로 되돌린다")
    void mariadbRestoresThePreviousActiveRole() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.rows.put("SELECT CURRENT_ROLE()", new String[]{null});

        session(true, "qv_hajkim").run(fake.connection, jdbc(DbType.MARIA), "hajkim", () -> "ran");

        assertThat(fake.executed).containsSubsequence("SET ROLE `qv_hajkim`", "SET ROLE NONE");
    }

    @Test
    @DisplayName("Snowflake 는 secondary 롤을 끄고 바꾼 뒤, primary 와 secondary 를 둘 다 원래대로 돌린다")
    void snowflakeTurnsOffSecondaryRolesAndRestoresBoth() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.rows.put("SELECT CURRENT_ROLE(), CURRENT_SECONDARY_ROLES()",
                new String[]{"SVC_ROLE", "{\"roles\":\"\",\"value\":\"ALL\"}"});

        session(true, "analyst").run(fake.connection, jdbc(DbType.SNOWFLAKE), "hajkim", () -> "ran");

        assertThat(fake.executed).containsSubsequence("USE SECONDARY ROLES NONE", "USE ROLE ANALYST",
                "USE ROLE \"SVC_ROLE\"", "USE SECONDARY ROLES ALL");
        assertThat(fake.aborted).isFalse();
    }

    @Test
    @DisplayName("Redshift·Db2·SAP IQ 는 각자의 문장으로 바꾸고 되돌린다")
    void sessionAuthorizationDialectsSwitchAndRevert() throws Exception {
        FakeConnection redshift = new FakeConnection();
        session(true, "hajkim").run(redshift.connection, jdbc(DbType.REDSHIFT), "hajkim", () -> "ran");
        assertThat(redshift.executed).containsExactly(
                "SET SESSION AUTHORIZATION \"hajkim\"", "RESET SESSION AUTHORIZATION");

        FakeConnection db2 = new FakeConnection();
        session(true, "hajkim").run(db2.connection, jdbc(DbType.DB2), "hajkim", () -> "ran");
        assertThat(db2.executed).containsExactly("SET SESSION_USER = HAJKIM", "SET SESSION_USER = SYSTEM_USER");

        FakeConnection iq = new FakeConnection();
        session(true, "hajkim").run(iq.connection, jdbc(DbType.SAP_IQ), "hajkim", () -> "ran");
        assertThat(iq.executed).containsExactly("SETUSER \"hajkim\"", "SETUSER");
    }

    @Test
    @DisplayName("Sybase ASE 는 원래 login 으로 set proxy 해 되돌린다")
    void sybaseRevertsToTheOriginalLogin() throws Exception {
        FakeConnection fake = new FakeConnection();
        fake.rows.put("SELECT suser_name()", new String[]{"svc"});

        session(true, "hajkim").run(fake.connection, jdbc(DbType.SYBASE), "hajkim", () -> "ran");

        assertThat(fake.executed).containsSubsequence("set proxy hajkim", "set proxy svc");
    }

    @Test
    @DisplayName("Sybase ASE — 연결 계정 login 을 되돌림 문장으로 쓸 수 없으면 바꾸기 전에 거부하고 본문은 돌지 않는다")
    void sybaseRefusesBeforeSwitchingWhenTheOriginalLoginCannotBeWritten() throws Exception {
        for (String original : new String[]{"svc$1", null}) {
            FakeConnection fake = new FakeConnection();
            fake.rows.put("SELECT suser_name()", new String[]{original});
            AtomicBoolean bodyRan = new AtomicBoolean(false);

            assertThatThrownBy(() -> session(true, "hajkim").run(fake.connection, jdbc(DbType.SYBASE), "hajkim",
                    () -> { bodyRan.set(true); return null; }))
                    .isInstanceOf(RefusedBeforeExecutionException.class)
                    .hasMessageContaining("연결 계정");
            assertThat(bodyRan).as(String.valueOf(original)).isFalse();
            assertThat(fake.executed).as(String.valueOf(original)).noneMatch(sql -> sql.startsWith("set proxy"));
        }
    }

    @Test
    @DisplayName("방언마다 바꿀 수 있는지 답하고, 못 하는 방언은 이유를 낸다")
    void everyDialectAnswers() {
        for (DbType type : DbType.values()) {
            String reason = JdbcSubjectSession.support(type);
            assertThat(reason == null || !reason.isBlank()).as(type.name()).isTrue();
        }
        assertThat(JdbcSubjectSession.support(DbType.MYSQL)).isNull();
        assertThat(JdbcSubjectSession.support(DbType.DUCKDB)).isNotNull();
    }
}
