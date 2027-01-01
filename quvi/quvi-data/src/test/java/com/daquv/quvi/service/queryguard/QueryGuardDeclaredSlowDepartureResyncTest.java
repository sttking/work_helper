package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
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
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChange;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;

/**
 * Purpose: invariant — 운영자가 강등한(실측 없이 느린 증거인) BLOCKED 행이 BLOCKED 를 나가면 사유가 무엇이든 세대가
 * 다시 올라, 판정측이 사라진 강등 선언을 다음 변경이나 야간까지 들고 있지 않는다. 라이브 통과는 실측 기록과 전이가
 * 서로 다른 트랜잭션이라, 그 사이 폴링이 행을 아직 강등된 채로 실어 가도 전이가 세대를 한 번 더 올려야 한다.
 *
 * Rule: YJ-Q042
 */
class QueryGuardDeclaredSlowDepartureResyncTest {

    private static final long CONN_ID = 9_702L;
    private static final long SQL_ID = 42L;
    private static final int CAP_MS = 30_000;
    private static final String SQL = "SELECT o.id FROM orders o JOIN items i ON o.id = i.order_id";

    private final QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
    private final QueryGuardExecutionRepository executionRepository = mock(QueryGuardExecutionRepository.class);
    private final QueryGuardStateChangeRepository stateChangeRepository = mock(QueryGuardStateChangeRepository.class);
    private final DbSourceRepository dbConnectionRepository = mock(DbSourceRepository.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final SimilarityService similarityService = mock(SimilarityService.class);
    private final QueryGuardPoolGenerationService generation = mock(QueryGuardPoolGenerationService.class);
    private final AtomicLong committedGeneration = new AtomicLong();
    private final AtomicLong observedGeneration = new AtomicLong();
    private final List<QueryGuardExecution> observations = new ArrayList<>();
    private final List<QueryGuardStateChange> history = new ArrayList<>();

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
                .sqlHash(QueryGuardSqlLifecycleService.sqlHash(SQL, DbType.POSTGRESQL.toDialect())).state(QueryGuardSqlState.BLOCKED)
                .stateChangedAt(now).createdAt(now).build();
        when(sqlRepository.findById(SQL_ID)).thenReturn(Optional.of(row));
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.SAFE)).thenReturn(List.of());
        when(sqlRepository.findByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.BLOCKED)).thenAnswer(
                inv -> row.getState() == QueryGuardSqlState.BLOCKED ? List.of(row) : List.of());
        when(textStoreService.readBatch(eq(TextStoreEntityType.YAJA_SQL), anyList(),
                eq(QueryGuardSqlLifecycleService.FIELD_SQL))).thenReturn(Map.of(String.valueOf(SQL_ID), SQL));

        when(executionRepository.save(any(QueryGuardExecution.class))).thenAnswer(inv -> {
            QueryGuardExecution e = inv.getArgument(0);
            observations.add(0, e);
            return e;
        });
        when(executionRepository.findLatestBySqlIdIn(anyList()))
                .thenAnswer(inv -> observations.isEmpty() ? List.of() : List.of(observations.get(0)));

        // 운영자 강등 — demoteSafe 가 남기는 전이 그대로. 실측은 없다.
        history.add(QueryGuardStateChange.builder().sqlId(SQL_ID).changedAt(now)
                .fromState(QueryGuardSqlState.SAFE).toState(QueryGuardSqlState.BLOCKED)
                .reason(QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW).build());
        when(stateChangeRepository.save(any(QueryGuardStateChange.class))).thenAnswer(inv -> {
            QueryGuardStateChange c = inv.getArgument(0);
            history.add(0, c);
            return c;
        });
        when(stateChangeRepository.findBySqlIdInOrderByChangedAtDesc(anyList())).thenAnswer(inv -> List.copyOf(history));

        // 세대 신호: DB 세대(committed)와 이 인스턴스가 반영한 세대(observed)가 다르면 폴링에 잡힌다.
        doAnswer(inv -> committedGeneration.incrementAndGet()).when(generation).bump(CONN_ID);
        when(generation.current(CONN_ID)).thenAnswer(inv -> committedGeneration.get());
        doAnswer(inv -> {
            observedGeneration.set(inv.getArgument(1));
            return null;
        }).when(generation).markObserved(eq(CONN_ID), anyLong());
        when(generation.staleConnections()).thenAnswer(inv -> committedGeneration.get() == observedGeneration.get()
                ? Map.of() : Map.of(CONN_ID, committedGeneration.get()));
        when(similarityService.hasLivePool(CONN_ID)).thenReturn(true);

        @SuppressWarnings("unchecked") ObjectProvider<SafePoolSource> source = mock(ObjectProvider.class);
        resync = new QueryGuardSafePoolResyncService(similarityService, source,
                dbConnectionRepository, mock(QueryGuardSafePoolSyncTracker.class), generation);
        lifecycle = new QueryGuardSqlLifecycleService(
                sqlRepository, mock(QueryGuardVerdictRepository.class), executionRepository,
                stateChangeRepository, textStoreService, resync, settingsResolver,
                dbConnectionRepository, mock(QueryGuardSafePoolSyncTracker.class),
                generation, mock(QueryGuardSqlRowCreator.class),
                PhysicalSqlGateways.passthrough(), mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
        when(source.getObject()).thenReturn(lifecycle);
    }

    @SuppressWarnings("unchecked")
    private List<SafePoolEntry> lastPushedPool() {
        ArgumentCaptor<List<SafePoolEntry>> pool = ArgumentCaptor.forClass(List.class);
        verify(similarityService, atLeastOnce()).replaceSafePool(eq(CONN_ID), any(), anyLong(), pool.capture());
        return pool.getValue();
    }

    @Test
    @DisplayName("강등된 BLOCKED 가 라이브 통과로 나갈 때, 실측과 전이 사이 폴링이 끼어도 전이가 세대를 올려 선언이 판정측에서 빠진다")
    void declaredSlowRowLeavingBlockedOnLivePassResyncsEvenAfterAnInterleavedPoll() {
        QueryGuardExecution fast = lifecycle.recordExecution(SQL_ID, QueryGuardExecutionSource.LIVE, 1_200L, false, false);

        // 실측의 세대 올림만 커밋된 사이에 폴링이 돈다 — 행은 아직 BLOCKED 이고 최신 전이는 강등 선언이다.
        resync.refreshStaleSafePools();
        assertThat(lastPushedPool()).extracting(SafePoolEntry::sqlId).containsExactly(SQL_ID);
        assertThat(generation.staleConnections()).isEmpty();

        lifecycle.transition(row, QueryGuardSqlState.CANDIDATE, QueryGuardStateChangeReason.LIVE_PASS,
                fast.getId(), null);

        assertThat(generation.staleConnections()).containsKey(CONN_ID);
        resync.refreshStaleSafePools();
        assertThat(lastPushedPool()).extracting(SafePoolEntry::sqlId).doesNotContain(SQL_ID);
    }
}
