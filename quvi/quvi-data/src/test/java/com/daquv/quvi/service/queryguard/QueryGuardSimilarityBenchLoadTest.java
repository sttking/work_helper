package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.entity.QueryGuardExecution;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Bench 적재가 <b>무엇을 실어 보내는가</b>. 이 계약은 engine 통로를 겨냥한
 * wire 테스트가 잠그고 있었고, 통로가 사라지면서 잠금만 함께 사라졌다 — 그러나 여기 있는 다섯은
 * 통로가 아니라 <b>서비스의 규칙</b>이라 in-process 가 된 뒤에도 그대로 살아 있다.
 *
 * <p>다섯 다 어긋나도 <b>에러가 나지 않는다</b>. 하니스가 조용히 다른 것을 재고, 화면은 잰 것처럼
 * 보인다:
 * <ul>
 *   <li>중단하면 적재를 <b>아예 보내지 않는다</b> — full replace 라 반쪽을 밀면 bank 가 덮인다.</li>
 *   <li>풀 항목의 실측은 <b>서버가 이력에서 읽는다</b> — 브라우저가 함께 보낸 값을 믿지 않는다.</li>
 *   <li>측정이 없으면 실측 자리를 <b>비운다</b> — 0ms 로 채우면 판정측에 "가장 빠른 것" 이 된다.</li>
 *   <li>운영자 강등 행의 파생 실측은 <b>라이브 적재와 같은 규칙</b>이다 — 갈리면 하니스가 라이브와
 *       반대로 판정한다.</li>
 *   <li>끝나면 runId 를 <b>놓아준다</b> — runId 는 매번 새 값이라 남기면 단조 증가한다.</li>
 * </ul>
 *
 * Rule: YJ-Q016, YJ-Q027, YJ-Q037, YJ-Q039
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Bench 테스트 집합 적재")
class QueryGuardSimilarityBenchLoadTest {

    private static final String USER = "u-1";
    private static final long CONN = 7L;

    @Mock private DbSourceService dbConnectionService;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardSqlRepository sqlRepository;
    @Mock private QueryGuardExecutionRepository executionRepository;
    @Mock private TextStoreService textStoreService;

    /** 실물을 쓴다 — 진행·중단은 상태 기계라 모킹하면 잠글 것이 없어진다. */
    private final QueryGuardBenchLoadRegistry loadRegistry = new QueryGuardBenchLoadRegistry();
    private final RecordingSimilarity similarity = new RecordingSimilarity();

    private QueryGuardSimilarityBenchService service;

    /**
     * <b>실린 것</b>을 붙든다 — 잠그는 것이 나가는 pool 의 모양이라 통째로 모킹하면 잴 것이 없다.
     * 적재만 가로채고 색인은 실물에 맡긴다.
     */
    private static final class RecordingSimilarity extends SimilarityService {
        private final List<List<SafePoolEntry>> pushes = new ArrayList<>();

        RecordingSimilarity() {
            super(unusedSource());
        }

        @Override
        public int replaceBenchPool(long dbConnectionId, String dialect, List<SafePoolEntry> pool) {
            pushes.add(List.copyOf(pool));
            return super.replaceBenchPool(dbConnectionId, dialect, pool);
        }

        List<SafePoolEntry> lastPush() {
            return pushes.isEmpty() ? List.of() : pushes.get(pushes.size() - 1);
        }
    }

    /** ⛔ Bench bank 는 권위에서 채우지 않는다 — 이 provider 가 불리면 그 격리가 깨진 것이다. */
    @SuppressWarnings("unchecked")
    private static ObjectProvider<SafePoolSource> unusedSource() {
        return mock(ObjectProvider.class);
    }

    @BeforeEach
    void setUp() {
        service = new QueryGuardSimilarityBenchService(dbConnectionService, lifecycle, sqlRepository,
                executionRepository, textStoreService, loadRegistry, similarity);
        when(dbConnectionService.findById(CONN)).thenReturn(Optional.of(DbSource.builder().dbType(DbType.POSTGRESQL).build()));
        when(lifecycle.declaredSlowMeasurement(anyLong(), anyList())).thenReturn(Map.of());
        when(lifecycle.executeCapMs(CONN)).thenReturn(30_000L);
    }

    // ── 중단 ────────────────────────────────────────────────────────────────

    /**
     * ⚠️ 반쪽을 밀어 넣으면 bank 가 <b>반쪽으로 덮인다</b> — 그 뒤의 프로브는 지운 적 없는 항목이
     * 사라진 pool 을 재면서 화면에는 정상으로 보인다. 안 보내면 엔드포인트는 직전 상태 그대로다.
     */
    @Test
    @DisplayName("중단하면 적재를 아예 보내지 않는다")
    void cancelledLoadPushesNothing() {
        String runId = "run-cancel-1";
        when(lifecycle.readSql(1L)).thenAnswer(invocation -> {
            loadRegistry.cancel(CONN, runId);
            return "SELECT 1 FROM a";
        });

        Map<String, Object> out = service.loadTestSet(USER, CONN, List.of(
                Map.of("id", 1),
                Map.of("id", -2, "sql", "SELECT 2 FROM b"),
                Map.of("id", -3, "sql", "SELECT 3 FROM c")), runId);

        assertThat(out.get("cancelled")).isEqualTo(true);
        assertThat(out.get("prepared")).isEqualTo(1);
        assertThat(out.get("sent")).isEqualTo(0);
        assertThat(similarity.pushes).as("반쪽이라도 나갔으면 bank 가 덮인다").isEmpty();
    }

    /**
     * ⚠️ 끝난 뒤의 {@code found()==false} 만 보면 아무것도 안 잠긴다 — 레지스트리는 <b>모르는
     * runId 에도</b> false 를 준다({@code Snapshot.missing()}). 그래서 적재가 도는 <b>중간에</b>
     * 등록돼 있었다는 것을 먼저 확인하고, 그 뒤에 사라졌음을 본다.
     */
    @Test
    @DisplayName("중단 없는 적재는 runId 를 놓아준다 — runId 는 매번 새 값이라 남기면 단조 증가한다")
    void completedLoadReleasesTheRun() {
        String runId = "run-ok-1";
        List<Boolean> foundDuringLoad = new ArrayList<>();
        when(lifecycle.readSql(5L)).thenAnswer(invocation -> {
            foundDuringLoad.add(loadRegistry.snapshot(CONN, runId).found());
            return "SELECT 1 FROM a";
        });

        service.loadTestSet(USER, CONN, List.of(Map.of("id", 5)), runId);

        assertThat(foundDuringLoad)
                .as("적재 중에 등록조차 안 돼 있었다면 뒤의 false 는 '놓아줬다'가 아니다")
                .containsExactly(true);
        assertThat(loadRegistry.snapshot(CONN, runId).found()).isFalse();
    }

    // ── 실측의 출처 ──────────────────────────────────────────────────────────

    /**
     * ⚠️ 브라우저 값을 믿으면 하니스가 <b>화면이 말한 대로</b> 판정한다 — 재고 있는 것이 모델이
     * 아니라 입력이 된다.
     */
    @Test
    @DisplayName("풀 항목의 실측은 서버가 이력에서 읽는다 — 브라우저가 함께 보낸 값을 믿지 않는다")
    void poolItemMeasurementComesFromTheServer() {
        when(executionRepository.findBySqlIdInOrderByObservedAtDesc(List.of(42L)))
                .thenReturn(List.of(QueryGuardExecution.builder()
                        .sqlId(42L).executionTimeMs(1500L).timedOut(false).build()));
        when(lifecycle.readSql(42L)).thenReturn("SELECT 1 FROM a");

        Map<String, Object> out = service.loadTestSet(USER, CONN,
                List.of(Map.of("id", 42, "execMs", 9)), null);

        assertThat(similarity.lastPush()).singleElement()
                .satisfies(entry -> {
                    assertThat(entry.executionTimeMs()).isEqualTo(1500L);
                    assertThat(entry.timedOut()).isFalse();
                });
        assertThat(out.get("withMeasurement")).isEqualTo(1);
    }

    @Test
    @DisplayName("풀 밖 추가 항목은 브라우저가 잰 값을 쓴다 — 이력에 없는 항목이다")
    void addedItemUsesTheBrowserMeasurement() {
        service.loadTestSet(USER, CONN, List.of(
                Map.of("id", -1, "sql", "SELECT 1 FROM a", "execMs", 250, "timedOut", false)), null);

        assertThat(similarity.lastPush()).singleElement()
                .extracting(SafePoolEntry::executionTimeMs).isEqualTo(250L);
    }

    /** ⚠️ 0ms 로 채우면 판정측에 "가장 빠른 것" 이 되어, 아무것도 모르는 행이 기준점이 된다. */
    @Test
    @DisplayName("측정이 없으면 실측 자리를 비운다 — 0ms 는 '가장 빠름' 이 된다")
    void missingMeasurementLeavesTheSlotEmpty() {
        service.loadTestSet(USER, CONN, List.of(Map.of("id", -1, "sql", "SELECT 1 FROM a")), null);

        assertThat(similarity.lastPush()).singleElement().satisfies(entry -> {
            assertThat(entry.hasMeasurement()).isFalse();
            assertThat(entry.executionTimeMs()).isNull();
            assertThat(entry.timedOut()).isNull();
        });
    }

    /**
     * 실측 없이 느린 증거인 행(운영자 강등)의 소요는 <b>규칙 소유자에게 묻는다</b>
     * ({@code QueryGuardSqlLifecycleService.declaredSlowMeasurement}). 여기서 따로 파생하면 그 행이
     * Bench 에서만 "측정 없음 = 빠름" 으로 실려, 하니스가 라이브와 <b>반대로</b> 판정한다.
     */
    @Test
    @DisplayName("운영자 강등 행의 파생 실측은 라이브 적재와 같은 규칙을 탄다")
    void operatorDemotedRowCarriesTheDerivedMeasurement() {
        when(lifecycle.declaredSlowMeasurement(CONN, List.of(77L))).thenReturn(Map.of(77L, 30_000L));
        when(lifecycle.readSql(77L)).thenReturn("SELECT heavy FROM t");
        when(executionRepository.findBySqlIdInOrderByObservedAtDesc(List.of(77L)))
                .thenReturn(List.of());

        service.loadTestSet(USER, CONN, List.of(Map.of("id", 77)), null);

        assertThat(similarity.lastPush()).singleElement().satisfies(entry -> {
            assertThat(entry.timedOut()).isTrue();
            assertThat(entry.executionTimeMs()).isEqualTo(30_000L);
        });
    }
}
