package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;

/**
 * Purpose: property — 야간 pool 단계는 항목마다 safe pool 전량을 다시 적재하지 않는다. 표본이 몇 건이든 그 DbSource 의
 * 전이는 건별 재동기 없이 걸리고, 단계 끝에 재동기가 한 번 걸린다. 바뀐 것이 없으면 걸리지 않는다.
 */
class QueryGuardNightlyPoolResyncCountTest {

    private static final long CONN_ID = 9_401L;
    private static final String SQL = "SELECT 1";

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSafePoolResyncService poolResync = mock(QueryGuardSafePoolResyncService.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    /** 실물을 감싼다 — 취소 구간({@code openScope})은 실행기 자신의 상태라 대역이 흉내 내면 루프가 NPE 로 끝난다. */
    private final QueryGuardExecuteService executeService = spy(new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class),
            mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class),
            mock(JdbcSubjectSession.class), mock(BigQueryService.class)));
    private final QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
    private QueryGuardPoolCycleService cycle;

    @BeforeEach
    void setUp() {
        when(settingsResolver.nightlyPoolBatchSize()).thenReturn(10);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn("curator");
        when(lifecycle.readSql(anyLong())).thenReturn(SQL);
        cycle = new QueryGuardPoolCycleService(executeService, PhysicalSqlGateways.passthrough(), lifecycle,
                settingsResolver, measurementOperator, poolResync);
    }

    @Test
    @DisplayName("승격 표본 3건이 모두 오르면 건별 재동기 없이 단계 끝에 한 번만 재동기한다")
    void promotingManyResyncsOnce() {
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(candidates(3));
        doReturn(MeasuredRun.measured(false, false, 10L)).when(executeService).executeMeasured(any(), any(), any());

        QueryGuardPoolCycleService.StageOutcome out = cycle.promoteCandidatesForConnection(conn, null);

        assertThat(out.count()).isEqualTo(3);
        verify(lifecycle, times(3)).promoteToSafe(any(), any(), eq(false));
        verify(poolResync, times(1)).scheduleSafePoolResync(CONN_ID);
    }

    @Test
    @DisplayName("재검증 표본 3건이 모두 강등되면 건별 재동기 없이 단계 끝에 한 번만 재동기한다")
    void demotingManyResyncsOnce() {
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(candidates(3));
        doReturn(MeasuredRun.measured(true, true, 30_000L)).when(executeService).executeMeasured(any(), any(), any());

        cycle.revalidateConnection(conn, null);

        verify(lifecycle, times(3)).demoteOnTimeout(any(), any(), eq(false));
        verify(poolResync, times(1)).scheduleSafePoolResync(CONN_ID);
    }

    @Test
    @DisplayName("승격 표본이 timeout 으로 차단만 돼도 pool 이 바뀌었으니 한 번 재동기한다")
    void blockingOnlyStillResyncsOnce() {
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(candidates(2));
        doReturn(MeasuredRun.measured(true, true, 30_000L)).when(executeService).executeMeasured(any(), any(), any());

        cycle.promoteCandidatesForConnection(conn, null);

        verify(lifecycle, times(2)).blockOnNightlyTimeout(any(), any(), eq(false));
        verify(poolResync, times(1)).scheduleSafePoolResync(CONN_ID);
    }

    @Test
    @DisplayName("전이가 하나도 없는 단계는 재동기를 걸지 않는다")
    void noTransitionNoResync() {
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(candidates(2));
        doReturn(MeasuredRun.measured(false, false, 10L)).when(executeService).executeMeasured(any(), any(), any());

        cycle.revalidateConnection(conn, null);

        verify(poolResync, never()).scheduleSafePoolResync(anyLong());
    }

    @Test
    @DisplayName("창 도달로 중간에 멈춰도 그때까지 건 전이는 재동기 한 번으로 반영한다")
    void stoppedMidwayStillResyncs() {
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(candidates(3));
        doReturn(MeasuredRun.measured(false, false, 10L)).when(executeService).executeMeasured(any(), any(), any());
        int[] checks = {0};

        QueryGuardPoolCycleService.StageOutcome out = cycle.promoteCandidatesForConnection(conn, () -> ++checks[0] > 2);

        assertThat(out.stopped()).isTrue();
        verify(lifecycle, times(2)).promoteToSafe(any(), any(), eq(false));
        verify(poolResync, times(1)).scheduleSafePoolResync(CONN_ID);
    }

    private static List<QueryGuardSql> candidates(int n) {
        return LongStream.rangeClosed(1, n)
                .mapToObj(id -> QueryGuardSql.builder()
                        .id(id).dbConnectionId(CONN_ID).sqlHash("h" + id).state(QueryGuardSqlState.CANDIDATE)
                        .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                        .build())
                .toList();
    }
}
