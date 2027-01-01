package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Purpose: invariant — <b>Execute as subject 를 켠 직결 연결에서는 야간 실측 문장도 전환 없이는 나가지
 * 않는다.</b> 실측은 공용 실행기가 아니라 격리 풀로 돌지만, 풀이 다른 것과 session 신원이 다른 것은
 * 별개다: 켜진 연결이면 담당자로 session 을 바꾼 뒤에만 측정 문장이 나가고, 전환이 거부되면 문장은
 * 나가지 않으며 그 거부는 측정 결과(강등·건너뛰기 근거)가 아니라 그 밤의 실측을 멈추는 신호다. 꺼진
 * 연결은 종전과 같다.
 *
 * <p>커넥션은 가짜다 — 실행된 문장을 순서대로 기록하고 autoCommit·rollback 을 관측한다. 전환 문장
 * 자체의 처분은 {@code JdbcSubjectSessionTest} 가 잠그고, 여기서 잠그는 것은 <b>실측 실행기가 그 자리를
 * 지난다</b>는 사실이다.
 *
 * Rule: SX-I10, YJ-Q030
 */
class QueryGuardMeasurementSubjectSwitchTest {

    private static final long CONN_ID = 7L;
    private static final long SQL_ID = 31L;
    private static final String SQL = "SELECT 1";
    private static final String OPERATOR = "curator";

    /** 실행된 SQL 과 session 상태를 기록하는 커넥션 대역. */
    private static final class FakeConnection {
        final Connection connection = mock(Connection.class);
        final List<String> executed = new ArrayList<>();
        boolean autoCommit = true;
        int rollbacks;
        /** 이 문장이 오면 DB 가 거부한다. */
        String rejects;

        FakeConnection() {
            try {
                when(connection.getAutoCommit()).thenAnswer(inv -> autoCommit);
                lenient().doAnswer(inv -> { autoCommit = inv.getArgument(0); return null; })
                        .when(connection).setAutoCommit(any(Boolean.class));
                lenient().doAnswer(inv -> { rollbacks++; return null; }).when(connection).rollback();
                when(connection.createStatement()).thenAnswer(inv -> {
                    Statement stmt = mock(Statement.class);
                    when(stmt.execute(anyString())).thenAnswer(call -> {
                        String sql = call.getArgument(0);
                        if (sql.equals(rejects)) {
                            throw new SQLException("permission denied to set role");
                        }
                        executed.add(sql);
                        return false;
                    });
                    return stmt;
                });
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private final FakeConnection fake = new FakeConnection();
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);

    /** 격리 풀이 위 가짜 커넥션을 내주는 실측 실행기 — 전환 자리는 실물이다. */
    private QueryGuardExecuteService executor(boolean executeAsEnabled, String role) throws SQLException {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(executeAsEnabled
                ? new ExecuteAsSettingDto(true, "{{userId}}", false) : ExecuteAsSettingDto.OFF);
        lenient().when(settings.roleNameFor(any(), any())).thenReturn(role);

        HikariDataSource executeDataSource = mock(HikariDataSource.class);
        when(executeDataSource.getConnection()).thenReturn(fake.connection);
        QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
        when(factory.getOrCreate(any())).thenReturn(executeDataSource);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(1_000);

        QueryGuardExecuteService service = new QueryGuardExecuteService(factory,
                stored(conn), resolver, new JdbcSubjectSession(settings), mock(BigQueryService.class));
        // @Value 가 없는 단위 테스트라 0 — 그대로면 hard-cap 이 즉시 발화해 모든 실행이 abort 로 끝난다.
        ReflectionTestUtils.setField(service, "hardCapBufferMs", 5_000L);
        return service;
    }

    private ExecutableSql gated() {
        return PhysicalSqlGateways.passthrough().unshaped(SQL, conn, "실측 — 재는 것은 실행 시간이다", OPERATOR);
    }

    @Test
    @DisplayName("켜진 연결 — 담당자로 session 을 바꾼 뒤에 측정 문장이 나가고, 끝나면 되돌린다")
    void switchPrecedesTheMeasuredStatement() throws Exception {
        MeasuredRun run = executor(true, OPERATOR).executeMeasured(conn, gated(), OPERATOR);

        assertThat(run.isError()).as(run.error()).isFalse();
        assertThat(run.refused()).isFalse();
        assertThat(fake.executed).containsExactly("SET LOCAL ROLE \"" + OPERATOR + "\"", SQL);
        assertThat(fake.rollbacks).isEqualTo(1);
        assertThat(fake.autoCommit).as("격리 풀로 돌아가기 전에 autoCommit 이 원래대로").isTrue();
    }

    @Test
    @DisplayName("DB 가 전환을 거부하면 측정 문장은 나가지 않고, 결과는 측정 실패가 아니라 거부다")
    void refusedSwitchDoesNotRunTheStatement() throws Exception {
        fake.rejects = "SET LOCAL ROLE \"nobody\"";

        MeasuredRun run = executor(true, "nobody").executeMeasured(conn, gated(), "nobody");

        assertThat(run.refused()).isTrue();
        assertThat(run.error()).contains("permission denied to set role");
        assertThat(fake.executed).isEmpty();
    }

    @Test
    @DisplayName("꺼진 연결은 종전과 같다 — session 을 건드리지 않고 측정 문장만 나간다")
    void offConnectionMeasuresUntouched() throws Exception {
        MeasuredRun run = executor(false, null).executeMeasured(conn, gated(), OPERATOR);

        assertThat(run.isError()).as(run.error()).isFalse();
        assertThat(fake.executed).containsExactly(SQL);
        assertThat(fake.rollbacks).isZero();
        assertThat(fake.autoCommit).isTrue();
    }

    @Test
    @DisplayName("야간 cycle 은 전환 거부를 일시 오류처럼 건너뛰지 않는다 — 그 연결만 멈추고 사유를 남기며 아무것도 기록하지 않는다")
    void nightlyCycleHaltsOnlyThatConnectionOnRefusedSwitch() throws Exception {
        fake.rejects = "SET LOCAL ROLE \"" + OPERATOR + "\"";
        QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
        when(lifecycle.revalidationSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(QueryGuardSqlState.SAFE), row(QueryGuardSqlState.SAFE)));
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
        AtomicBoolean recorded = new AtomicBoolean(false);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenAnswer(inv -> { recorded.set(true); return null; });
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.nightlyPoolBatchSize()).thenReturn(10);
        QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn(OPERATOR);
        QueryGuardPoolCycleService cycle = new QueryGuardPoolCycleService(executor(true, OPERATOR),
                PhysicalSqlGateways.passthrough(), lifecycle, resolver, measurementOperator,
                mock(QueryGuardSafePoolResyncService.class));

        QueryGuardPoolCycleService.StageOutcome out = cycle.revalidateConnection(conn, null);

        assertThat(out.stopped()).as("단계 전체는 멈추지 않는다 — 다음 연결로 넘어간다").isFalse();
        assertThat(out.haltReason()).as("멈춘 사유는 지표에 실린다").isNotBlank();
        assertThat(out.count()).as("거부는 강등 근거가 아니다").isZero();
        assertThat(recorded).as("나가지 않은 문장의 실측은 없다").isFalse();
        assertThat(fake.executed).isEmpty();
    }

    @Test
    @DisplayName("담당자가 없는 연결도 그 연결만 사유와 함께 멈춘다 — 표본은 건드리지 않는다")
    void connectionWithoutOperatorHaltsOnlyItself() throws Exception {
        QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
        when(measurementOperator.rejectionFor(CONN_ID)).thenReturn("담당자가 지정되지 않았다");
        QueryGuardPoolCycleService cycle = new QueryGuardPoolCycleService(executor(true, OPERATOR),
                PhysicalSqlGateways.passthrough(), lifecycle, resolver, measurementOperator,
                mock(QueryGuardSafePoolResyncService.class));

        QueryGuardPoolCycleService.StageOutcome out = cycle.promoteCandidatesForConnection(conn, null);

        assertThat(out.stopped()).as("단계 전체는 멈추지 않는다").isFalse();
        assertThat(out.haltReason()).isEqualTo("담당자가 지정되지 않았다");
        assertThat(fake.executed).isEmpty();
    }

    private static QueryGuardSql row(QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(SQL_ID).dbConnectionId(CONN_ID).sqlHash("h").state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }

    /** 실행기는 문장을 보내기 전에 저장된 DB Source 를 다시 읽는다 — 그 자리가 이 conn 을 돌려준다. */
    private static DbSourceRepository stored(DbSource conn) {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(conn.getId())).thenReturn(Optional.of(conn));
        return repository;
    }
}
