package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Purpose: invariant — 야간 실측의 safe/timeout 라벨은 실행시간과 그 DB Source 의 임계로 정해진다. 임계를 넘기고도
 * 끊기지 않고 끝난 실행은 timeout 이라, 승격 표본이면 SAFE 로 오르지 않고 재검증 표본이면 강등된다. 그 관측은 캡에
 * 막힌 것(capped)이 아니라 실제 소요로 남아, 임계를 올리면 safe 로 다시 파생된다.
 *
 * <p>커넥션은 가짜다 — 문장이 임계보다 오래 걸리고 아무 예외 없이 끝난다(setQueryTimeout 이 fetch 를 덮지 않는 실물과
 * 같은 모양). 실행기와 야간 루프는 실물이다.
 *
 * Rule: YJ-Q014, YJ-Q019
 */
class QueryGuardNightlyDerivedLabelTest {

    private static final long CONN_ID = 9_301L;
    private static final long SQL_ID = 41L;
    private static final String SQL = "SELECT 1";
    private static final int THRESHOLD_MS = 50;
    private static final long RUN_MS = 150L;

    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private QueryGuardPoolCycleService cycle;

    @BeforeEach
    void setUp() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.createStatement()).thenAnswer(inv -> {
            Statement stmt = mock(Statement.class);
            when(stmt.execute(anyString())).thenAnswer(call -> {
                Thread.sleep(RUN_MS);
                return false;
            });
            return stmt;
        });
        HikariDataSource executeDataSource = mock(HikariDataSource.class);
        when(executeDataSource.getConnection()).thenReturn(connection);
        QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
        when(factory.getOrCreate(any())).thenReturn(executeDataSource);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(THRESHOLD_MS);
        when(resolver.nightlyPoolBatchSize()).thenReturn(10);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        when(executeAs.current(any())).thenReturn(ExecuteAsSettingDto.OFF);

        QueryGuardExecuteService executor = new QueryGuardExecuteService(factory,
                stored(conn), resolver, new JdbcSubjectSession(executeAs), mock(BigQueryService.class));
        // @Value 가 없는 단위 테스트라 0 — 그대로면 hard-cap 이 즉시 발화해 실행이 끊긴 것으로 끝난다.
        ReflectionTestUtils.setField(executor, "hardCapBufferMs", 5_000L);

        QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn("curator");
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
        cycle = new QueryGuardPoolCycleService(executor, PhysicalSqlGateways.passthrough(), lifecycle, resolver,
                measurementOperator, mock(QueryGuardSafePoolResyncService.class));
    }

    @Test
    @DisplayName("임계를 넘기고 끝난 candidate 는 SAFE 로 오르지 않고 timeout 으로 기록된다")
    void candidatePastThresholdIsNotPromoted() {
        QueryGuardSql candidate = row(QueryGuardSqlState.CANDIDATE);
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(List.of(candidate));

        QueryGuardPoolCycleService.StageOutcome out = cycle.promoteCandidatesForConnection(conn, null);

        assertThat(out.count()).isZero();
        verify(lifecycle).recordExecution(eq(SQL_ID), eq(QueryGuardExecutionSource.NIGHTLY), any(), eq(true), eq(false));
        verify(lifecycle).blockOnNightlyTimeout(eq(candidate), any(), anyBoolean());
        verify(lifecycle, never()).promoteToSafe(any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("재검증에서 임계를 넘기고 끝난 SAFE 항목은 강등된다")
    void safeItemPastThresholdIsDemoted() {
        QueryGuardSql safe = row(QueryGuardSqlState.SAFE);
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(List.of(safe));

        QueryGuardPoolCycleService.StageOutcome out = cycle.revalidateConnection(conn, null);

        assertThat(out.count()).isEqualTo(1);
        verify(lifecycle).recordExecution(eq(SQL_ID), eq(QueryGuardExecutionSource.NIGHTLY), any(), eq(true), eq(false));
        verify(lifecycle).demoteOnTimeout(eq(safe), any(), anyBoolean());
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
