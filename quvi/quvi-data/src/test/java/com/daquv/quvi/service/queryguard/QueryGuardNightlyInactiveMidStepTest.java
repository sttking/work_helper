package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Purpose: invariant — 야간 실측 단계 도중 운영자가 DB Source 를 비활성화하면, 단계 시작에 읽은 DB Source 가 여전히
 * 활성으로 보여도 다음 항목부터 문장이 나가지 않는다. JDBC 와 BigQuery 가 같다. 그 DB Source 만 사유와 함께 접히고
 * 단계 전체는 멈추지 않는다.
 *
 * <p>실행 경로(격리 풀·BigQuery job)는 넘겨받은 DB Source 를 보지 않는 가짜라, 저장된 상태를 다시 읽는 자리만이
 * 문장을 막을 수 있다. 실행기와 야간 루프는 실물이다.
 *
 * Rule: DB-I6
 */
class QueryGuardNightlyInactiveMidStepTest {

    private static final long CONN_ID = 9_411L;
    private static final String SQL = "SELECT 1";
    private static final String OPERATOR = "curator";

    /** 첫 문장이 나가는 동안 운영자가 비활성화한다 — 저장된 행만 바뀌고 루프가 쥔 snapshot 은 활성 그대로다. */
    private final AtomicBoolean deactivated = new AtomicBoolean(false);
    private final AtomicInteger sent = new AtomicInteger();

    @Test
    @DisplayName("JDBC — 단계 도중 비활성화된 DB Source 로는 다음 항목의 문장이 나가지 않는다")
    void jdbcStopsAtTheNextItem() throws SQLException {
        DbSource snapshot = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
        Connection connection = mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.createStatement()).thenAnswer(inv -> {
            Statement stmt = mock(Statement.class);
            when(stmt.execute(anyString())).thenAnswer(call -> {
                sent.incrementAndGet();
                deactivated.set(true);
                return false;
            });
            return stmt;
        });
        HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
        when(factory.getOrCreate(any())).thenReturn(dataSource);

        QueryGuardPoolCycleService.StageOutcome out =
                cycle(executor(snapshot, factory, mock(BigQueryService.class))).revalidateConnection(snapshot, null);

        assertThat(sent).as("비활성화 뒤의 항목은 나가지 않는다").hasValue(1);
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.haltReason()).isEqualTo(ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
        assertThat(out.stopped()).as("단계 전체는 멈추지 않는다 — 다음 DB Source 로 넘어간다").isFalse();
    }

    @Test
    @DisplayName("BigQuery — 단계 도중 비활성화된 DB Source 로는 다음 항목의 job 이 나가지 않는다")
    void bigQueryStopsAtTheNextItem() {
        DbSource snapshot = DbSource.builder()
                .id(CONN_ID).dbType(DbType.BIGQUERY).databaseName("proj").status("ACTIVE").build();
        BigQueryService bigQuery = mock(BigQueryService.class);
        when(bigQuery.measure(any(), any(), anyLong(), anyLong(), any())).thenAnswer(inv -> {
            sent.incrementAndGet();
            deactivated.set(true);
            return new BigQueryService.Measured(false, 10L, null, false);
        });

        QueryGuardPoolCycleService.StageOutcome out =
                cycle(executor(snapshot, mock(QueryGuardExecuteDataSourceFactory.class), bigQuery))
                        .promoteCandidatesForConnection(snapshot, null);

        assertThat(sent).as("비활성화 뒤의 항목은 나가지 않는다").hasValue(1);
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.haltReason()).isEqualTo(ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
        assertThat(out.stopped()).isFalse();
    }

    private QueryGuardExecuteService executor(DbSource snapshot, QueryGuardExecuteDataSourceFactory factory,
                                              BigQueryService bigQuery) {
        DbSource inactive = DbSource.builder()
                .id(snapshot.getId()).dbType(snapshot.getDbType()).status("INACTIVE").build();
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(CONN_ID))
                .thenAnswer(inv -> Optional.of(deactivated.get() ? inactive : snapshot));
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(1_000);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        when(executeAs.current(any())).thenReturn(ExecuteAsSettingDto.OFF);

        QueryGuardExecuteService executor = new QueryGuardExecuteService(factory,
                repository, resolver, new JdbcSubjectSession(executeAs), bigQuery);
        // @Value 가 없는 단위 테스트라 0 — 그대로면 hard-cap 이 즉시 발화해 실행이 끊긴 것으로 끝난다.
        ReflectionTestUtils.setField(executor, "hardCapBufferMs", 5_000L);
        return executor;
    }

    private static QueryGuardPoolCycleService cycle(QueryGuardExecuteService executor) {
        QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
        List<QueryGuardSql> sample = List.of(row(51L, QueryGuardSqlState.SAFE), row(52L, QueryGuardSqlState.SAFE));
        List<QueryGuardSql> candidates =
                List.of(row(51L, QueryGuardSqlState.CANDIDATE), row(52L, QueryGuardSqlState.CANDIDATE));
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(sample);
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(candidates);
        when(lifecycle.readSql(anyLong())).thenReturn(SQL);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.nightlyPoolBatchSize()).thenReturn(10);
        QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn(OPERATOR);
        return new QueryGuardPoolCycleService(executor, PhysicalSqlGateways.passthrough(), lifecycle, resolver,
                measurementOperator, mock(QueryGuardSafePoolResyncService.class));
    }

    private static QueryGuardSql row(long id, QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(id).dbConnectionId(CONN_ID).sqlHash("h" + id).state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }
}
