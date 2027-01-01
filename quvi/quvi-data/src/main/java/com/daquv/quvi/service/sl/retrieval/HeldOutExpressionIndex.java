package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

/**
 * Expression retrieval 을 <b>자기 질문을 빼고</b> 채점하기 위한 재료를 만든다.
 *
 * <p>운영 corpus 는 각 expression 문서에 "그 expression 을 expected 로 갖는 gold test 의 질문" 을
 * 붙여 둔다. 라벨과 corpus 보강이 같은 pair 로 붙으므로, gold 질문으로 그대로 채점하면 정답 문서
 * 안에 질문 전문이 들어 있는 상태로 재게 된다. 그러면 BM25 항이 항상 이겨서 weight 탐색이
 * bm25 쪽으로 끌려가고, 운영에서 오는 처음 보는 질문에는 없는 이득을 최적화하게 된다.
 *
 * <p>그래서 case c 를 채점할 때는 c 의 질문을 <b>모든 entry 의 corpus 에서</b> 뺀 인덱스를 쓴다
 * (BM25 는 collection 통계를 쓰므로 정답 entry 에서만 빼면 held-out 이 아니다 —
 * {@link RetrievalSimulator#entriesWithoutTest}).
 *
 * <p>인덱스는 case 마다 다르지만 <b>한 번만 짓는다</b>. case 가 바꾸는 것은 자기 질문이 붙어 있던
 * expression 한두 개의 corpus 뿐이라, 기준 인덱스 하나를 두고 그 문서들만 갈아끼운
 * 뷰({@link ExpressionRetriever#withCorpusReplaced})를 쓴다 — 전체 재구축은 비용이
 * (case 수 × entry 수) 로 곱해져 카탈로그가 커지면 여기가 제일 먼저 터진다.
 *
 * <p>⚠️ 그 델타가 전체 재구축과 <b>같은 값</b>을 낸다는 것이 이 클래스의 전제다. 문서를 갈아끼우면
 * BM25 의 collection 통계(df·avgdl)도 함께 움직이는데, 그 보정을 빠뜨려도 예외는 안 나고 점수만
 * 조금 달라진다 — {@code HeldOutIncrementalEquivalenceTest} 가 그 등가를 잠근다.
 *
 * <p>재료를 뽑고 나면 case 별 뷰는 버린다 ({@link FeaturePlane}) — 살려 두면 heap 이 case 수에
 * 비례해 부푼다.
 */
@Slf4j
final class HeldOutExpressionIndex {

    private final FeaturePlane plane;

    private HeldOutExpressionIndex(FeaturePlane plane) {
        this.plane = plane;
    }

    /**
     * @param placeholderWeights 인덱스 구축에만 쓰이는 값 — 재료는 가중치와 무관하므로 어떤 값이어도
     *        결과가 같다.
     * @param onCase case 하나의 재료를 뽑을 때마다 호출 — 이 단계가 수 초 걸리는데 진행 신호가
     *        없으면 화면이 멈춘 것처럼 보인다. 호출 횟수는 정확히 {@code cases.size()} 다.
     */
    static HeldOutExpressionIndex build(RetrievalSimulator simulator,
                                        Long versionId,
                                        List<ExpressionRetriever.Entry> entries,
                                        List<GoldCase> cases,
                                        int topK,
                                        Map<String, Double> placeholderWeights,
                                        Runnable onCase) {
        int noEvalCaseId = (int) cases.stream().filter(c -> c.evalCaseId() == null).count();
        if (noEvalCaseId > 0) {
            log.warn("[HeldOut] versionId={} — evalCaseId 없는 gold case {}/{} 는 전체 corpus 로 채점된다 "
                    + "(그만큼 낙관적)", versionId, noEvalCaseId, cases.size());
        }
        long start = System.currentTimeMillis();
        // 색인은 <한 번만> 짓는다. case 마다 달라지는 것은 그 case 의 질문이 붙어 있던 expression
        // 한두 개의 corpus 뿐이라, 나머지 수백 개를 매번 다시 토큰화할 이유가 없다. 전체 재구축은
        // 비용이 (case 수 × entry 수) 로 곱해져 데이터가 커지면 여기가 제일 먼저 터진다.
        RetrievalSimulator.HeldOutCorpusSource corpusSource = simulator.heldOutCorpusSource(versionId);
        ExpressionRetriever base = RetrievalSimulator.buildRetriever(
                withCorpus(entries, corpusSource.fullCorpus()), placeholderWeights);
        // evalCaseId 가 없는 case 는 뺄 질문을 특정할 수 없어 <입력 그대로> 채점한다. 재조립본이 아니라
        // entry 가 들고 온 corpus 를 쓰는 것이 요점이다 — 두 출처는 보통 같지만, 라벨을 못 읽은
        // 상황에서는 재조립본이 비어 버려 "전체 corpus 로 채점" 이 조용히 "corpus 없이 채점" 이 된다.
        // 이 case 는 드물어서(위 warn) 색인을 처음 필요할 때만 짓는다.
        ExpressionRetriever[] asGiven = {null};
        FeaturePlane plane = FeaturePlane.build(cases, topK,
                c -> {
                    onCase.run();
                    if (c.evalCaseId() == null) {
                        if (asGiven[0] == null) {
                            asGiven[0] = RetrievalSimulator.buildRetriever(entries, placeholderWeights);
                        }
                        return asGiven[0];
                    }
                    return base.withCorpusReplaced(corpusSource.corpusWithout(c.evalCaseId()));
                },
                RetrievalSimulator.STRATEGY_KEYS);
        log.info("[HeldOut] versionId={} 재료 준비 완료 (gold case {}, entries {}, {} ms)",
                versionId, cases.size(), entries.size(), System.currentTimeMillis() - start);
        return new HeldOutExpressionIndex(plane);
    }

    /**
     * 기준 색인의 corpus 를 라벨에서 다시 조립한 것으로 맞춘다.
     *
     * <p>entry 가 들고 온 {@code evalCasesText} 를 그대로 쓰지 않는 이유: 델타는 이 조립 규칙 위에서
     * 더하고 빼므로, 기준도 같은 규칙으로 만들어야 "아무것도 안 뺀 상태" 가 일치한다. 두 출처가
     * 미세하게 달라도 그 차이는 case 마다 조용히 섞여 든다.
     */
    static List<ExpressionRetriever.Entry> withCorpus(
            List<ExpressionRetriever.Entry> entries, Map<Long, String> corpusByExpressionId) {
        List<ExpressionRetriever.Entry> out = new ArrayList<>(entries.size());
        for (ExpressionRetriever.Entry e : entries) {
            out.add(new ExpressionRetriever.Entry(e.expressionId(), e.description(), e.exprBody(),
                    corpusByExpressionId.getOrDefault(e.expressionId(), "")));
        }
        return out;
    }

    /** 이 weight 로 채점하는 case 별 top-K 함수. 재료는 재사용하고 가중치만 다시 입힌다. */
    RetrievalEvaluator.TopKFn topKFn(Map<String, Double> weights) {
        return plane.topKFn(weights);
    }
}
