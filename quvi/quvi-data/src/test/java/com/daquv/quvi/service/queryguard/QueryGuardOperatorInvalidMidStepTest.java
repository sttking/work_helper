package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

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
 * Purpose: invariant — 야간 재검증·승격은 실행마다 담당자가 지금도 유효한지 판정한다. 단계 도중 담당자가 무효가 되면
 * 다음 항목의 문장은 그 담당자로도 다른 신원으로도 나가지 않고, 그 DB Source 만 사유와 함께 접힌다. 담당자가 바뀌면
 * 다음 항목은 바뀐 담당자로 나간다.
 *
 * Rule: SX-I9
 */
class QueryGuardOperatorInvalidMidStepTest {

    private static final long CONN_ID = 9_512L;
    private static final String SQL = "SELECT 1";
    private static final String OPERATOR = "curator";
    private static final String REASON = "Operator 'curator' 가 더 이상 유효하지 않아 실행하지 않았습니다";

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    /** 실물을 감싼다 — 취소 구간({@code openScope})은 실행기 자신의 상태라 대역이 흉내 내면 루프가 NPE 로 끝난다. */
    private final QueryGuardExecuteService executeService = spy(new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class),
            mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class),
            mock(JdbcSubjectSession.class), mock(BigQueryService.class)));
    private final QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);

    /** 첫 문장이 나가는 동안 담당자 쪽 사실이 바뀐다. */
    private final AtomicBoolean changed = new AtomicBoolean(false);
    private final List<String> sentAs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(settingsResolver.nightlyPoolBatchSize()).thenReturn(10);
        when(lifecycle.readSql(anyLong())).thenReturn(SQL);
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(
                List.of(row(51L, QueryGuardSqlState.SAFE), row(52L, QueryGuardSqlState.SAFE)));
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(
                List.of(row(51L, QueryGuardSqlState.CANDIDATE), row(52L, QueryGuardSqlState.CANDIDATE)));
        doAnswer(inv -> {
            sentAs.add(inv.getArgument(2));
            changed.set(true);
            return MeasuredRun.measured(false, false, 10L);
        }).when(executeService).executeMeasured(any(), any(), any());
    }

    @Test
    @DisplayName("재검증 — 단계 도중 무효가 된 담당자로는 다음 항목의 문장이 나가지 않는다")
    void revalidateStopsWhenOperatorTurnsInvalid() {
        operatorTurnsInvalid();

        QueryGuardPoolCycleService.StageOutcome out = cycle().revalidateConnection(conn, null);

        assertThat(sentAs).as("무효가 된 뒤의 항목은 나가지 않는다").containsExactly(OPERATOR);
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.haltReason()).isEqualTo(REASON);
        assertThat(out.stopped()).as("단계 전체는 멈추지 않는다 — 다음 DB Source 로 넘어간다").isFalse();
    }

    @Test
    @DisplayName("승격 — 단계 도중 무효가 된 담당자로는 다음 항목의 문장이 나가지 않는다")
    void promoteStopsWhenOperatorTurnsInvalid() {
        operatorTurnsInvalid();

        QueryGuardPoolCycleService.StageOutcome out = cycle().promoteCandidatesForConnection(conn, null);

        assertThat(sentAs).as("무효가 된 뒤의 항목은 나가지 않는다").containsExactly(OPERATOR);
        assertThat(out.count()).isEqualTo(1);
        assertThat(out.measured()).isEqualTo(1);
        assertThat(out.haltReason()).isEqualTo(REASON);
        assertThat(out.stopped()).isFalse();
    }

    @Test
    @DisplayName("단계 도중 담당자가 바뀌면 다음 항목은 단계 시작의 담당자가 아니라 바뀐 담당자로 나간다")
    void nextItemRunsAsTheOperatorStandingNow() {
        when(measurementOperator.operatorOf(CONN_ID)).thenAnswer(inv -> changed.get() ? "curator2" : OPERATOR);

        QueryGuardPoolCycleService.StageOutcome out = cycle().revalidateConnection(conn, null);

        assertThat(sentAs).containsExactly(OPERATOR, "curator2");
        assertThat(out.haltReason()).isNull();
    }

    private void operatorTurnsInvalid() {
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn(OPERATOR);
        when(measurementOperator.rejectionFor(CONN_ID)).thenAnswer(inv -> changed.get() ? REASON : null);
    }

    private QueryGuardPoolCycleService cycle() {
        return new QueryGuardPoolCycleService(executeService, PhysicalSqlGateways.passthrough(), lifecycle,
                settingsResolver, measurementOperator, mock(QueryGuardSafePoolResyncService.class));
    }

    private static QueryGuardSql row(long id, QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(id).dbConnectionId(CONN_ID).sqlHash("h" + id).state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }
}
