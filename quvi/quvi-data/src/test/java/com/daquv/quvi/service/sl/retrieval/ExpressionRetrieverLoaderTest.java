package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.SemanticExpressionRepository;

/**
 * Purpose: invariant — retriever 인덱스는 SL Version 에 묶인다:
 *          `ExpressionRetrieverLoader` 의 cache + invalidation contract:
 *          (1) **per-versionId cache**: 같은 versionId 반복 호출 → 동일 instance 반환 + repository
 *              1회만 조회 (in-memory index 재사용 — branch 별 hot-path 성능),
 *          (2) **invalidate per-versionId**: 해당 versionId 만 cache 에서 제거, 다른 version
 *              cache 보존 (운영 중 한 branch 의 expression 변경이 다른 branch invalidate X),
 *          (3) **invalidateAll**: 전체 clear (config 변경 / weight 재로딩 시).
 *          invariant — "Retriever 인덱스는 SL Version 에 묶인다" 가 곧 cache key 와 동일
 *          해야 한다는 의미. cache key 가 versionId 와 다른 무엇 (예: dbConnectionId 만, user 만)
 *          이 되면 같은 versionId 의 다른 user 호출이 stale index 받음.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-I7, SLR-I14
 */
@ExtendWith(MockitoExtension.class)
class ExpressionRetrieverLoaderTest {

    @Mock
    private SemanticExpressionRepository expressionRepository;

    @Mock
    private RetrievalConfigService retrievalConfigService;

    @Mock
    private ExpressionEvalCaseLabelLoader evalCaseLabelLoader;

    // 라벨 warm-up 이 넘겨지는 dbExecutor — 쌓아만 두고 테스트가 원할 때 돌린다.
    private final List<Runnable> labelBuilds = new ArrayList<>();

    private ExpressionRetrieverLoader loader;

    @BeforeEach
    void setUp() {
        loader = new ExpressionRetrieverLoader(expressionRepository, retrievalConfigService, evalCaseLabelLoader,
                new LabelCacheWarmupTrigger(evalCaseLabelLoader, labelBuilds::add));
        // 라벨이 지어져 label loader 에 담긴 상태가 기본이다 — 실패를 보는 테스트만 덮어쓴다.
        lenient().when(evalCaseLabelLoader.cachedCorpusByExpressionId(anyLong()))
                .thenReturn(Optional.of(Map.of()));
    }

    @Test
    @DisplayName("load: 같은 versionId 반복 호출은 cache hit — repository 1회만 조회")
    void loadReturnsCachedInstance() {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "x")));

        ExpressionRetriever first = loader.load(versionId);
        ExpressionRetriever second = loader.load(versionId);

        assertThat(first).isSameAs(second);
        verify(expressionRepository, times(1))
                .findByVersionIdOrderByExpressionIdAsc(versionId);
    }

    @Test
    @DisplayName("invalidate: 해당 versionId 만 캐시에서 제거되고 다음 load는 다시 빌드")
    void invalidateRebuildsOnNextLoad() {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "x")));

        ExpressionRetriever first = loader.load(versionId);
        loader.invalidate(versionId);
        ExpressionRetriever second = loader.load(versionId);

        assertThat(first).isNotSameAs(second);
        verify(expressionRepository, times(2))
                .findByVersionIdOrderByExpressionIdAsc(versionId);
    }

    @Test
    @DisplayName("incident — corpus 변경 통보를 받으면 색인을 버린다 (2026-07-30)")
    void corpusChangedRebuildsOnNextLoad() {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "x")));

        ExpressionRetriever first = loader.load(versionId);
        // EvalCase CRUD 는 label cache 만 incremental 갱신해 VersionChanged 가 안 뜬다 —
        // 이 이벤트가 색인이 stale 을 아는 유일한 경로.
        loader.onCorpusChanged(new ExpressionCorpusChanged(versionId));

        assertThat(loader.load(versionId)).isNotSameAs(first);
        verify(expressionRepository, times(2))
                .findByVersionIdOrderByExpressionIdAsc(versionId);
    }

    @Test
    @DisplayName("invalidate: 다른 versionId 의 캐시는 보존")
    void invalidateDoesNotAffectOtherVersions() {
        Long v100 = 100L;
        Long v200 = 200L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(v100))
                .thenReturn(List.of(expression(1L, "v100", "x")));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(v200))
                .thenReturn(List.of(expression(2L, "v200", "y")));

        ExpressionRetriever r100 = loader.load(v100);
        ExpressionRetriever r200 = loader.load(v200);
        loader.invalidate(v100);
        ExpressionRetriever r200Again = loader.load(v200);

        assertThat(r200).isSameAs(r200Again);
        verify(expressionRepository, times(1))
                .findByVersionIdOrderByExpressionIdAsc(v200);
    }

    @Test
    @DisplayName("invalidateAll: 모든 versionId 캐시 제거")
    void invalidateAllClearsEverything() {
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(anyLong()))
                .thenReturn(List.of(expression(1L, "x", "y")));

        loader.load(100L);
        loader.load(200L);
        loader.invalidateAll();
        loader.load(100L);
        loader.load(200L);

        verify(expressionRepository, times(2))
                .findByVersionIdOrderByExpressionIdAsc(100L);
        verify(expressionRepository, times(2))
                .findByVersionIdOrderByExpressionIdAsc(200L);
    }

    @Test
    @DisplayName("load(null): repository 호출 없이 빈 retriever 반환")
    void loadWithNullVersionReturnsEmpty() {
        ExpressionRetriever retriever = loader.load(null);

        assertThat(retriever).isNotNull();
        assertThat(retriever.corpusSize()).isZero();
        verify(expressionRepository, never())
                .findByVersionIdOrderByExpressionIdAsc(any());
    }

    @Test
    @DisplayName("invalidate(null): no-op")
    void invalidateNullIsNoop() {
        loader.invalidate(null);
        verify(expressionRepository, never())
                .findByVersionIdOrderByExpressionIdAsc(any());
    }

    @Test
    @DisplayName("build: 색인 본문은 expr 안 주석이다 — 주석 속 인용 괄호는 벗긴다")
    void buildIndexesCommentText() {
        Long versionId = 100L;
        List<SemanticExpression> exprs = List.of(expression(1L, "외화 송금",
                "/* 외화 송금 건수 — [[DEPOSIT_CONTRACT.ICN]] */ COUNT(*)"));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(exprs);

        ExpressionRetriever retriever = loader.load(versionId);

        assertThat(retriever).isNotNull();
    }

    @Test
    @DisplayName("build: 같은 expr body 를 가진 중복 row 는 corpus 에서 1개로 정규화 — topK 슬롯 손실 방지")
    void buildDedupsByExprBody() {
        Long versionId = 100L;
        // 같은 body 를 가진 row 3개 + 고유 body 2개 = 5 row → corpus 3 entries 여야 함
        List<SemanticExpression> exprs = List.of(
                expression(1L, "desc-a", "SUM(amount)"),
                expression(2L, "desc-b", "SUM(amount)"),
                expression(3L, "desc-c", "SUM(amount)"),
                expression(4L, "desc-d", "AVG(price)"),
                expression(5L, "desc-e", "MAX(qty)"));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(exprs);

        ExpressionRetriever retriever = loader.load(versionId);

        assertThat(retriever.corpusSize()).isEqualTo(3);
    }

    @Test
    @DisplayName("build: null/blank expr body 는 corpus 에서 제외")
    void buildSkipsNullOrBlankBody() {
        Long versionId = 100L;
        List<SemanticExpression> exprs = List.of(
                expression(1L, "desc-a", "SUM(amount)"),
                expression(2L, "desc-b", null),
                expression(3L, "desc-c", "   "),
                expression(4L, "desc-d", "AVG(price)"));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(exprs);

        ExpressionRetriever retriever = loader.load(versionId);

        assertThat(retriever.corpusSize()).isEqualTo(2);
    }

    @Test
    @DisplayName("property — 라벨이 cold 인 version 의 프롬프트 경로는 라벨 build 를 끝까지 기다리지 않고, "
            + "warm-up 은 하나만 걸며, 라벨이 서면 gold 질문 corpus 를 실은 색인으로 바뀐다")
    void promptPathDoesNotWaitForColdLabelBuild() {
        Long versionId = 100L;
        ReflectionTestUtils.setField(loader, "labelWait", Duration.ofMillis(20));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "/* 외화 송금 건수 */ COUNT(*)")));
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId)).thenReturn(Optional.empty());

        ExpressionRetriever cold = loader.loadForPrompt(versionId);
        ExpressionRetriever stillCold = loader.loadForPrompt(versionId);

        assertThat(cold.entries()).singleElement()
                .extracting(ExpressionRetriever.Entry::evalCasesText).isEqualTo("");
        assertThat(stillCold).as("gold 질문 없이 지은 색인은 캐시에 앉지 않는다").isNotSameAs(cold);
        assertThat(labelBuilds).as("같은 version 의 라벨 warm-up 은 하나만 걸린다").hasSize(1);

        labelBuilds.remove(0).run();
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId))
                .thenReturn(Optional.of(Map.of(1L, "지난달 외화 송금 몇 건")));

        ExpressionRetriever warm = loader.loadForPrompt(versionId);

        assertThat(warm.entries()).singleElement()
                .extracting(ExpressionRetriever.Entry::evalCasesText).isEqualTo("지난달 외화 송금 몇 건");
        assertThat(loader.loadForPrompt(versionId)).isSameAs(warm);
        assertThat(labelBuilds).isEmpty();
    }

    @Test
    @DisplayName("incident — 라벨 build 가 실패한 load 의 색인은 캐시에 앉지 않아 다음 load 가 라벨부터 다시 짓는다 (#2551)")
    void loadDoesNotCacheIndexBuiltWithoutLabels() {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "/* 외화 송금 건수 */ COUNT(*)")));
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId)).thenReturn(Optional.empty());

        ExpressionRetriever failed = loader.load(versionId);

        assertThat(loader.load(versionId)).isNotSameAs(failed);
        verify(evalCaseLabelLoader, times(2)).loadCorpusByExpressionId(versionId);

        when(evalCaseLabelLoader.loadCorpusByExpressionId(versionId)).thenReturn(Map.of(1L, "지난달 외화 송금 몇 건"));
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId))
                .thenReturn(Optional.of(Map.of(1L, "지난달 외화 송금 몇 건")));
        ExpressionRetriever labelled = loader.load(versionId);

        assertThat(labelled.entries()).singleElement()
                .extracting(ExpressionRetriever.Entry::evalCasesText).isEqualTo("지난달 외화 송금 몇 건");
        assertThat(loader.load(versionId)).isSameAs(labelled);
    }

    @Test
    @DisplayName("incident — 프롬프트 경로가 라벨 warm-up 실패 뒤 담은 색인을 load 는 받지 않고 라벨부터 다시 짓는다 (#2551)")
    void loadRebuildsOverPromptPathIndexWithoutLabels() {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "/* 외화 송금 건수 */ COUNT(*)")));
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId)).thenReturn(Optional.empty());
        // warm-up 이 그 자리에서 끝나지만(실패) 라벨은 담기지 않는다
        ExpressionRetrieverLoader loader = new ExpressionRetrieverLoader(expressionRepository,
                retrievalConfigService, evalCaseLabelLoader,
                new LabelCacheWarmupTrigger(evalCaseLabelLoader, Runnable::run));
        ExpressionRetriever withoutLabels = loader.loadForPrompt(versionId);
        assertThat(loader.loadForPrompt(versionId))
                .as("프롬프트 경로는 TTL 동안 다시 짓지 않는다").isSameAs(withoutLabels);

        when(evalCaseLabelLoader.loadCorpusByExpressionId(versionId)).thenReturn(Map.of(1L, "지난달 외화 송금 몇 건"));
        when(evalCaseLabelLoader.cachedCorpusByExpressionId(versionId))
                .thenReturn(Optional.of(Map.of(1L, "지난달 외화 송금 몇 건")));
        ExpressionRetriever labelled = loader.load(versionId);

        assertThat(labelled).isNotSameAs(withoutLabels);
        assertThat(loader.loadForPrompt(versionId)).isSameAs(labelled);
    }

    @Test
    @DisplayName("invariant — load 가 라벨을 짓는 동안에도 invalidate 는 기다리지 않고, 그 전 입력으로 지은 색인은 담기지 않는다")
    void invalidateDoesNotWaitForLabelBuildInLoad() throws Exception {
        Long versionId = 100L;
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId))
                .thenReturn(List.of(expression(1L, "외화 송금", "x")));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean releasedBeforeTimeout = new AtomicBoolean();
        when(evalCaseLabelLoader.loadCorpusByExpressionId(versionId)).thenAnswer(inv -> {
            if (entered.getCount() > 0) {
                entered.countDown();
                releasedBeforeTimeout.set(release.await(10, TimeUnit.SECONDS));
            }
            return Map.of();
        });

        CompletableFuture<ExpressionRetriever> building =
                CompletableFuture.supplyAsync(() -> loader.load(versionId));
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        // 라벨 build 가 bin lock 안에 있으면 이 호출이 그 끝까지 묶여 release 가 늦는다
        loader.onCorpusChanged(new ExpressionCorpusChanged(versionId));
        release.countDown();
        ExpressionRetriever stale = building.get(10, TimeUnit.SECONDS);

        assertThat(releasedBeforeTimeout).as("invalidate 가 라벨 build 를 기다렸다").isTrue();
        assertThat(loader.load(versionId)).isNotSameAs(stale);
    }

    private static SemanticExpression expression(Long id, String name, String expr) {
        SemanticExpression e = SemanticExpression.builder()
                .versionId(100L)
                .name(name == null ? "expression_" + id : name)
                .expr(expr)
                .build();
        ReflectionTestUtils.setField(e, "expressionId", id);
        return e;
    }
}
