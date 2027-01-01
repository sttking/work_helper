package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.daquv.quvi.service.sl.similarity.NgramJaccardStrategy;
import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;
import com.daquv.quvi.service.sl.similarity.TokenSetJaccardStrategy;

import lombok.RequiredArgsConstructor;

/**
 * Expression retrieval 을 <b>실행하지 않고 계산만</b> 하는 시뮬레이션 유틸.
 *
 * <p>모든 strategy(TokenSetJaccard / NgramJaccard / BM25)가 description·token 만 보는 결정론적
 * 알고리즘이라, <b>여기서 만든 probe retriever 의 결과는 운영 경로
 * ({@link ExpressionRetrievalApplier})와 동일하다</b> — 이 등가가 시뮬레이션의 전제이므로,
 * strategy 조합이나 가중치 해석이 갈리는 변경을 한쪽에만 넣지 말 것.
 */
@Service
@RequiredArgsConstructor
public class RetrievalSimulator {

    private final ExpressionEvalCaseLabelLoader evalCaseLabelLoader;

    // ── 순수 계산 ──────────────────────────────────────────────────────────────

    /**
     * pairwise strategy 의 조합과 순서 — 운영 loader·tuner·held-out 이 모두 이 목록을 따른다.
     * {@link FeaturePlane} 이 이 순서로 가중치를 재료 배열에 되먹이므로 builder 와 어긋나면
     * token-set 가중치가 n-gram 재료에 곱해진다.
     */
    static final List<String> STRATEGY_KEYS = List.of(
            RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD,
            RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD);

    /** weight map 으로 retriever 조립. 운영 로더와 같은 strategy 조합을 한 곳에서만 정의. */
    public static ExpressionRetriever buildRetriever(List<ExpressionRetriever.Entry> entries,
                                                     Map<String, Double> weights) {
        return new ExpressionRetriever(
                entries,
                pairwiseStrategies(weights),
                weights.get(RetrievalConfigKeys.WEIGHT_BM25),
                weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM));
    }

    /** Semantic Table 용 {@link #buildRetriever}. 운영 loader 와 tuner 가 같은 조합을 쓰게 하는 유일한 조립점. */
    public static TableRetriever buildTableRetriever(List<TableRetriever.Entry> entries,
                                                     Map<String, Double> weights) {
        return new TableRetriever(
                entries,
                STRATEGY_KEYS.stream()
                        .map(k -> new TableRetriever.WeightedStrategy(newStrategy(k), weights.get(k)))
                        .toList(),
                weights.get(RetrievalConfigKeys.WEIGHT_BM25),
                weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM));
    }

    /** Semantic Table 이 아닌 곳(Document 검색)이 쓰는 {@link #buildTableRetriever} 의 짝 — 같은 strategy 조합을 쓴다. */
    public static TextRetriever buildTextRetriever(List<TextRetriever.Entry> entries,
                                                   Map<String, Double> weights) {
        return new TextRetriever(
                entries,
                STRATEGY_KEYS.stream()
                        .map(k -> new TextRetriever.WeightedStrategy(newStrategy(k), weights.get(k)))
                        .toList(),
                weights.get(RetrievalConfigKeys.WEIGHT_BM25),
                weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM));
    }

    private static List<ExpressionRetriever.WeightedStrategy> pairwiseStrategies(
            Map<String, Double> weights) {
        return STRATEGY_KEYS.stream()
                .map(k -> new ExpressionRetriever.WeightedStrategy(newStrategy(k), weights.get(k)))
                .toList();
    }

    private static SimilarityStrategy newStrategy(String weightKey) {
        return switch (weightKey) {
            case RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD -> new TokenSetJaccardStrategy();
            case RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD -> new NgramJaccardStrategy();
            default -> throw new IllegalStateException("strategy 가 없는 가중치 key: " + weightKey);
        };
    }

    /** 한 expression 의 description 만 갈아끼운 entry 목록 (원본 순서 보존, 미저장). */
    public static List<ExpressionRetriever.Entry> withDescriptionOverride(
            List<ExpressionRetriever.Entry> entries, long expressionId, String description) {
        List<ExpressionRetriever.Entry> out = new ArrayList<>(entries.size());
        for (ExpressionRetriever.Entry e : entries) {
            if (e.expressionId() == expressionId) {
                out.add(new ExpressionRetriever.Entry(
                        expressionId, description, e.exprBody(), e.evalCasesText()));
            } else {
                out.add(e);
            }
        }
        return out;
    }

    /** gold case 별 "expected 를 top-K 안에 전부 담았는가". key 는 query. */
    public static Map<String, Boolean> fullySatisfied(ExpressionRetriever retriever,
                                                      List<GoldCase> cases, int K) {
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (GoldCase c : cases) {
            Set<Long> expected = c.expectedIds();
            if (expected.isEmpty()) continue;
            Set<Long> topK = retriever.searchTopN(c.query(), K).stream()
                    .map(ExpressionRetriever.SearchResult::expressionId)
                    .collect(Collectors.toSet());
            result.put(c.query(), topK.containsAll(expected));
        }
        return result;
    }

    public static Map<String, Boolean> fullySatisfied(List<ExpressionRetriever.Entry> entries,
                                                      Map<String, Double> weights,
                                                      List<GoldCase> cases, int K) {
        return fullySatisfied(buildRetriever(entries, weights), cases, K);
    }

    // ── version 데이터 기반 ────────────────────────────────────────────────────────

    /**
     * held-out corpus 를 case 마다 싸게 만들기 위한 재료. 전체 라벨을 <b>한 번만</b> 조립해 두고,
     * case 마다 그중 달라지는 expression 의 corpus 만 새로 잇는다.
     *
     * <p>{@link #entriesWithoutTest} 와 같은 문자열을 만든다 — 같은 순회 순서로 조립하고 같은 규칙
     * (blank 질문 제외)을 쓴다. 다른 값이 나오면 held-out 채점이 통째로 어긋나므로 등가 테스트로
     * 잠가 둔다.
     */
    public static final class HeldOutCorpusSource {
        private record Ref(Long evalCaseId, String question) {}

        private final Map<Long, List<Ref>> refsByExpressionId;
        private final Map<Long, Set<Long>> expectedByEvalCaseId;

        private HeldOutCorpusSource(Map<Long, List<Ref>> refsByExpressionId,
                                    Map<Long, Set<Long>> expectedByEvalCaseId) {
            this.refsByExpressionId = refsByExpressionId;
            this.expectedByEvalCaseId = expectedByEvalCaseId;
        }

        /** 모든 질문이 붙은 corpus — 아무것도 빼지 않은 기준 상태. */
        public Map<Long, String> fullCorpus() {
            Map<Long, String> out = new HashMap<>(refsByExpressionId.size());
            for (Map.Entry<Long, List<Ref>> e : refsByExpressionId.entrySet()) {
                out.put(e.getKey(), joinExcept(e.getValue(), null));
            }
            return out;
        }

        /**
         * {@code excludedEvalCaseId} 를 뺐을 때 corpus 가 <b>달라지는</b> expression 만 → 새 corpus.
         *
         * <p>그 질문이 붙어 있는 expression 은 그 test 의 expected 집합뿐이므로 보통 1~3 개다.
         * 나머지는 기준 상태 그대로라 호출자가 건드릴 필요가 없다.
         */
        public Map<Long, String> corpusWithout(Long excludedEvalCaseId) {
            if (excludedEvalCaseId == null) return Map.of();
            Set<Long> affected = expectedByEvalCaseId.get(excludedEvalCaseId);
            if (affected == null || affected.isEmpty()) return Map.of();
            Map<Long, String> out = new HashMap<>(affected.size() * 2);
            for (Long exprId : affected) {
                List<Ref> refs = refsByExpressionId.get(exprId);
                out.put(exprId, refs == null ? "" : joinExcept(refs, excludedEvalCaseId));
            }
            return out;
        }

        private static String joinExcept(List<Ref> refs, Long excludedEvalCaseId) {
            List<String> kept = new ArrayList<>(refs.size());
            for (Ref r : refs) {
                if (excludedEvalCaseId != null && excludedEvalCaseId.equals(r.evalCaseId())) continue;
                kept.add(r.question());
            }
            return String.join(" ", kept);
        }
    }

    public HeldOutCorpusSource heldOutCorpusSource(Long versionId) {
        Map<Long, Set<Long>> expectedByEvalCaseId = evalCaseLabelLoader.loadExpectedByEvalCaseId(versionId);
        Map<Long, String> questionByEvalCaseId = evalCaseLabelLoader.loadQuestionByEvalCaseId(versionId);
        Map<Long, List<HeldOutCorpusSource.Ref>> refs = new HashMap<>();
        for (Map.Entry<Long, Set<Long>> e : expectedByEvalCaseId.entrySet()) {
            Long evalCaseId = e.getKey();
            String question = questionByEvalCaseId.get(evalCaseId);
            if (question == null || question.isBlank()) continue;
            for (Long exprId : e.getValue()) {
                refs.computeIfAbsent(exprId, k -> new ArrayList<>())
                        .add(new HeldOutCorpusSource.Ref(evalCaseId, question));
            }
        }
        return new HeldOutCorpusSource(refs, expectedByEvalCaseId);
    }

    /**
     * 특정 gold test 의 질문을 BM25 corpus 에서 제거한 entry 목록 — held-out rank 측정용.
     *
     * <p>운영 corpus 는 각 expression 의 문서에 "그 expression 을 expected 로 갖는 test 들의
     * 질문"을 붙여 둔다({@link ExpressionEvalCaseLabelLoader}). 그래서 gold 질문으로 rank 를 재면
     * 그 질문이 이미 corpus 에 있어 낙관 편향이 생긴다. BM25 는 collection 통계(idf·평균 문서길이)를
     * 쓰므로 <b>대상 expression 만이 아니라 모든 entry 에서</b> 그 질문을 빼야 진짜 held-out 이다.
     */
    public List<ExpressionRetriever.Entry> entriesWithoutTest(
            Long versionId, Long excludedEvalCaseId, List<ExpressionRetriever.Entry> baseEntries) {
        if (excludedEvalCaseId == null) {
            return baseEntries;
        }
        Map<Long, Set<Long>> expectedByEvalCaseId = evalCaseLabelLoader.loadExpectedByEvalCaseId(versionId);
        Map<Long, String> questionByEvalCaseId = evalCaseLabelLoader.loadQuestionByEvalCaseId(versionId);

        Map<Long, List<String>> questionsByExprId = new HashMap<>();
        for (Map.Entry<Long, Set<Long>> e : expectedByEvalCaseId.entrySet()) {
            Long evalCaseId = e.getKey();
            if (excludedEvalCaseId.equals(evalCaseId)) continue;
            String question = questionByEvalCaseId.get(evalCaseId);
            if (question == null || question.isBlank()) continue;
            for (Long exprId : e.getValue()) {
                questionsByExprId.computeIfAbsent(exprId, k -> new ArrayList<>()).add(question);
            }
        }

        List<ExpressionRetriever.Entry> out = new ArrayList<>(baseEntries.size());
        for (ExpressionRetriever.Entry e : baseEntries) {
            List<String> questions = questionsByExprId.get(e.expressionId());
            String corpus = questions == null ? "" : String.join(" ", questions);
            out.add(new ExpressionRetriever.Entry(
                    e.expressionId(), e.description(), e.exprBody(), corpus));
        }
        return out;
    }
}
