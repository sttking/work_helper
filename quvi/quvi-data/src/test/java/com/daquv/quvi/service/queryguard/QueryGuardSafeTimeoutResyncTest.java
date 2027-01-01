package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;

/**
 * Purpose: invariant — SAFE 행에 timeout 이 붙으면 그 느린 증거가 야간을 기다리지 않고 판정측에 닿아, 정확히 같은
 * SQL 이 자기 빠른 항목에 붙어 다시 통과하지 않는다. 행은 SAFE 로 남는다(강등은 야간 재검증 몫). 빠른 실측은 전량
 * push 를 걸지 않는다 — 게이트가 모든 SQL 실행마다 지나는 경로다. 라이브 실행이 거는 재적재는 실행한 요청
 * 스레드에서 돌지 않고 커밋된 세대를 다음 폴링이 받아 싣는다 — 요청은 pool 크기에 비례하는 재적재를 기다리지 않는다.
 *
 * Rule: YJ-A12
 */
class QueryGuardSafeTimeoutResyncTest {

    private static final long CONN_ID = 9_701L;
    private static final long SQL_ID = 41L;
    private static final int CAP_MS = 30_000;
    private static final String SQL = "SELECT o.id FROM orders o JOIN items i ON o.id = i.order_id";

    private final QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
    private final QueryGuardExecutionRepository executionRepository = mock(QueryGuardExecutionRepository.class);
    private final DbSourceRepository dbConnectionRepository = mock(DbSourceRepository.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final SimilarityService similarityService = mock(SimilarityService.class);
    private final QueryGuardPoolGenerationService generation = mock(QueryGuardPoolGenerationService.class);
    private final AtomicLong committedGeneration = new AtomicLong();
    private final List<QueryGuardExecution> observations = new ArrayList<>();

    private QueryGuardSql row;
    private QueryGuardSqlLifecycleService lifecycle;
    private QueryGuardSafePoolResyncService resync;

    @BeforeEach
    void setUp() {
        DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
        when(dbConnectionRepository.findById(CONN_ID)).thenReturn(Optional.of(conn));
        when(settingsResolver.executeTimeoutMsFor(conn)).thenReturn(CAP_MS);

        LocalDateTime now = LocalDateTime.now();
        row = QueryGuardSql.builder().id(SQL_ID).dbConnectionId(CONN_ID)
                .sqlHash(QueryGuardSqlLifecycleService.sqlHash(SQL, DbType.POSTGRESQL.toDialect())).state(QueryGuardSqlState.SAFE)
                .stateChangedAt(now).createdAt(now).build();
        when(sqlRepository.findById(SQL_ID)).thenReturn(Optional.of(row));
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.SAFE)).thenReturn(List.of(row));
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.BLOCKED)).thenReturn(List.of());
        when(textStoreService.readBatch(eq(TextStoreEntityType.YAJA_SQL), anyList(),
                eq(QueryGuardSqlLifecycleService.FIELD_SQL))).thenReturn(Map.of(String.valueOf(SQL_ID), SQL));

        when(executionRepository.save(any(QueryGuardExecution.class))).thenAnswer(inv -> {
            QueryGuardExecution e = inv.getArgument(0);
            observations.add(0, e);
            return e;
        });
        when(executionRepository.findLatestBySqlIdIn(anyList()))
                .thenAnswer(inv -> observations.isEmpty() ? List.of() : List.of(observations.get(0)));

        // 세대 신호: 올라간 세대는 이 인스턴스가 아직 반영하지 않은 값으로 폴링에 잡힌다.
        doAnswer(inv -> committedGeneration.incrementAndGet()).when(generation).bump(CONN_ID);
        when(generation.staleConnections()).thenAnswer(inv -> committedGeneration.get() == 0
                ? Map.of() : Map.of(CONN_ID, committedGeneration.get()));
        when(similarityService.hasLivePool(CONN_ID)).thenReturn(true);

        @SuppressWarnings("unchecked") ObjectProvider<SafePoolSource> source = mock(ObjectProvider.class);
        resync = new QueryGuardSafePoolResyncService(similarityService, source,
                dbConnectionRepository, mock(QueryGuardSafePoolSyncTracker.class), generation);
        lifecycle = new QueryGuardSqlLifecycleService(
                sqlRepository, mock(QueryGuardVerdictRepository.class), executionRepository,
                mock(QueryGuardStateChangeRepository.class), textStoreService, resync, settingsResolver,
                dbConnectionRepository, mock(QueryGuardSafePoolSyncTracker.class),
                generation, mock(QueryGuardSqlRowCreator.class),
                PhysicalSqlGateways.passthrough(), mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
        when(source.getObject()).thenReturn(lifecycle);

        // 야간에 빠르게 잰 SAFE 기준점.
        lifecycle.recordExecution(SQL_ID, QueryGuardExecutionSource.NIGHTLY, 800L, false, false);
    }

    @SuppressWarnings("unchecked")
    private SafePoolEntry pushedEntry() {
        ArgumentCaptor<List<SafePoolEntry>> pool = ArgumentCaptor.forClass(List.class);
        verify(similarityService).replaceSafePool(eq(CONN_ID), any(), anyLong(), pool.capture());
        return pool.getValue().stream().filter(e -> e.sqlId() == SQL_ID).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("라이브에서 SAFE 가 timeout 나면 다음 세대 폴링에서 판정측 pool 이 느린 증거로 바뀐다 — 행은 SAFE 그대로")
    void liveTimeoutOnSafeReachesJudgmentAtNextPoll() {
        lifecycle.recordExecution(SQL_ID, QueryGuardExecutionSource.LIVE, (long) CAP_MS, true, true);

        verify(similarityService, never()).replaceSafePool(anyLong(), any(), anyLong(), anyList());
        resync.refreshStaleSafePools();
        SafePoolEntry entry = pushedEntry();
        assertThat(entry.timedOut()).isTrue();
        assertThat(entry.executionTimeMs()).isEqualTo((long) CAP_MS);
        assertThat(row.getState()).isEqualTo(QueryGuardSqlState.SAFE);
    }

    @Test
    @DisplayName("운영자 1회 실측이 SAFE 의 timeout 을 재면 그 값도 곧바로 판정측 느린 증거가 된다")
    void trialTimeoutOnSafeReachesJudgmentAtOnce() {
        lifecycle.recordExecution(SQL_ID, QueryGuardExecutionSource.TRIAL, 31_000L, true, false);

        assertThat(pushedEntry().timedOut()).isTrue();
    }

    @Test
    @DisplayName("라이브 timeout 으로 PENDING 이 BLOCKED 가 되어도 실행한 스레드는 pool 을 다시 짓지 않고, 다음 폴링이 느린 증거로 싣는다")
    void liveTimeoutBlockingPendingDoesNotRebuildOnCallingThread() {
        observations.clear();
        row.setState(QueryGuardSqlState.PENDING);
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.SAFE)).thenAnswer(
                inv -> row.getState() == QueryGuardSqlState.SAFE ? List.of(row) : List.of());
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.BLOCKED)).thenAnswer(
                inv -> row.getState() == QueryGuardSqlState.BLOCKED ? List.of(row) : List.of());
        QueryGuardGateService gate = new QueryGuardGateService(similarityService, lifecycle, settingsResolver);

        gate.recordActualOutcome(SQL_ID, true, (long) CAP_MS);

        assertThat(row.getState()).isEqualTo(QueryGuardSqlState.BLOCKED);
        verify(similarityService, never()).replaceSafePool(anyLong(), any(), anyLong(), anyList());
        resync.refreshStaleSafePools();
        assertThat(pushedEntry().timedOut()).isTrue();
    }

    @Test
    @DisplayName("SAFE 의 빠른 실측은 전량 push 를 걸지 않는다 — 값 갱신은 야간 resync_pool 몫")
    void fastMeasurementOnSafeDoesNotPushThePool() {
        lifecycle.recordExecution(SQL_ID, QueryGuardExecutionSource.LIVE, 1_200L, false, false);

        verify(similarityService, never()).replaceSafePool(anyLong(), any(), anyLong(), anyList());
    }
}
