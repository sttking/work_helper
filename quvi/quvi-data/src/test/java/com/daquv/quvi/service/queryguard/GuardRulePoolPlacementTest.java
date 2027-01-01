package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 켜진 Guard Rule 을 어기는 SQL 은 안전 기준점도 승격 후보도 되지 않는다: 야간 실측은 그런 SAFE·CANDIDATE 항목을
 * 재지 않고 REFUSED 로 옮기며(timeout 이 아니라 규칙 위반으로, 승격으로 세지 않고), 운영자의 직접 등록은 규칙의 사유와 함께
 * 거절된다.
 *
 * Rule: YJ-Q049
 */
class GuardRulePoolPlacementTest {

    private static final long CONN_ID = 7_301L;
    private static final long SQL_ID = 31L;
    private static final String SQL = "SELECT /*+ PARALLEL(o 8) */ id FROM orders o";
    private static final String REFUSAL = "This DB Source refuses this SQL (Guard Rule `parallel-cap`): found PARALLEL(o 8).";

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    /** 실물을 감싼다 — 취소 구간은 실행기 자신의 상태라 대역이 흉내 내면 루프가 NPE 로 끝난다. 실행이 없다는 것만 본다. */
    private final QueryGuardExecuteService executeService = spy(new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class), mock(DbSourceRepository.class),
            mock(QueryGuardSettingsResolver.class), mock(JdbcSubjectSession.class), mock(BigQueryService.class)));
    private final QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);
    private final QueryGuardMeasurementOperator operator = mock(QueryGuardMeasurementOperator.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.ORACLE);

    @BeforeEach
    void setUp() {
        when(settings.nightlyPoolBatchSize()).thenReturn(10);
        when(operator.operatorOf(CONN_ID)).thenReturn("curator");
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
        when(lifecycle.ruleRefusal(any(), eq(SQL))).thenReturn(REFUSAL);
    }

    private QueryGuardPoolCycleService cycle() {
        return new QueryGuardPoolCycleService(executeService, PhysicalSqlGateways.passthrough(), lifecycle, settings,
                operator, mock(QueryGuardSafePoolResyncService.class));
    }

    private static QueryGuardSql row(QueryGuardSqlState state) {
        return QueryGuardSql.builder().id(SQL_ID).dbConnectionId(CONN_ID).sqlHash("h").state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now()).build();
    }

    @Test
    @DisplayName("재검증이 집은 SAFE 항목이 규칙을 어기면 재지 않고 규칙 위반으로 REFUSED 에 둔다")
    void safeItemThatBreaksARuleIsRefusedNotMeasured() {
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(List.of(row(QueryGuardSqlState.SAFE)));

        QueryGuardPoolCycleService.StageOutcome out = cycle().revalidateConnection(conn, null);

        verify(executeService, never()).executeMeasured(any(), any(), any());
        verify(lifecycle).refuseOnRuleViolation(any(), eq(REFUSAL), anyBoolean());
        verify(lifecycle, never()).demoteOnTimeout(any(), any(), anyBoolean());
        assertThat(out.count()).isEqualTo(1);
        assertThat(out.refused()).isEqualTo(1);
    }

    @Test
    @DisplayName("승격 단계의 CANDIDATE 도 규칙을 어기면 승격하지 않고 REFUSED 에 두며, 단계 결과에 승격이 아니라 규칙 거절로 센다")
    void candidateThatBreaksARuleIsNotPromoted() {
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(List.of(row(QueryGuardSqlState.CANDIDATE)));

        QueryGuardPoolCycleService.StageOutcome out = cycle().promoteCandidatesForConnection(conn, null);

        verify(executeService, never()).executeMeasured(any(), any(), any());
        verify(lifecycle, never()).promoteToSafe(any(), any(), anyBoolean());
        verify(lifecycle).refuseOnRuleViolation(any(), eq(REFUSAL), anyBoolean());
        assertThat(out.count()).isZero();
        assertThat(out.refused()).isEqualTo(1);
        assertThat(out.measured()).isZero();
    }

    @Test
    @DisplayName("규칙을 어기는 SQL 의 직접 등록은 규칙의 사유와 함께 거절되고 아무 행도 남지 않는다")
    void registeringASqlThatBreaksARuleIsRefused() {
        QueryGuardSqlRepository sqlRows = mock(QueryGuardSqlRepository.class);
        DbSourceRepository sources = mock(DbSourceRepository.class);
        when(sources.findById(CONN_ID)).thenReturn(Optional.of(conn));
        PhysicalSqlGateway gateway = PhysicalSqlGateways.passthrough();
        when(gateway.verdictFor(any(), any())).thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        QueryGuardRuleRepository ruleRows = mock(QueryGuardRuleRepository.class);
        when(ruleRows.findByDbConnectionIdOrderByIdAsc(CONN_ID)).thenReturn(List.of(QueryGuardRule.builder().id(1L)
                .dbConnectionId(CONN_ID).name("parallel-cap").conditionText("arg hint PARALLEL <= 2").enabled(true).build()));
        QueryGuardSqlLifecycleService real = new QueryGuardSqlLifecycleService(
                sqlRows, mock(QueryGuardVerdictRepository.class), mock(QueryGuardExecutionRepository.class),
                mock(QueryGuardStateChangeRepository.class), mock(TextStoreService.class),
                mock(QueryGuardSafePoolResyncService.class), mock(QueryGuardSettingsResolver.class),
                sources, mock(QueryGuardSafePoolSyncTracker.class), mock(QueryGuardPoolGenerationService.class),
                mock(QueryGuardSqlRowCreator.class), gateway, mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
        real.setGuardRules(new QueryGuardRuleService(ruleRows, sources));

        assertThatThrownBy(() -> real.injectSafe(CONN_ID, SQL, "curator"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parallel-cap");
        verify(sqlRows, never()).save(any());
        verify(sqlRows, never()).findByDbConnectionIdAndSqlHash(anyLong(), anyString());
    }
}
