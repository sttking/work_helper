package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchResultItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;

/**
 * Purpose: invariant — eval ground truth 는 gold SQL 에서 자동 추출된다 — 그 *inference-time*
 *          enrichment 흐름:
 *          `ExpressionEvalCaseLabelLoader` 가 gold EvalCase 의 자연어 question 을 분석기
 *          `match_expressions` batch 로 분석해 expression 별 evalCasesText (BM25 corpus 보강
 *          용) 를 생성. `ExpressionRetriever` 의 `evalCasesText` 입력의 *생산자*.
 *          본 loader 의 정합성이 깨지면 (label 매핑 잘못 / batch 결과 잘못 라우팅) gold SQL 의
 *          natural language ground truth 가 retrieval signal 로 흘러가지 못해 production
 *          retrieval recall 저하. `ExpressionRetrieverTest.evalCasesTextEnrichesBm25Corpus`
 *          가 소비자 쪽 invariant.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: UNI-I8, SLR-I6, SLR-I7
 */
@ExtendWith(MockitoExtension.class)
class ExpressionEvalCaseLabelLoaderTest {

    private static final Long VERSION_ID = 42L;
    private static final Integer DB_CONNECTION_ID = 7;
    private static final Long UNIVERSE_ID = 907L;
    private static final String DIALECT = "postgres";

    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private ExpressionEvalCaseLabelLoader loader;

    @BeforeEach
    void setUpVersionAndConnection() {
        LayerVersion lv = mockLayerVersion(VERSION_ID, DB_CONNECTION_ID);
        lenient().when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(lv));
        lenient().when(layerVersionRepository.findByUniverseIdOrderByVersionDesc(UNIVERSE_ID))
                .thenReturn(List.of(lv));

        DbSource conn = mock(DbSource.class);
        lenient().when(conn.resolveDialect()).thenReturn(DIALECT);
        lenient().when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(conn));
        lenient().when(universeService.dialectHintForUniverse(any())).thenCallRealMethod();

        lenient().when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(
                        expression(101L, "expr_a"),
                        expression(102L, "expr_b")));
    }

    @Test
    @DisplayName("build chunks tests into BATCH_CHUNK_SIZE-sized batch calls")
    void buildChunksRequestsBySize() {
        List<EvalCase> tests = generateTests(250);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));

        // 모든 batch 가 evalCaseId 마다 expression 101 매칭 반환 — 결정적인 sanity check.
        stubBatchEcho(matched -> List.of(101L));

        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        assertThat(expected).hasSize(250);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MatchExpressionsBatchItem>> chunkCaptor = ArgumentCaptor.forClass(List.class);
        verify(evalCaseSqlAnalyzer, times(2))
                .matchExpressionsBatchAsync(eq(VERSION_ID), chunkCaptor.capture(), anyList(), eq(DIALECT));
        List<List<MatchExpressionsBatchItem>> calls = chunkCaptor.getAllValues();
        // 250 tests / 200 chunk size = 200 + 50.
        assertThat(calls.get(0)).hasSize(200);
        assertThat(calls.get(1)).hasSize(50);
    }

    @Test
    @DisplayName("incident 2026-08-21 — 좌표를 못 정해도 라벨은 만든다 (방언은 힌트일 뿐)")
    void buildsLabelsWhenNoDbConnectionResolves() {
        // 좌표 해석이 답을 못 내는 상태. 소스를 여럿 든 범위가 여기 걸려 라벨 인덱스가 통째로 비어
        // 있었고, 그 상태는 실패로 보이지 않았다 — 빈 인덱스는 "후보 없음"과 구별되지 않는다.
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());
        List<EvalCase> tests = generateTests(2);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), isNull()))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<MatchExpressionsBatchResultItem> out = new ArrayList<>(items.size());
                    for (MatchExpressionsBatchItem it : items) {
                        out.add(new MatchExpressionsBatchResultItem(it.id(), List.of(101L), null));
                    }
                    return CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(out));
                });

        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID))
                .as("라벨이 딛는 것은 gold SQL 과 expression 본문이다 — 방언이 없다고 접으면 안 된다")
                .containsOnlyKeys(1L, 2L);
        // 방언 없이 분석을 부른다 — 좌표가 없다는 사실이 파싱 정확도로만 새어 나가야 한다.
        verify(evalCaseSqlAnalyzer, times(1))
                .matchExpressionsBatchAsync(eq(VERSION_ID), anyList(), anyList(), isNull());
    }

    @Test
    @DisplayName("build skips per-item error and keeps successful tests")
    void buildSkipsPerItemError() {
        List<EvalCase> tests = generateTests(3);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));

        // evalCaseId 1 → matched [101], evalCaseId 2 → error, evalCaseId 3 → matched [102].
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<MatchExpressionsBatchResultItem> out = new ArrayList<>();
                    for (MatchExpressionsBatchItem it : items) {
                        if (it.id() == 2L) {
                            out.add(new MatchExpressionsBatchResultItem(it.id(), List.of(), "gold parse failed"));
                        } else {
                            long match = it.id() == 1L ? 101L : 102L;
                            out.add(new MatchExpressionsBatchResultItem(it.id(), List.of(match), null));
                        }
                    }
                    return CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(out));
                });

        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        assertThat(expected).containsOnlyKeys(1L, 3L);
        assertThat(expected.get(1L)).containsExactly(101L);
        assertThat(expected.get(3L)).containsExactly(102L);

        // corpus 도 실패한 evalCaseId 의 question 을 포함하지 않아야 함.
        Map<Long, String> corpus = loader.loadCorpusByExpressionId(VERSION_ID);
        assertThat(corpus.get(101L)).isEqualTo("q1");
        assertThat(corpus.get(102L)).isEqualTo("q3");
    }

    @Test
    @DisplayName("Expression 이 하나도 없는 Version 도 gold SQL 의 참조 테이블 사실을 만든다")
    void goldSqlFactsExistEvenWithoutExpressions() {
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of());
        List<EvalCase> tests = generateTests(2);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), eq(List.of()), eq(DIALECT)))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<MatchExpressionsBatchResultItem> out = new ArrayList<>();
                    for (MatchExpressionsBatchItem it : items) {
                        out.add(new MatchExpressionsBatchResultItem(
                                it.id(), List.of(), List.of("orders_" + it.id()), null));
                    }
                    return CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(out));
                });

        Map<Long, ExpressionEvalCaseLabelLoader.GoldSqlFacts> facts =
                loader.loadGoldSqlFactsByEvalCaseId(VERSION_ID);

        assertThat(facts).containsOnlyKeys(1L, 2L);
        assertThat(facts.get(1L).tables()).containsExactly("orders_1");
        assertThat(facts.get(2L).parseError()).isNull();
        // 질문은 남아 semantic table 쪽 평가가 이 라벨을 그대로 쓸 수 있다.
        assertThat(loader.loadQuestionByEvalCaseId(VERSION_ID)).containsOnlyKeys(1L, 2L);
        assertThat(loader.loadCorpusByExpressionId(VERSION_ID)).isEmpty();
        assertThat(loader.loadCandidateDiag(VERSION_ID)).get()
                .extracting(ExpressionEvalCaseLabelLoader.CandidateDiag::totalCandidates)
                .isEqualTo(0);
    }

    @Test
    @DisplayName("incident — 전 chunk 실패는 캐시하지 않고 다음 호출에서 재시도한다")
    void allChunksFailed_notCached_andRetriedOnNextCall() {
        // Given: 분석 호출이 전부 실패한다 (2026-07-29 회귀: 배치 스레드 userId 부재로 URL 해석 throw).
        List<EvalCase> tests = generateTests(3);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenThrow(new IllegalStateException("분석에 실패했습니다"));

        // When: 두 번 호출한다.
        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).isEmpty();
        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).isEmpty();

        // Then: 빈 결과를 캐시하지 않았으므로 두 번 다 build 를 시도한다. 캐시했다면 containsKey
        // 가드에 막혀 두 번째는 분석을 안 부르고, lazy build fallback 이 영구히 죽는다.
        verify(evalCaseSqlAnalyzer, times(2)).matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT));
    }

    @Test
    @DisplayName("정상적으로 빈 결과(테스트 없음)는 캐시한다 — 실패와 구분")
    void legitimatelyEmpty_isCached() {
        // Given: 케이스가 하나도 없다 — 실패가 아니라 정상적인 빈 결과.
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID))
                .thenReturn(List.of());

        // When
        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).isEmpty();
        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).isEmpty();

        // Then: 두 번째는 캐시 히트 — 매번 재조회하면 cold-build 비용이 되살아난다.
        verify(evalCaseRepository, times(1)).findByVersionIdOrderByIdAsc(VERSION_ID);
    }

    @Test
    @DisplayName("같은 Version 의 build 가 도는 동안 온 호출자는 그 build 를 기다린다 — cold build 는 한 번")
    void concurrentCallers_shareOneBuild() throws Exception {
        // Given: 분석이 끝나지 않고 붙잡혀 있다 — 앞선 호출자의 cold build 가 진행 중인 상태.
        List<EvalCase> tests = generateTests(2);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));
        AtomicInteger analyzerCalls = new AtomicInteger();
        CountDownLatch analyzing = new CountDownLatch(1);
        CompletableFuture<MatchExpressionsBatchOutcome> gate = new CompletableFuture<>();
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenAnswer(inv -> {
                    analyzerCalls.incrementAndGet();
                    analyzing.countDown();
                    return gate;
                });

        AtomicReference<Map<Long, Set<Long>>> first = new AtomicReference<>();
        AtomicReference<Map<Long, Set<Long>>> second = new AtomicReference<>();
        Thread leader = new Thread(() -> first.set(loader.loadExpectedByEvalCaseId(VERSION_ID)));
        leader.start();
        assertThat(analyzing.await(10, TimeUnit.SECONDS)).isTrue();

        // When: 두 번째 호출자가 build 도중에 온다.
        Thread follower = new Thread(() -> second.set(loader.loadExpectedByEvalCaseId(VERSION_ID)));
        follower.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (follower.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(follower.getState()).isEqualTo(Thread.State.WAITING);
        List<MatchExpressionsBatchResultItem> out = new ArrayList<>();
        for (EvalCase t : tests) {
            out.add(new MatchExpressionsBatchResultItem(Long.valueOf(t.getId()), List.of(101L), null));
        }
        gate.complete(MatchExpressionsBatchOutcome.of(out));
        leader.join(10_000);
        follower.join(10_000);

        // Then: 분석은 한 번만 불렸고, 둘 다 그 결과를 받는다.
        assertThat(analyzerCalls).hasValue(1);
        assertThat(first.get()).containsOnlyKeys(1L, 2L);
        assertThat(second.get()).isEqualTo(first.get());
    }

    @Test
    @DisplayName("무효화 뒤 온 호출자는 무효화 전 입력으로 도는 build 를 기다리지 않고 새로 build 한다")
    void callerAfterInvalidate_doesNotJoinStaleBuild() throws Exception {
        // Given: 무효화 전 입력으로 시작한 build 가 분석에 붙잡혀 있다.
        List<EvalCase> tests = generateTests(2);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));
        CompletableFuture<MatchExpressionsBatchOutcome> staleGate = new CompletableFuture<>();
        CompletableFuture<MatchExpressionsBatchOutcome> freshGate = new CompletableFuture<>();
        AtomicInteger analyzerCalls = new AtomicInteger();
        CountDownLatch staleAnalyzing = new CountDownLatch(1);
        CountDownLatch freshAnalyzing = new CountDownLatch(1);
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenAnswer(inv -> {
                    if (analyzerCalls.incrementAndGet() == 1) {
                        staleAnalyzing.countDown();
                        return staleGate;
                    }
                    freshAnalyzing.countDown();
                    return freshGate;
                });

        AtomicReference<Map<Long, Set<Long>>> second = new AtomicReference<>();
        Thread leader = new Thread(() -> loader.loadExpectedByEvalCaseId(VERSION_ID));
        leader.start();
        assertThat(staleAnalyzing.await(10, TimeUnit.SECONDS)).isTrue();

        // When: 편집이 version 을 무효화하고, 그 뒤 호출자가 온다.
        loader.invalidate(VERSION_ID);
        Thread follower = new Thread(() -> second.set(loader.loadExpectedByEvalCaseId(VERSION_ID)));
        follower.start();
        assertThat(freshAnalyzing.await(10, TimeUnit.SECONDS)).isTrue();
        staleGate.complete(MatchExpressionsBatchOutcome.of(itemsMatching(tests, 101L)));
        leader.join(10_000);
        freshGate.complete(MatchExpressionsBatchOutcome.of(itemsMatching(tests, 102L)));
        follower.join(10_000);

        // Then: 뒤 호출자는 자기 build 의 결과를 받고, 캐시에도 그 결과가 남는다.
        assertThat(analyzerCalls).hasValue(2);
        assertThat(second.get()).containsEntry(1L, Set.of(102L)).containsEntry(2L, Set.of(102L));
        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).isEqualTo(second.get());
    }

    private static List<MatchExpressionsBatchResultItem> itemsMatching(List<EvalCase> tests, Long expressionId) {
        List<MatchExpressionsBatchResultItem> out = new ArrayList<>();
        for (EvalCase t : tests) {
            out.add(new MatchExpressionsBatchResultItem(Long.valueOf(t.getId()), List.of(expressionId), null));
        }
        return out;
    }

    @Test
    @DisplayName("recomputeEvalCaseId updates single evalCaseId entry and rebuilds corpus")
    void recomputeEvalCaseIdUpdatesSingleEntry() {
        seedCachedVersion(generateTests(3));

        // evalCaseId 2 의 새 goldSql → matched=[102] 만 반환되도록 stub.
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenReturn(CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(List.of(
                        new MatchExpressionsBatchResultItem(2L, List.of(102L), null)))));

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2-new", "SELECT NEW");

        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        // evalCaseId 2 는 새 결과, 1·3 은 그대로.
        assertThat(expected.get(1L)).containsExactly(101L);
        assertThat(expected.get(2L)).containsExactly(102L);
        assertThat(expected.get(3L)).containsExactly(101L);

        // corpus 도 갱신된 q2-new 반영.
        Map<Long, String> corpus = loader.loadCorpusByExpressionId(VERSION_ID);
        assertThat(corpus.get(101L)).contains("q1").contains("q3");
        assertThat(corpus.get(102L)).isEqualTo("q2-new");
    }

    @Test
    @DisplayName("recomputeEvalCaseId on cold version skips analysis call (lazy build fallback)")
    void recomputeEvalCaseIdSkipsColdVersion() {
        // 캐시 미로드 상태에서 recompute 호출 — 분석 안 부르고 조용히 no-op.
        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2", "SELECT FOO");

        verify(evalCaseSqlAnalyzer, never()).matchExpressionsBatchAsync(any(), any(), any(), any());
    }

    @Test
    @DisplayName("recomputeEvalCaseId with blank goldSql evicts the evalCaseId (delete semantics)")
    void recomputeEvalCaseIdBlankBehavesAsDelete() {
        seedCachedVersion(generateTests(3));

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2", "");

        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        assertThat(expected).containsOnlyKeys(1L, 3L);
        // 분석 호출은 발생하지 않아야 함 — blank 는 즉시 remove path 로.
        verify(evalCaseSqlAnalyzer, never()).matchExpressionsBatchAsync(any(), any(), any(), any());
    }

    @Test
    @DisplayName("고친 gold SQL 이 파싱되지 않으면 이전 gold SQL 의 라벨·질문은 빠지고 파싱 실패로 남는다 — full build 와 같다")
    void recomputeEvalCaseIdParseErrorDropsPreviousLabels() {
        seedCachedVersion(generateTests(3));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenReturn(CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(List.of(
                        new MatchExpressionsBatchResultItem(2L, List.of(), "gold parse failed")))));
        clearInvocations(eventPublisher);

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2-new", "SELECT broken (");

        assertThat(loader.loadExpectedByEvalCaseId(VERSION_ID)).containsOnlyKeys(1L, 3L);
        assertThat(loader.loadQuestionByEvalCaseId(VERSION_ID)).containsOnlyKeys(1L, 3L);
        assertThat(loader.loadCorpusByExpressionId(VERSION_ID)).doesNotContainKey(102L);
        assertThat(loader.loadGoldSqlFactsByEvalCaseId(VERSION_ID).get(2L).parseError())
                .isEqualTo("gold parse failed");
        verify(eventPublisher).publishEvent(new ExpressionCorpusChanged(VERSION_ID));
    }

    @Test
    @DisplayName("증분 재계산의 분석 호출이 실패하면 그 version 의 corpus 를 버리고 통보한다 — 고치기 전 질문이 corpus 에 남지 않는다")
    void recomputeEvalCaseIdAnalysisFailureDropsVersionCorpus() {
        seedCachedVersion(generateTests(3));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("analyzer down")));
        clearInvocations(eventPublisher);

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2-new", "SELECT NEW");

        verify(eventPublisher).publishEvent(new ExpressionCorpusChanged(VERSION_ID));
        assertCorpusRebuiltWithEditedQuestion();
    }

    @Test
    @DisplayName("증분 재계산이 분석 전에(dialect 읽기) 실패해도 그 version 의 corpus 를 버리고 통보한다")
    void recomputeEvalCaseIdFailureBeforeAnalysisDropsVersionCorpus() {
        seedCachedVersion(generateTests(3));
        doThrow(new IllegalStateException("db down")).when(universeService).dialectHintForUniverse(any());
        clearInvocations(eventPublisher);

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2-new", "SELECT NEW");

        verify(eventPublisher).publishEvent(new ExpressionCorpusChanged(VERSION_ID));
        doCallRealMethod().when(universeService).dialectHintForUniverse(any());
        assertCorpusRebuiltWithEditedQuestion();
    }

    // 다음 read 는 cache 가 아니라 저장된 Eval Case 로 다시 build 한다 — 고친 질문(q2-new)이 서고 옛 질문(q2)은 없다.
    private void assertCorpusRebuiltWithEditedQuestion() {
        List<EvalCase> tests = generateTests(3);
        Map<String, Map<String, String>> text = testTextMap(tests);
        text.get("2").put("inputQuestion", "q2-new");
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(text);

        assertThat(loader.loadCorpusByExpressionId(VERSION_ID).get(102L)).isEqualTo("q2-new");
    }

    @Test
    @DisplayName("removeEvalCaseIds drops entries and rebuilds corpus")
    void removeEvalCaseIdsDropsEntries() {
        seedCachedVersion(generateTests(3));

        loader.removeEvalCaseIds(VERSION_ID, List.of(1L, 3L));

        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        assertThat(expected).containsOnlyKeys(2L);

        Map<Long, String> corpus = loader.loadCorpusByExpressionId(VERSION_ID);
        // 1·3 의 question 이 빠졌으므로 101 entry 도 없음 (1·3 만 101 매칭이었음).
        assertThat(corpus).doesNotContainKey(101L);
        assertThat(corpus.get(102L)).isEqualTo("q2");
    }

    @Test
    @DisplayName("incident — corpus 를 바꾸는 Eval Case CRUD 는 ExpressionCorpusChanged 를 발행한다 (2026-07-30)")
    void corpusMutation_publishesCorpusChanged() {
        seedCachedVersion(generateTests(3));
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenReturn(CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(List.of(
                        new MatchExpressionsBatchResultItem(2L, List.of(102L), null)))));
        clearInvocations(eventPublisher);

        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2-new", "SELECT NEW");
        loader.removeEvalCaseIds(VERSION_ID, List.of(1L));

        // 이 이벤트가 ExpressionRetrieverLoader 색인을 버리는 유일한 통보 경로 — corpus 가 retriever
        // 의 BM25 재료라서, 안 쏘면 gold 질문을 고쳐도 옛 문구로 검색된다.
        verify(eventPublisher, times(2)).publishEvent(new ExpressionCorpusChanged(VERSION_ID));
    }

    @Test
    @DisplayName("cache 가 비어 있어도(Universe sweep 뒤) Eval Case 변경은 ExpressionCorpusChanged 를 발행한다 — 색인은 따로 corpus 를 스냅샷해 둔다")
    void coldCacheMutation_stillPublishesCorpusChanged() {
        loader.recomputeEvalCaseId(VERSION_ID, 2L, "q2", "SELECT FOO");
        loader.removeEvalCaseIds(VERSION_ID, List.of(1L));

        verify(eventPublisher, times(2)).publishEvent(new ExpressionCorpusChanged(VERSION_ID));
    }

    @Test
    @DisplayName("cache 를 안 바꾼 CRUD 는 이벤트를 발행하지 않는다 (불필요한 색인 재빌드 방지)")
    void noOpMutation_doesNotPublish() {
        seedCachedVersion(generateTests(3));
        clearInvocations(eventPublisher);

        // 캐시에 없는 evalCaseId 제거 → corpus 불변.
        loader.removeEvalCaseIds(VERSION_ID, List.of(999L));

        verify(eventPublisher, never()).publishEvent(any(ExpressionCorpusChanged.class));
    }

    @Test
    @DisplayName("invalidate removes all three caches for the versionId")
    void invalidateRemovesAllViews() {
        seedCachedVersion(generateTests(2));
        loader.invalidate(VERSION_ID);

        // 다음 read 가 build 를 다시 트리거하도록 stub 도 다시 깔아준다.
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID))
                .thenReturn(List.of());
        Map<Long, Set<Long>> expected = loader.loadExpectedByEvalCaseId(VERSION_ID);
        assertThat(expected).isEmpty();
    }

    // ===== helpers =====

    private void seedCachedVersion(List<EvalCase> tests) {
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(tests);
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq(List.of("goldSql", "inputQuestion"))))
                .thenReturn(testTextMap(tests));

        // 1·3 → 101, 2 → 102 매칭. 이 분포는 recompute / remove 테스트의 baseline.
        stubBatchEcho(item -> item.id() % 2 == 0 ? List.of(102L) : List.of(101L));

        loader.loadExpectedByEvalCaseId(VERSION_ID);
        // 다음 stub 들이 호출 횟수를 깨끗하게 측정할 수 있도록 mock 리셋.
        clearInvocations(evalCaseSqlAnalyzer);
    }

    private void stubBatchEcho(Function<MatchExpressionsBatchItem, List<Long>> matcher) {
        when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), eq(DIALECT)))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<MatchExpressionsBatchResultItem> out = new ArrayList<>(items.size());
                    for (MatchExpressionsBatchItem it : items) {
                        out.add(new MatchExpressionsBatchResultItem(it.id(), matcher.apply(it), null));
                    }
                    return CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(out));
                });
        // overload 로 dialect 가 null 인 케이스도 대응 (resolveDialect 가 null 반환할 일은 setUp 에서 차단되지만 안전망).
        lenient().when(evalCaseSqlAnalyzer.matchExpressionsBatchAsync(
                eq(VERSION_ID), anyList(), anyList(), isNull()))
                .thenAnswer(inv -> {
                    List<MatchExpressionsBatchItem> items = inv.getArgument(1);
                    List<MatchExpressionsBatchResultItem> out = new ArrayList<>(items.size());
                    for (MatchExpressionsBatchItem it : items) {
                        out.add(new MatchExpressionsBatchResultItem(it.id(), matcher.apply(it), null));
                    }
                    return CompletableFuture.completedFuture(MatchExpressionsBatchOutcome.of(out));
                });
    }

    private static List<EvalCase> generateTests(int count) {
        List<EvalCase> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            EvalCase t = EvalCase.builder()
                    .id(i)
                    .build();
            out.add(t);
        }
        return out;
    }

    // goldSql + inputQuestion 둘 다 text_store(EVAL_CASE) — loader 는 readBatchMultiField 로 읽는다.
    // inputQuestion 이 blank 면 loader 가 test 를 skip 하므로 반드시 채워준다 (v1.10.6).
    private static Map<String, Map<String, String>> testTextMap(List<EvalCase> tests) {
        Map<String, Map<String, String>> m = new HashMap<>();
        for (EvalCase t : tests) {
            Map<String, String> f = new HashMap<>();
            f.put("goldSql", "SELECT " + t.getId());
            f.put("inputQuestion", "q" + t.getId());
            m.put(String.valueOf(t.getId()), f);
        }
        return m;
    }

    private static LayerVersion mockLayerVersion(Long versionId, Integer dbConnectionId) {
        LayerVersion lv = mock(LayerVersion.class);
        lenient().when(lv.getVersionId()).thenReturn(versionId);
        lenient().when(lv.getUniverseId()).thenReturn(UNIVERSE_ID);
        return lv;
    }

    private static SemanticExpression expression(Long id, String body) {
        SemanticExpression e = SemanticExpression.builder()
                .versionId(VERSION_ID)
                .expr(body)
                .build();
        e.setExpressionId(id);
        return e;
    }
}
