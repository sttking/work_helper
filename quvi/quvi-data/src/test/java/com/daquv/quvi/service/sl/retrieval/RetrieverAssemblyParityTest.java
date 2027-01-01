package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.QueryableTables;

/**
 * Purpose: property — 같은 가중치를 주면 운영 loader 가 짓는 retriever 와, tuner·시뮬레이터·held-out
 *          이 짓는 retriever 는 <b>같은 순위</b>를 낸다. 한쪽의 strategy 조합이나 순서만 바뀌면
 *          시뮬레이터·tuner 는 운영과 다른 순위를 최적화하는데, 숫자는 그럴듯하게 나오고 결과만 틀린다.
 *
 *          <p>{@link RetrievalSimulatorParityTest} 는 두 경로가 같은 retriever 객체를 공유한 채
 *          비교하므로 조립이 갈라지는 것을 못 잡는다. 여기서는 경로마다 retriever 를 <b>따로 조립</b>
 *          한다 (entry 데이터만 같다). 가중치는 서로 다른 값을 줘서, strategy 순서가 바뀌면
 *          순위가 실제로 달라지도록 한다.
 *
 * Rule: SLR-C18
 */
class RetrieverAssemblyParityTest {

    private static final Long VERSION_ID = 100L;
    private static final int TOP_K = 5;
    private static final int TRIALS = 12;
    private static final int POOL = 40;

    private static final List<String> WORDS = List.of(
            "외화", "송금", "수수료", "환율", "정산", "계좌", "잔액", "이체", "한도", "승인",
            "송금수수료", "수수료율", "환율조회", "계좌잔액", "이체한도", "정산내역");

    private static final List<String> QUERIES = List.of(
            "외화 송금 수수료", "환율 조회", "계좌 잔액 한도", "이체 승인 내역",
            "정산 수수료율", "송금 한도", "외화 계좌", "승인 환율");

    @Test
    @DisplayName("Expression — loader·시뮬레이터·held-out 이 같은 가중치로 같은 순위를 낸다")
    void expressionPathsRankAlike() {
        Random rnd = new Random(20261029L);
        List<String> corpusDescriptions = descriptions(rnd);

        for (int trial = 0; trial < TRIALS; trial++) {
            Map<String, Double> w = randomWeights(rnd);

            // 운영 경로 — loader 가 repository 와 config 에서 스스로 조립한다.
            SemanticExpressionRepository repository = mock(SemanticExpressionRepository.class);
            RetrievalConfigService config = mock(RetrievalConfigService.class);
            when(repository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                    .thenReturn(expressions(corpusDescriptions));
            when(config.resolveAll(VERSION_ID, RetrievalDomain.EXPRESSION)).thenReturn(w);
            ExpressionEvalCaseLabelLoader labelLoader = mock(ExpressionEvalCaseLabelLoader.class);
            ExpressionRetriever runtime =
                    new ExpressionRetrieverLoader(repository, config, labelLoader,
                            new LabelCacheWarmupTrigger(labelLoader, Runnable::run)).load(VERSION_ID);

            // 시뮬레이터·tuner 경로 — entry 데이터만 받고 retriever 는 따로 짓는다.
            List<ExpressionRetriever.Entry> entries = runtime.entries();
            ExpressionRetriever simulated = RetrievalSimulator.buildRetriever(entries, w);

            // held-out 경로 — 재료를 뽑아 두고 가중치만 입힌다 (evalCaseId 없는 case = 입력 그대로 채점).
            List<GoldCase> cases = QUERIES.stream()
                    .map(q -> new GoldCase(q, Set.of()))
                    .toList();
            RetrievalEvaluator.TopKFn heldOut = HeldOutExpressionIndex.build(
                    new RetrievalSimulator(labelLoader), VERSION_ID, entries, cases, TOP_K, w, () -> { })
                    .topKFn(w);

            for (GoldCase c : cases) {
                List<Long> expected = ids(runtime.searchTopN(c.query(), POOL).stream()
                        .map(ExpressionRetriever.SearchResult::expressionId));
                assertThat(ids(simulated.searchTopN(c.query(), POOL).stream()
                        .map(ExpressionRetriever.SearchResult::expressionId)))
                        .as("simulator order, trial %d, '%s', w=%s", trial, c.query(), w)
                        .isEqualTo(expected);
                assertThat(heldOut.topK(c, TOP_K))
                        .as("held-out top-K, trial %d, '%s', w=%s", trial, c.query(), w)
                        .isEqualTo(Set.copyOf(expected.subList(0, Math.min(TOP_K, expected.size()))));
            }
        }
    }

    @Test
    @DisplayName("Model — loader 와 tuner 가 같은 가중치로 같은 순위를 낸다")
    void tablePathsRankAlike() {
        Random rnd = new Random(20261029L);
        List<String> corpusDescriptions = descriptions(rnd);

        for (int trial = 0; trial < TRIALS; trial++) {
            Map<String, Double> w = randomWeights(rnd);

            RetrievalConfigService config = mock(RetrievalConfigService.class);
            when(config.resolveAll(VERSION_ID, RetrievalDomain.TABLE)).thenReturn(w);
            QueryableTables queryableTables = mock(QueryableTables.class);
            when(queryableTables.of(VERSION_ID)).thenReturn(new QueryableTables.Split(models(corpusDescriptions), Set.of()));
            TableRetriever runtime = new TableRetrieverLoader(queryableTables, config).load(VERSION_ID);

            // tuner 경로 — 재료를 한 번 뽑고 가중치만 갈아 입힌다. strategy 순서를 어긋나게 넘기면
            // 여기서 순위가 갈린다.
            List<TableRetriever.Entry> entries = runtime.entries();
            List<GoldCase> cases = QUERIES.stream()
                    .map(q -> new GoldCase(q, Set.of()))
                    .toList();
            RetrievalEvaluator.TopKFn tuner = FeaturePlane.forTable(cases, TOP_K,
                    RetrievalSimulator.buildTableRetriever(entries, w),
                    RetrievalSimulator.STRATEGY_KEYS).topKFn(w);
            TableRetriever simulated = RetrievalSimulator.buildTableRetriever(entries, w);

            for (GoldCase c : cases) {
                List<Long> expected = ids(runtime.searchTopN(c.query(), POOL).stream()
                        .map(TableRetriever.SearchResult::tableId));
                assertThat(ids(simulated.searchTopN(c.query(), POOL).stream()
                        .map(TableRetriever.SearchResult::tableId)))
                        .as("builder order, trial %d, '%s', w=%s", trial, c.query(), w)
                        .isEqualTo(expected);
                assertThat(tuner.topK(c, TOP_K))
                        .as("tuner top-K, trial %d, '%s', w=%s", trial, c.query(), w)
                        .isEqualTo(Set.copyOf(expected.subList(0, Math.min(TOP_K, expected.size()))));
            }
        }
    }

    /**
     * 위 두 테스트가 공허하지 않다는 보증 — 이 fixture 에서 token-set 과 n-gram 가중치를 맞바꾸면
     * 순위가 실제로 달라진다. 안 달라지면 strategy 순서가 틀려도 위 테스트는 통과한다.
     */
    @Test
    @DisplayName("fixture 는 strategy 순서에 민감하다 — token-set/n-gram 가중치를 맞바꾸면 순위가 바뀐다")
    void fixtureIsSensitiveToStrategyOrder() {
        Random rnd = new Random(20261029L);
        List<String> corpusDescriptions = descriptions(rnd);
        List<ExpressionRetriever.Entry> entries = new ArrayList<>();
        for (int i = 0; i < corpusDescriptions.size(); i++) {
            entries.add(new ExpressionRetriever.Entry(i + 1L, corpusDescriptions.get(i), "body_" + i, ""));
        }

        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, 0.0);
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 1.0);
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 1.0);
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 0.0);
        Map<String, Double> swapped = new LinkedHashMap<>(w);
        swapped.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 0.0);
        swapped.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 1.0);

        ExpressionRetriever a = RetrievalSimulator.buildRetriever(entries, w);
        ExpressionRetriever b = RetrievalSimulator.buildRetriever(entries, swapped);
        long differing = QUERIES.stream()
                .filter(q -> !ids(a.searchTopN(q, POOL).stream().map(ExpressionRetriever.SearchResult::expressionId))
                        .equals(ids(b.searchTopN(q, POOL).stream().map(ExpressionRetriever.SearchResult::expressionId))))
                .count();

        assertThat(differing).isPositive();
    }

    private static List<Long> ids(Stream<Long> s) {
        return s.collect(Collectors.toList());
    }

    private static List<String> descriptions(Random rnd) {
        List<String> out = new ArrayList<>(POOL);
        for (int i = 0; i < POOL; i++) {
            int n = 2 + rnd.nextInt(2);
            List<String> picked = new ArrayList<>(n);
            for (int j = 0; j < n; j++) {
                picked.add(WORDS.get(rnd.nextInt(WORDS.size())));
            }
            out.add(String.join(" ", picked));
        }
        return out;
    }

    /** 네 가중치가 서로 다른 값이어야 strategy 순서 어긋남이 순위에 드러난다. */
    private static Map<String, Double> randomWeights(Random rnd) {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, round(rnd.nextDouble()));
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, round(0.2 + rnd.nextDouble()));
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, round(rnd.nextDouble() * 1.5));
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, round(rnd.nextDouble() * 1.5));
        return w;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static List<SemanticExpression> expressions(List<String> descriptions) {
        List<SemanticExpression> out = new ArrayList<>(descriptions.size());
        for (int i = 0; i < descriptions.size(); i++) {
            SemanticExpression e = SemanticExpression.builder()
                    .versionId(VERSION_ID)
                    .name("expression_" + i)
                    .expr("col_" + i + " /* " + descriptions.get(i) + " */")
                    .build();
            ReflectionTestUtils.setField(e, "expressionId", i + 1L);
            out.add(e);
        }
        return out;
    }

    private static List<SemanticTable> models(List<String> descriptions) {
        List<SemanticTable> out = new ArrayList<>(descriptions.size());
        for (int i = 0; i < descriptions.size(); i++) {
            SemanticTable m = SemanticTable.builder()
                    .versionId(VERSION_ID)
                    .name("model_" + i)
                    .description(descriptions.get(i))
                    .build();
            ReflectionTestUtils.setField(m, "tableId", i + 1L);
            out.add(m);
        }
        return out;
    }
}
