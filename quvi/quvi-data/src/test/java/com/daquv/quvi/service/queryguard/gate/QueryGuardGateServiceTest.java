package com.daquv.quvi.service.queryguard.gate;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityUnavailableException;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 판정 근거가 없는 미성숙·빈 safe pool 은 인프라 실패가 아니므로
 * BLOCK 이 아니라 PASS 다. 함께 잠그는 것: 게이트는 점수 임계를 적용하지 않고 판정측 권고 판정
 * ({@code verdict})을 따르며, 최소 건수 가드는 근거 없는 BLOCK(접힌 REVIEW)에만 걸리고
 * 증거 있는 BLOCK 은 pool 크기와 무관하게 막힌다; 권고 판정이 아예 없으면(판정측 이력이 비었다)
 * 점수가 낮아도 PASS 다; candidate 정의(실행돼 소요시간이 1회 관측된 SQL만 candidate);
 * 그리고 fail-closed 의 경계 — 판정 그 자체(유사도 호출·판정 기록)에만 적용되며,
 * <b>Query Guard 를 끈 DbSource 에는 아예 도달하지 않는다</b>(DbSource 단위
 * 스위치가 fail-closed 경로보다 앞에서 끊는다 — "껐는데 막힌다"가 성립하지 않아야 한다).
 * 그리고 transport 가 캡보다 먼저 끊은 라이브 실행은 캡 이상의 timeout 으로 남는다(소요로 파생한
 * 라벨과 timeout 기록이 어긋나지 않는다). 차단 판정인데 관측 단계라 실행된 SQL 은 실측이 붙어도 BLOCKED 에 남는다.
 *
 * <p>QueryGuardGateService 단위 테스트 (실제 DB·유사도 impl 없음).</p>
 *
 * Rule: YJ-A2, YJ-A8, YJ-A12, YJ-Q002, YJ-Q005, YJ-Q025, YJ-Q034, YJ-Q038, YJ-Q041
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardGateServiceTest {

    private static final String USER = "user-1";
    private static final String SQL = "SELECT * FROM big_table";
    private static final double THRESHOLD = 0.5;
    private static final String MODEL_VERSION = "test-model-v1";

    @Mock private SimilarityService similarityService;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardSettingsResolver settingsResolver;

    private QueryGuardGateService service;

    @BeforeEach
    void setUp() {
        service = new QueryGuardGateService(similarityService, lifecycle, settingsResolver);
        // DbSource 단위 Query Guard 스위치 — 게이트는 이게 켜진 DbSource 에서만 판정한다(꺼져 있으면 skipped).
        // 아래 테스트들은 전부 "Query Guard 를 쓰는 DbSource"에서의 판정 로직을 검증하므로 기본 on.
        when(settingsResolver.enabledFor(any())).thenReturn(true);
        when(settingsResolver.similarityBlockThreshold(any())).thenReturn(THRESHOLD);
        when(settingsResolver.responseTopK(any())).thenReturn(3);
        // 판정 기록 경로 — 게이트는 SQL 행을 확보한 뒤 판정을 남긴다.
        // findOrCreate 는 행과 "새로 만들었는지"를 함께 돌려준다 — 게이트는 행만 쓰지만(.row())
        // 등록 화면은 그 flag 로 "등록됨"과 "이미 있었음"을 가른다.
        when(lifecycle.findOrCreate(anyLong(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> new QueryGuardSqlLifecycleService.Resolved(
                        QueryGuardSql.builder().id(1L)
                                .dbConnectionId(inv.getArgument(0)).sqlHash(inv.getArgument(2))
                                .state(inv.getArgument(3)).build(),
                        true));
        when(lifecycle.recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(QueryGuardVerdict.builder().id(1L).build());
        // 여기 이웃은 전부 보일 본문이 있는 것으로 둔다 — 무엇이 보이는가는 NearestSafeSqlShowsNoShapingTest 가 본다.
        when(lifecycle.shownNeighbors(anyList())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("PASS 는 실행 전이라 CANDIDATE 가 아니라 PENDING — candidate 는 실측이 있어야 성립")
    void evaluate_pass_createsPending_notCandidate() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(SimilarityResult.empty(MODEL_VERSION));

        service.evaluate(SQL, conn, USER, "wf-1");

        // CANDIDATE 로 만들면 실행된 적 없는 SQL 이 야간 승격 대상이 된다 — 에이전트가 tool 호출을
        // 포기하거나 SQL 이 에러로 죽어도 승격 큐에 남는다.
        verify(lifecycle).findOrCreate(anyLong(), anyString(), anyString(),
                eq(QueryGuardSqlState.PENDING), any());
    }

    @Test
    @DisplayName("실행이 끝나고 임계 안이면 그때 CANDIDATE 로 편입 — 실측과 함께 pool 에 들어간다")
    void recordActualOutcome_withinThreshold_promotesPendingToCandidate() {
        QueryGuardSql pendingRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.PENDING).build();
        when(lifecycle.findById(7L)).thenReturn(pendingRow);
        when(lifecycle.isTimeoutByCurrentThreshold(1L, 200L)).thenReturn(false);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordActualOutcome(7L, false, 200L);

        verify(lifecycle).recordExecution(eq(7L), eq(QueryGuardExecutionSource.LIVE), eq(200L), eq(false), eq(false));
        verify(lifecycle).transition(eq(pendingRow), eq(QueryGuardSqlState.CANDIDATE),
                eq(QueryGuardStateChangeReason.LIVE_PASS), eq(99L), any());
    }

    @Test
    @DisplayName("게이트는 통과시켰는데 실측이 임계를 넘겼다면 BLOCKED — 실측이 판정을 반증한다")
    void recordActualOutcome_overThreshold_blocksPending() {
        QueryGuardSql pendingRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.PENDING).build();
        when(lifecycle.findById(7L)).thenReturn(pendingRow);
        when(lifecycle.isTimeoutByCurrentThreshold(1L, 90_000L)).thenReturn(true);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordActualOutcome(7L, false, 90_000L);

        verify(lifecycle).transition(eq(pendingRow), eq(QueryGuardSqlState.BLOCKED),
                eq(QueryGuardStateChangeReason.LIVE_TIMEOUT), eq(99L), any());
        verify(lifecycle, never()).transition(any(), eq(QueryGuardSqlState.CANDIDATE), any(), any(), any());
    }

    @Test
    @DisplayName("차단 판정인데 관측 단계라 실행된 SQL 은 임계 안에 끝나도 BLOCKED 에 남는다 — 실측만 붙는다")
    void recordJudgedBlockOutcome_withinThreshold_keepsBlocked() {
        QueryGuardSql blockedRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.BLOCKED).build();
        when(lifecycle.findById(7L)).thenReturn(blockedRow);
        when(lifecycle.isTimeoutByCurrentThreshold(1L, 200L)).thenReturn(false);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordJudgedBlockOutcome(7L, false, 200L);

        verify(lifecycle).recordExecution(eq(7L), eq(QueryGuardExecutionSource.LIVE), eq(200L), eq(false), eq(false));
        verify(lifecycle, never()).transition(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("SAFE 는 라이브 timeout 으로 강등하지 않는다 — 기준점 강등은 야간 재검증이 소유")
    void recordActualOutcome_overThreshold_doesNotDemoteSafe() {
        QueryGuardSql safeRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.SAFE).build();
        when(lifecycle.findById(7L)).thenReturn(safeRow);
        when(lifecycle.isTimeoutByCurrentThreshold(1L, 90_000L)).thenReturn(true);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordActualOutcome(7L, false, 90_000L);

        // 관측은 남기되(사실) 상태는 그대로 — 라이브는 부하·락 경합으로 흔들린다.
        verify(lifecycle).recordExecution(eq(7L), eq(QueryGuardExecutionSource.LIVE), eq(90_000L), eq(true), eq(false));
        verify(lifecycle, never()).transition(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("transport 가 캡보다 먼저 끊은 라이브 실행은 캡 이상의 timeout 으로 남는다 — 파생 라벨과 timeout 기록이 어긋나지 않는다")
    void recordActualOutcome_transportCutBeforeCap_recordsAtLeastCap() {
        QueryGuardSql pendingRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.PENDING).build();
        when(lifecycle.findById(7L)).thenReturn(pendingRow);
        when(lifecycle.executeCapMs(1L)).thenReturn(60_000L);
        when(lifecycle.isTimeoutByCurrentThreshold(1L, 30_000L)).thenReturn(false);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordActualOutcome(7L, true, 30_000L);

        verify(lifecycle).recordExecution(eq(7L), eq(QueryGuardExecutionSource.LIVE), eq(60_000L), eq(true), eq(true));
        verify(lifecycle).transition(eq(pendingRow), eq(QueryGuardSqlState.BLOCKED),
                eq(QueryGuardStateChangeReason.LIVE_TIMEOUT), eq(99L), any());
    }

    @Test
    @DisplayName("캡을 넘겨 끊긴 라이브 실행은 실제 소요를 그대로 남긴다")
    void recordActualOutcome_cutAfterCap_keepsElapsed() {
        QueryGuardSql pendingRow = QueryGuardSql.builder().id(7L).dbConnectionId(1L)
                .state(QueryGuardSqlState.PENDING).build();
        when(lifecycle.findById(7L)).thenReturn(pendingRow);
        when(lifecycle.executeCapMs(1L)).thenReturn(60_000L);
        when(lifecycle.recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(QueryGuardExecution.builder().id(99L).build());

        service.recordActualOutcome(7L, true, 61_500L);

        verify(lifecycle).recordExecution(eq(7L), eq(QueryGuardExecutionSource.LIVE), eq(61_500L), eq(true), eq(true));
    }

    @Test
    @DisplayName("이웃 없음 = 판정 근거 없음이라 PASS, blocked 미기록")
    void evaluate_emptyNeighbors_passesNotBlocked() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt()))
                .thenReturn(SimilarityResult.empty(MODEL_VERSION));

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isFalse(); // 미성숙 pool → PASS(무판정 ≠ fail-closed)
        assertThat(decision.getLogId()).isEqualTo(1L);
        verify(lifecycle, never()).transition(any(), eq(QueryGuardSqlState.BLOCKED), any(), any(), any());
    }

    @Test
    @DisplayName("Query Guard 를 끈 연결은 유사도 모델이 죽어 있어도 skipped — fail-closed 보다 앞에서 끊긴다")
    void evaluate_queryGuardDisabledForConnection_skips_evenWhenSimilarityFails() {
        // Given: Query Guard 를 쓰지 않는 DbSource. 동시에 유사도 모델은 고장 나 있다 — 가드가 없거나 fail-closed
        // 경로보다 뒤에 있으면 BLOCK_SIMILARITY_UNAVAILABLE 로 차단된다("껐는데 막힌다").
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(settingsResolver.enabledFor(conn)).thenReturn(false);
        when(similarityService.searchTopK(any(), anyInt()))
                .thenThrow(new IllegalStateException("similarity backend down"));

        // When
        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        // Then: 판정 자체를 하지 않는다 — 차단도, 기록도 없다.
        assertThat(decision.isSkipped()).isTrue();
        assertThat(decision.isBlocked()).isFalse();
        verify(lifecycle, never()).findOrCreate(anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("사용자 정체성이 없어도 게이트가 켜진 연결이면 판정한다 — 판정은 빈 사용자로 기록된다")
    void evaluate_noUserId_stillJudgedAndRecordedWithoutUser() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(45L, "SELECT id FROM big_table", 0.9)), "wlknn-binary-v1", "BLOCK", "BLOCK",
                evidence(45L, 0.9, 123L, 0.95, "BLOCK", null)));

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, null, "wf-1");

        assertThat(decision.isSkipped()).isFalse();
        assertThat(decision.isBlocked()).isTrue();
        verify(lifecycle).recordVerdict(anyLong(), eq(QueryGuardSqlLifecycleService.VERDICT_BLOCK),
                any(), any(), any(), eq(null), eq("wf-1"), any());
    }

    @Test
    @DisplayName("PASS 경로에는 성숙 조회를 얹지 않는다 — 게이트는 모든 SQL 실행 직전 경로")
    void evaluate_advisoryPass_doesNotQueryPoolSize() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(7L, "SELECT * FROM big_table", 0.9)), "wlknn-binary-v1",
                "PASS", "PASS", evidence(7L, 0.9, 123L, 0.3, "PASS", null)));
        when(settingsResolver.minSafePoolSize(any())).thenReturn(20);

        service.evaluate(SQL, conn, USER, "wf-1");

        verify(lifecycle, never()).countByState(anyLong(), any());
    }

    // ── 권고 판정 경로(wlknn) ────────────────────────────────────────────

    private static SimilarityResult.Evidence evidence(Long fastId, double fastSim, Long slowId, double slowSim,
                                                       String v1, String rule) {
        return new SimilarityResult.Evidence(fastId, fastSim, slowId, slowSim, v1, rule,
                List.of("agg", "join"), List.of(), List.of());
    }

    @Test
    @DisplayName("권고 BLOCK 은 top-1 점수가 높아도 BLOCK — 점수는 이력 순위일 뿐 임계 판정 대상이 아니다")
    void evaluate_advisoryBlock_blocksDespiteHighTopScore() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        Neighbor near = new Neighbor(45L, "SELECT id FROM big_table WHERE dt = '2026-01-01'", 0.9);
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(near), "wlknn-binary-v1", "BLOCK", "BLOCK",
                evidence(45L, 0.9, 123L, 0.95, "BLOCK", null)));
        // 실리는 이웃은 그 자신이 이 DB Source 에서 통과하는 것이다.
        when(similarityService.searchTopK(argThat(q -> q != null && near.safeSql().equals(q.physicalSql())), anyInt()))
                .thenReturn(new SimilarityResult(List.of(near), "wlknn-binary-v1", "PASS", "PASS",
                        evidence(45L, 1.0, 123L, 0.95, "PASS", null)));
        // pool 은 성숙 임계 미달 — 증거 있는 BLOCK 에는 가드가 걸리지 않아야 한다.
        when(settingsResolver.minSafePoolSize(any())).thenReturn(20);
        when(lifecycle.countByState(conn.getId(), QueryGuardSqlState.SAFE)).thenReturn(3L);

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getNeighbors()).containsExactly(near);
        assertThat(decision.getRationale().get(0))
                .startsWith("wlknn BLOCK:").contains("0.9500").contains("sql 123").contains("0.9000").contains("sql 45");
        verify(lifecycle, never()).countByState(anyLong(), any()); // 증거 있는 BLOCK: 가드 조회 자체가 없다
        verify(lifecycle).recordVerdict(anyLong(), eq(QueryGuardSqlLifecycleService.VERDICT_BLOCK),
                eq(0.9), eq(THRESHOLD), eq("wlknn-binary-v1"), any(), any(), any());
    }

    @Test
    @DisplayName("권고 PASS 는 top-1 점수가 임계 미만이어도 PASS — threshold 는 기록만 되고 적용되지 않는다")
    void evaluate_advisoryPass_passesDespiteLowTopScore() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        Neighbor near = new Neighbor(45L, "SELECT id FROM big_table", 0.2);
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(near), "wlknn-binary-v1", "PASS", "PASS",
                evidence(45L, 0.2, 123L, 0.1, "PASS", null)));

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.getRationale().get(0)).startsWith("wlknn PASS:").contains("sql 45").contains("sql 123");
        verify(lifecycle, never()).transition(any(), eq(QueryGuardSqlState.BLOCKED), any(), any(), any());
        verify(lifecycle).recordVerdict(anyLong(), eq(QueryGuardSqlLifecycleService.VERDICT_PASS),
                eq(0.2), eq(THRESHOLD), eq("wlknn-binary-v1"), any(), any(), any());
    }

    @Test
    @DisplayName("접힌 REVIEW(익숙한 이웃 없음) 는 최소 건수 가드를 따른다 — 미성숙 pool 이면 PASS_IMMATURE")
    void evaluate_advisoryFoldedReview_obeysMinPoolGuard() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(45L, "SELECT id FROM big_table", 0.41)), "wlknn-binary-v1", "BLOCK", "REVIEW",
                evidence(45L, 0.41, 123L, 0.3, "REVIEW", null)));
        when(settingsResolver.minSafePoolSize(any())).thenReturn(20);
        when(lifecycle.countByState(conn.getId(), QueryGuardSqlState.SAFE)).thenReturn(3L);

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.getRationale().get(0)).contains("nothing familiar").contains("immature (< 20)");
        verify(lifecycle).recordVerdict(anyLong(), eq(QueryGuardSqlLifecycleService.VERDICT_PASS_IMMATURE),
                any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("접힌 REVIEW + 성숙 pool → BLOCK, rationale 은 REVIEW->BLOCK 과 최고 유사도를 찍는다")
    void evaluate_advisoryFoldedReview_maturePool_blocks() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(45L, "SELECT id FROM big_table", 0.41)), "wlknn-binary-v1", "BLOCK", "REVIEW",
                evidence(45L, 0.41, null, 0.0, "REVIEW", null)));
        when(settingsResolver.minSafePoolSize(any())).thenReturn(20);
        when(lifecycle.countByState(conn.getId(), QueryGuardSqlState.SAFE)).thenReturn(42L);

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getRationale().get(0)).isEqualTo("wlknn REVIEW->BLOCK: nothing familiar (best 0.4100)");
    }

    /**
     * ⚠️ 점수는 이력 순위일 뿐 차단 기준이 아니다 — 판정이 없다는 것은 판정측 이력이 비어 판정할
     * 재료가 없었다는 뜻이라 PASS 다. 여기서 점수에 임계를 걸면 pool 이 도착하기 전 트래픽이
     * "안 닮았다"는 이유로 막힌다.
     */
    @Test
    @DisplayName("권고 판정이 없으면 낮은 점수여도 PASS — 임계로 차단하지 않는다")
    void evaluate_noVerdict_passesWithoutApplyingThreshold() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenReturn(new SimilarityResult(
                List.of(new Neighbor(7L, "SELECT id FROM big_table", 0.2)), MODEL_VERSION, null, null, null));
        when(settingsResolver.minSafePoolSize(any())).thenReturn(0);

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.isSimilarityBlock()).isFalse();
        verify(lifecycle).recordVerdict(anyLong(), eq(QueryGuardSqlLifecycleService.VERDICT_PASS_NO_BASELINE),
                any(), any(), any(), any(), any(), any());
    }

    /**
     * ⚠️ 판정에 <b>도달하지 못한 것</b>과 판정이 <b>이웃을 못 찾은 것</b>은 반대로 착지한다 —
     * 앞은 BLOCK, 뒤는 PASS({@code evaluate_emptyNeighbors_passesNotBlocked}). 이 갈림이 무너지면
     * 판정기가 죽은 동안 게이트가 통째로 열린다. 판정 impl 은 그래서 읽지 못한 질의를 빈 결과가
     * 아니라 {@link SimilarityUnavailableException} 으로 올린다.
     */
    @Test
    @DisplayName("판정에 도달하지 못하면 fail-closed BLOCK — 어느 테이블에도 행을 남기지 않는다")
    void evaluate_similarityUnavailable_failsClosedWithoutRecording() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt()))
                .thenThrow(new SimilarityUnavailableException(
                        "판정 입력을 만들지 못했다", new IllegalStateException("읽히지 않는 SQL")));

        QueryGuardGateDecision decision = service.evaluate(SQL, conn, USER, "wf-1");

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getFailClosedReason())
                .isEqualTo(QueryGuardGateDecision.BLOCK_SIMILARITY_UNAVAILABLE);
        assertThat(decision.isSimilarityBlock())
                .as("인프라 실패는 유사도 미달이 아니다 — 둘을 섞으면 화면이 '닮은 게 없다'로 읽는다")
                .isFalse();
        assertThat(decision.getErrorMessageText()).isEqualTo("Query Guard: similarity unavailable");
        // 판정에 도달하지 못했으므로 top_score·applied_threshold·model_version 이 전부 없다 —
        // 그 상태로 남긴 행은 "판정한 적 있음" 으로 읽힌다.
        verify(lifecycle, never()).findOrCreate(anyLong(), anyString(), anyString(), any(), any());
        verify(lifecycle, never()).recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any());
    }

}
