package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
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
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;

/**
 * Purpose: invariant — 야간 실측은 관문을 지난 문장만 고객 DB 로 보내고, 관문이 <b>문장을</b> 거부한
 * 안전 풀 항목은 그 자리에서 안전 풀에서 내려간다.
 *
 * <p>건너뛰기만 하면 그 항목은 실측에서만 빠지고 게이트는 계속 "안전하다"고 대답한다 — 검증을
 * 붙이면서 만든 침묵이라 여기서 잠근다. 반대로 판정 자체가 실패한 경우(분석기 장애)는 문장 탓이
 * 아니므로 강등하지 않는다: 그랬다간 분석기가 흔들린 밤 하나가 풀을 통째로 깎는다.</p>
 *
 * Rule: YJ-A9, YJ-Q018
 */
class QueryGuardNightlyGateRejectionTest {

    private static final long CONN_ID = 8_801L;
    private static final long SQL_ID = 31L;
    private static final String SQL = "DELETE FROM orders";

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    /**
     * 실물을 감싼다 — 취소 구간({@code openScope})은 실행기 자신의 상태라 대역이 흉내 내면 루프가
     * 통째로 NPE 로 끝난다. 실제 실행이 일어나지 않는다는 것이 이 테스트의 주장이므로 감시만 한다.
     */
    private final QueryGuardExecuteService executeService = spy(new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class),
            mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class),
            mock(JdbcSubjectSession.class), mock(BigQueryService.class)));

    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
    /** 담당자는 이 테스트의 관심사가 아니다 — 서 있는 것으로 두고 관문 처분만 본다. */
    private final QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);

    @BeforeEach
    void setUp() {
        when(settingsResolver.nightlyPoolBatchSize()).thenReturn(10);
        // 담당자는 서 있다 — 이 테스트가 보는 것은 관문 처분이고, 담당자 없는 밤은 실측 자체가 없다.
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn("curator");
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
    }

    private QueryGuardPoolCycleService cycleWith(PhysicalSqlGateway gateway) {
        return new QueryGuardPoolCycleService(executeService, gateway, lifecycle, settingsResolver,
                measurementOperator, mock(QueryGuardSafePoolResyncService.class));
    }

    private QueryGuardSql row(QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(SQL_ID).dbConnectionId(CONN_ID).sqlHash("h").state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }

    @Test
    @DisplayName("관문이 문장을 거부한 SAFE 항목은 실행되지 않고 그 자리에서 강등된다")
    void rejectedStatementIsDemotedNotSilentlySkipped() {
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(List.of(row(QueryGuardSqlState.SAFE)));
        QueryGuardPoolCycleService cycle = cycleWith(
                PhysicalSqlGateways.rejecting("Only read-only queries are allowed.", true));

        QueryGuardPoolCycleService.StageOutcome out = cycle.revalidateConnection(conn, null);

        verify(executeService, never()).executeMeasured(any(), any(), any());
        verify(lifecycle).demoteOnGateRejection(any(), anyString(), anyBoolean());
        assertThat(out.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("판정 자체가 실패하면 강등하지 않는다 — 분석기 장애가 안전 풀을 깎으면 안 된다")
    void unjudgedStatementIsSkippedButKept() {
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(List.of(row(QueryGuardSqlState.SAFE)));
        QueryGuardPoolCycleService cycle = cycleWith(
                PhysicalSqlGateways.rejecting("SQL 검증에 실패해 실행하지 않았습니다: analyzer down", false));

        QueryGuardPoolCycleService.StageOutcome out = cycle.revalidateConnection(conn, null);

        verify(executeService, never()).executeMeasured(any(), any(), any());
        verify(lifecycle, never()).demoteOnGateRejection(any(), anyString(), anyBoolean());
        assertThat(out.count()).isZero();
    }

    @Test
    @DisplayName("관문에 막힌 candidate 는 승격되지 않는다 — 내릴 자리가 없으므로 강등도 없다")
    void rejectedCandidateIsNotPromoted() {
        when(lifecycle.promotionSample(anyLong(), anyInt()))
                .thenReturn(List.of(row(QueryGuardSqlState.CANDIDATE)));
        QueryGuardPoolCycleService cycle = cycleWith(
                PhysicalSqlGateways.rejecting("Only read-only queries are allowed.", true));

        QueryGuardPoolCycleService.StageOutcome out = cycle.promoteCandidatesForConnection(conn, null);

        verify(executeService, never()).executeMeasured(any(), any(), any());
        verify(lifecycle, never()).demoteOnGateRejection(any(), anyString(), anyBoolean());
        verify(lifecycle, never()).promoteToSafe(any(), any(), anyBoolean());
        assertThat(out.count()).isZero();
    }
}
