package com.daquv.quvi.controller;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.QueryGuardBenchLoadRegistry;
import com.daquv.quvi.service.queryguard.QueryGuardMeasurementOperator;
import com.daquv.quvi.service.queryguard.QueryGuardPoolGenerationService;
import com.daquv.quvi.service.queryguard.QueryGuardSafePoolResyncService;
import com.daquv.quvi.service.queryguard.QueryGuardSafePoolSyncTracker;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityBenchService;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityProbeService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlRowCreator;
import com.daquv.quvi.service.queryguard.QueryGuardTrialRunRegistry;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — Query Guard 유사도 프로브·Bench 는 호출자의 Universe 가 묶지 않은 DB Source 의 고객 DB 에
 * SQL 을 던지지도, 그 풀을 읽지도 못한다. 본문이 실어 온 {@code dbConnectionId} 가 남의 것이면 운영자 역할이어도
 * 거절되고, 내 DB Source 를 지목하면서 다른 DB Source 의 풀 id 를 실어 와도 거절된다.
 *
 * Rule: AR-I17
 */
@DisplayName("Query Guard 유사도 — Universe 게이트")
class QueryGuardSimilarityUniverseGateTest {

    private static final long OWN_CONN = 1L;
    private static final long OTHER_CONN = 2L;
    private static final long OTHER_SQL_ID = 99L;

    // ── 컨트롤러: 본문의 dbConnectionId ─────────────────────────────────────────

    private final QueryGuardSimilarityProbeService probeService = mock(QueryGuardSimilarityProbeService.class);
    private final QueryGuardSimilarityBenchService benchService = mock(QueryGuardSimilarityBenchService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new QueryGuardSimilarityController(probeService, benchService, scopeGuard))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireConnection(OTHER_CONN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/search", "/trial-run", "/trial-run/cancel", "/bench/pool-candidates", "/bench/load-set",
            "/bench/load-set/progress", "/bench/load-set/cancel", "/bench/bank-status", "/bench/probe"})
    @DisplayName("내 Universe 가 묶지 않은 DB Source 를 지목하면 403 이고, 고객 DB 에도 풀에도 닿지 않는다")
    void otherUniversesConnectionIsRefused(String path) throws Exception {
        mockMvc.perform(post("/query-guard/similarity" + path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dbConnectionId\":" + OTHER_CONN
                                + ",\"sql\":\"SELECT 1\",\"runId\":\"run-1\",\"items\":[{\"id\":1}]}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(probeService, benchService);
    }

    @Test
    @DisplayName("내 Universe 가 묶은 DB Source 는 지나간다 — 게이트가 운영자를 통째로 막지 않는다")
    void ownConnectionPasses() throws Exception {
        when(probeService.trialRun(OWN_CONN, null, "SELECT 1", null)).thenReturn(Map.of("status", "OK"));

        mockMvc.perform(post("/query-guard/similarity/trial-run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dbConnectionId\":" + OWN_CONN + ",\"sql\":\"SELECT 1\"}"))
                .andExpect(status().isOk());
    }

    // ── 서비스: 내 DB Source + 남의 풀 id ──────────────────────────────────────

    /** 다른 DB Source 의 풀 행 하나가 있는 lifecycle — 소유 판정은 실물이 하게 둔다. */
    private static QueryGuardSqlLifecycleService lifecycleWithOtherConnectionsRow(TextStoreService textStore) {
        QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
        when(sqlRepository.findAllById(anyList())).thenReturn(List.of(
                QueryGuardSql.builder().id(OTHER_SQL_ID).dbConnectionId(OTHER_CONN).build()));
        return new QueryGuardSqlLifecycleService(
                sqlRepository, mock(QueryGuardVerdictRepository.class), mock(QueryGuardExecutionRepository.class),
                mock(QueryGuardStateChangeRepository.class), textStore, mock(QueryGuardSafePoolResyncService.class),
                mock(QueryGuardSettingsResolver.class), mock(DbSourceRepository.class),
                mock(QueryGuardSafePoolSyncTracker.class), mock(QueryGuardPoolGenerationService.class),
                mock(QueryGuardSqlRowCreator.class), PhysicalSqlGateways.passthrough(),
                mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
    }

    @Test
    @DisplayName("1회 실측은 다른 DB Source 의 풀 항목(sqlId)을 내 DB Source 에서 돌리지 않는다")
    void trialRunRefusesOtherConnectionsSqlId() {
        TextStoreService textStore = mock(TextStoreService.class);
        DbSourceRepository dbConnectionRepository = mock(DbSourceRepository.class);
        when(dbConnectionRepository.findById(OWN_CONN)).thenReturn(Optional.of(new DbSource()));
        QueryGuardExecuteService executeService = mock(QueryGuardExecuteService.class);
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        QueryGuardSimilarityProbeService probe = new QueryGuardSimilarityProbeService(
                mock(SimilarityService.class), lifecycleWithOtherConnectionsRow(textStore),
                mock(QueryGuardSettingsResolver.class), dbConnectionRepository, sqlExecutor,
                PhysicalSqlGateways.passthrough(), executeService, mock(QueryGuardTrialRunRegistry.class),
                mock(QueryGuardMeasurementOperator.class));

        assertThatThrownBy(() -> probe.trialRun(OWN_CONN, OTHER_SQL_ID, null, null))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(executeService, sqlExecutor, textStore);
    }

    @Test
    @DisplayName("Bench 적재는 다른 DB Source 의 풀 항목을 싣지 않는다 — 실리면 그 본문이 probe 의 이웃으로 나간다")
    void benchLoadRefusesOtherConnectionsPoolItem() {
        TextStoreService textStore = mock(TextStoreService.class);
        DbSourceService dbConnectionService = mock(DbSourceService.class);
        when(dbConnectionService.findById(OWN_CONN)).thenReturn(Optional.of(new DbSource()));
        SimilarityService similarity = mock(SimilarityService.class);
        QueryGuardSimilarityBenchService bench = new QueryGuardSimilarityBenchService(dbConnectionService,
                lifecycleWithOtherConnectionsRow(textStore), mock(QueryGuardSqlRepository.class),
                mock(QueryGuardExecutionRepository.class), textStore, new QueryGuardBenchLoadRegistry(),
                similarity);

        assertThatThrownBy(() -> bench.loadTestSet("u-1", OWN_CONN,
                List.of(Map.of("id", OTHER_SQL_ID)), null))
                .isInstanceOf(BusinessException.class);

        verify(similarity, never()).replaceBenchPool(anyLong(), any(), anyList());
        verifyNoInteractions(textStore);
    }
}
