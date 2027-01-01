package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;

/**
 * Purpose: invariant — 재검증·승격의 건수 0 은 "재고 바뀐 것이 없다"와 "하나도 못 쟀다"를 같은 값으로 내지 않는다.
 * 실측 오류·예외·관문 제외로 fail-open 한 항목은 실측 없이 넘긴 건수로 따로 세고, 실측 건수에는 들지 않는다.
 *
 * Rule: YJ-Q016
 */
class QueryGuardStageUnmeasuredCountTest {

    private static final long CONN_ID = 8_901L;
    private static final long SQL_ID = 51L;
    private static final long OTHER_SQL_ID = 52L;
    private static final String SQL = "SELECT 1";

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    /** 실물을 감싼다 — 취소 구간({@code openScope})은 실행기 자신의 상태라 대역이 흉내 내면 루프가 NPE 로 끝난다. */
    private final QueryGuardExecuteService executeService = spy(new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class),
            mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class),
            mock(JdbcSubjectSession.class), mock(BigQueryService.class)));
    private final QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);

    @BeforeEach
    void setUp() {
        when(settingsResolver.nightlyPoolBatchSize()).thenReturn(10);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn("curator");
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
        when(lifecycle.readSql(OTHER_SQL_ID)).thenReturn(SQL);
    }

    private QueryGuardPoolCycleService cycleWith(PhysicalSqlGateway gateway) {
        return new QueryGuardPoolCycleService(executeService, gateway, lifecycle, settingsResolver, measurementOperator,
                mock(QueryGuardSafePoolResyncService.class));
    }

    @Test
    @DisplayName("재검증 표본이 전부 실측 오류면 강등 0 이지만 실측 0·넘김 N 으로 드러난다")
    void revalidateAllErroredIsNotAMeasuredZero() {
        when(lifecycle.revalidationSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.SAFE), row(OTHER_SQL_ID, QueryGuardSqlState.SAFE)));
        doReturn(MeasuredRun.error("connection reset")).when(executeService).executeMeasured(any(), any(), any());

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(PhysicalSqlGateways.passthrough())
                .revalidateConnection(conn, null);

        assertThat(out.count()).isZero();
        assertThat(out.measured()).isZero();
        assertThat(out.skipped()).isEqualTo(2);
    }

    @Test
    @DisplayName("재검증에서 실측한 항목은 실측 건수로, 기록 중 예외가 난 항목은 넘김으로 센다")
    void revalidateMeasuredAndThrownAreCountedApart() {
        when(lifecycle.revalidationSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.SAFE), row(OTHER_SQL_ID, QueryGuardSqlState.SAFE)));
        doReturn(MeasuredRun.measured(false, false, 10L)).when(executeService).executeMeasured(any(), any(), any());
        when(lifecycle.recordExecution(eq(OTHER_SQL_ID), any(), any(),
                anyBoolean(), anyBoolean())).thenThrow(new IllegalStateException("db down"));

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(PhysicalSqlGateways.passthrough())
                .revalidateConnection(conn, null);

        assertThat(out.count()).isZero();
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.skipped()).isEqualTo(1);
    }

    @Test
    @DisplayName("판정 실패로 관문에서 제외된 항목은 강등도 실측도 아닌 넘김이다")
    void revalidateUndecidableGateIsSkipped() {
        when(lifecycle.revalidationSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.SAFE)));

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(
                PhysicalSqlGateways.rejecting("SQL 검증에 실패해 실행하지 않았습니다: analyzer down", false))
                .revalidateConnection(conn, null);

        assertThat(out.count()).isZero();
        assertThat(out.measured()).isZero();
        assertThat(out.skipped()).isEqualTo(1);
    }

    @Test
    @DisplayName("재검증에서 실측 없이 넘긴 항목(실행 오류·본문 없음·예외)만 시도로 남기고 실측한 항목은 남기지 않는다")
    void revalidateRecordsAttemptOnlyForUnmeasured() {
        long blankId = 53L;
        long thrownId = 54L;
        long measuredId = 55L;
        when(lifecycle.readSql(blankId)).thenReturn(" ");
        when(lifecycle.readSql(thrownId)).thenReturn(SQL);
        when(lifecycle.readSql(measuredId)).thenReturn(SQL);
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(List.of(
                row(SQL_ID, QueryGuardSqlState.SAFE), row(blankId, QueryGuardSqlState.SAFE),
                row(thrownId, QueryGuardSqlState.SAFE), row(measuredId, QueryGuardSqlState.SAFE)));
        doReturn(MeasuredRun.error("connection reset")).doReturn(MeasuredRun.measured(false, false, 10L))
                .doReturn(MeasuredRun.measured(false, false, 10L)).when(executeService).executeMeasured(any(), any(), any());
        when(lifecycle.recordExecution(eq(thrownId), any(), any(), anyBoolean(), anyBoolean()))
                .thenThrow(new IllegalStateException("db down"));

        cycleWith(PhysicalSqlGateways.passthrough()).revalidateConnection(conn, null);

        verify(lifecycle).markRevalidationAttempted(SQL_ID);
        verify(lifecycle).markRevalidationAttempted(blankId);
        verify(lifecycle).markRevalidationAttempted(thrownId);
        verify(lifecycle, never()).markRevalidationAttempted(measuredId);
    }

    @Test
    @DisplayName("시도 기록이 실패해도 재검증은 다음 항목으로 넘어간다")
    void attemptRecordFailureDoesNotStopTheStage() {
        when(lifecycle.revalidationSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.SAFE), row(OTHER_SQL_ID, QueryGuardSqlState.SAFE)));
        doReturn(MeasuredRun.error("connection reset")).when(executeService).executeMeasured(any(), any(), any());
        doThrow(new IllegalStateException("db down")).when(lifecycle).markRevalidationAttempted(anyLong());

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(PhysicalSqlGateways.passthrough())
                .revalidateConnection(conn, null);

        assertThat(out.skipped()).isEqualTo(2);
    }

    @Test
    @DisplayName("승격 표본이 전부 실측 오류면 승격 0 이지만 실측 0·넘김 N 으로 드러난다")
    void promoteAllErroredIsNotAMeasuredZero() {
        when(lifecycle.promotionSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.CANDIDATE), row(OTHER_SQL_ID, QueryGuardSqlState.CANDIDATE)));
        doReturn(MeasuredRun.error("connection reset")).when(executeService).executeMeasured(any(), any(), any());

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(PhysicalSqlGateways.passthrough())
                .promoteCandidatesForConnection(conn, null);

        assertThat(out.count()).isZero();
        assertThat(out.measured()).isZero();
        assertThat(out.skipped()).isEqualTo(2);
    }

    @Test
    @DisplayName("승격에서 실측했지만 timeout 이라 오르지 않은 항목은 실측 건수에 든다")
    void promoteTimedOutIsMeasured() {
        when(lifecycle.promotionSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(SQL_ID, QueryGuardSqlState.CANDIDATE)));
        doReturn(MeasuredRun.measured(true, true, 30_000L)).when(executeService).executeMeasured(any(), any(), any());

        QueryGuardPoolCycleService.StageOutcome out = cycleWith(PhysicalSqlGateways.passthrough())
                .promoteCandidatesForConnection(conn, null);

        assertThat(out.count()).isZero();
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.skipped()).isZero();
    }

    @Test
    @DisplayName("승격에서 실측 없이 넘긴 후보(실행 오류·본문 없음)만 시도로 남기고 실측한 후보는 남기지 않는다")
    void promoteRecordsAttemptOnlyForUnmeasured() {
        long blankId = 53L;
        when(lifecycle.readSql(blankId)).thenReturn(" ");
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(List.of(
                row(SQL_ID, QueryGuardSqlState.CANDIDATE), row(blankId, QueryGuardSqlState.CANDIDATE),
                row(OTHER_SQL_ID, QueryGuardSqlState.CANDIDATE)));
        doReturn(MeasuredRun.error("connection reset")).doReturn(MeasuredRun.measured(false, false, 10L))
                .when(executeService).executeMeasured(any(), any(), any());

        cycleWith(PhysicalSqlGateways.passthrough()).promoteCandidatesForConnection(conn, null);

        verify(lifecycle).markRevalidationAttempted(SQL_ID);
        verify(lifecycle).markRevalidationAttempted(blankId);
        verify(lifecycle, never()).markRevalidationAttempted(OTHER_SQL_ID);
    }

    private static QueryGuardSql row(long id, QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(id).dbConnectionId(CONN_ID).sqlHash("h" + id).state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }
}
