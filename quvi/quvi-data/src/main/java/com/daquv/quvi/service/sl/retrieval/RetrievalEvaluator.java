package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// micro/macro/set recall(hard) + soft set recall 네 정의 제공.
// 탐색에는 soft 를 쓰더라도 <보고>는 hard 로 한다 — 두 수치를 섞어 내보내지 말 것.
public final class RetrievalEvaluator {

    /**
     * query 가 아니라 case 를 받는다 — held-out 채점은 case 마다 corpus 가 다르므로 어떤 retriever 를
     * 쓸지가 질문 문자열만으로 결정되지 않는다 ({@link HeldOutExpressionIndex}).
     */
    @FunctionalInterface
    public interface TopKFn {
        Set<Long> topK(GoldCase c, int K);
    }

    public record RecallResult(int k,
                               int evaluatedCases,
                               int totalExpected,
                               int totalMatched,
                               double microRecall,
                               double macroRecall,
                               double setRecall) {}

    public record DetailedResult(double setRecall,
                                 int fullySatisfied,
                                 int totalCases,
                                 List<FailingCase> failingCases) {
        public DetailedResult {
            failingCases = failingCases == null ? List.of() : List.copyOf(failingCases);
        }
    }

    private RetrievalEvaluator() {}

    // ── Adapters ─────────────────────────────────────────────────────────────

    public static TopKFn ofExpressionRetriever(ExpressionRetriever retriever) {
        return (c, K) -> topKExpressionIds(retriever, c.query(), K);
    }

    static Set<Long> topKExpressionIds(ExpressionRetriever retriever, String query, int K) {
        return retriever.searchTopN(query, K).stream()
                .map(ExpressionRetriever.SearchResult::expressionId)
                .collect(Collectors.toSet());
    }

    // ── micro / macro / set recall (curve harness) ───────────────────────────

    public static RecallResult evaluate(TopKFn topKFn, List<GoldCase> cases, int K) {
        if (cases == null || cases.isEmpty()) {
            return new RecallResult(K, 0, 0, 0, 1.0, 1.0, 1.0);
        }
        int totalExpected = 0;
        int totalMatched = 0;
        double macroSum = 0.0;
        int fullySatisfied = 0;
        int evaluable = 0;

        for (GoldCase c : cases) {
            Set<Long> expected = c.expectedIds();
            if (expected.isEmpty()) continue;
            evaluable++;
            Set<Long> top = topKFn.topK(c, K);
            int caseMatched = 0;
            for (Long id : expected) {
                if (top.contains(id)) caseMatched++;
            }
            totalExpected += expected.size();
            totalMatched += caseMatched;
            macroSum += (double) caseMatched / expected.size();
            if (caseMatched == expected.size()) fullySatisfied++;
        }

        double micro = totalExpected == 0 ? 1.0 : (double) totalMatched / totalExpected;
        double macro = evaluable == 0 ? 1.0 : macroSum / evaluable;
        double setR = evaluable == 0 ? 1.0 : (double) fullySatisfied / evaluable;
        return new RecallResult(K, evaluable, totalExpected, totalMatched, micro, macro, setR);
    }

    public static List<RecallResult> evaluateCurve(TopKFn topKFn, List<GoldCase> cases, int[] Ks) {
        if (Ks == null || Ks.length == 0) return List.of();
        List<RecallResult> curve = new ArrayList<>(Ks.length);
        for (int K : Ks) curve.add(evaluate(topKFn, cases, K));
        return curve;
    }

    // ── tuning-targeted: hard / soft set recall + detailed ───────────────────

    /**
     * hard set recall — 실패 case 라벨링 없이 scalar 만 필요할 때. coord descent inner loop 는
     * {@link #softSetRecall}, 주 지표의 양 끝점은 {@link #evaluateDetailed} 를 쓴다.
     */
    public static double setRecall(TopKFn topKFn, List<GoldCase> cases, int K) {
        int evaluable = 0;
        int fullySatisfied = 0;
        for (GoldCase c : cases) {
            Set<Long> expected = c.expectedIds();
            if (expected.isEmpty()) continue;
            evaluable++;
            Set<Long> top = topKFn.topK(c, K);
            if (top.containsAll(expected)) fullySatisfied++;
        }
        return evaluable == 0 ? 1.0 : (double) fullySatisfied / evaluable;
    }

    /**
     * case 를 병렬로 채점할 최소 개수. 아래로는 스레드 분배 비용이 채점 비용보다 크고, 단위 테스트가
     * 대부분 이 아래라 동작이 순차 그대로 남는다.
     */
    static final int PARALLEL_CASE_THRESHOLD = 32;

    /**
     * Partial credit — hard 0/1은 작은 weight 변화에 신호가 없어 1D 탐색이 동률에 갇히므로 inner loop는 soft.
     *
     * <p>weight 탐색의 안쪽 루프라 여기만 병렬로 돈다. 계약: {@code topKFn} 은 상태 없이 case 를
     * 독립으로 채점해야 한다 — retriever/재료를 공유해 <b>읽기만</b> 하는 구현은 안전하지만, 호출
     * 사이에 뭔가를 캐싱하는 구현을 넣으면 여기서 깨진다.
     */
    public static double softSetRecall(TopKFn topKFn, List<GoldCase> cases, int K) {
        double[] perCase = softCaseScores(topKFn, cases, K);
        if (perCase.length == 0) return 1.0;
        // ⛔ 스트림에서 바로 sum() 하지 말 것 — 병렬 합산은 덧셈 순서가 스케줄에 따라 달라져
        // 마지막 자리가 흔들린다. 탐색은 strict `>` 로 후보를 고르므로 그 차이가 동률을 뒤집어
        // 같은 입력에 다른 가중치가 나온다. 채점만 병렬로 하고 합은 고정 순서로 접는다.
        double sum = 0.0;
        for (double v : perCase) sum += v;
        return sum / perCase.length;
    }

    /** 채점 대상(expected 가 비어 있지 않은) case. {@link #softCaseScores} 의 인덱스가 이 목록과 정렬된다. */
    public static List<GoldCase> evaluableCases(List<GoldCase> cases) {
        List<GoldCase> evaluable = new ArrayList<>(cases.size());
        for (GoldCase c : cases) {
            if (!c.expectedIds().isEmpty()) evaluable.add(c);
        }
        return evaluable;
    }

    /**
     * case 별 partial credit. 평균만 필요하면 {@link #softSetRecall}; 이쪽은 같은 채점을 case 단위로
     * 남겨, 교차 검증이 부분집합마다 다시 채점하지 않고 합만 다시 접게 한다.
     *
     * @return {@link #evaluableCases} 와 같은 순서·길이.
     */
    public static double[] softCaseScores(TopKFn topKFn, List<GoldCase> cases, int K) {
        List<GoldCase> evaluable = evaluableCases(cases);
        int n = evaluable.size();
        double[] perCase = new double[n];
        IntStream indices = IntStream.range(0, n);
        if (n >= PARALLEL_CASE_THRESHOLD) indices = indices.parallel();
        indices.forEach(i -> {
            GoldCase c = evaluable.get(i);
            Set<Long> expected = c.expectedIds();
            Set<Long> top = topKFn.topK(c, K);
            int hits = 0;
            for (Long id : expected) {
                if (top.contains(id)) hits++;
            }
            perCase[i] = (double) hits / expected.size();
        });
        return perCase;
    }

    /**
     * @param improved before 에선 top-K 밖이 있었고 after 에선 expected 를 모두 담은 case 수
     * @param regressed 반대 방향 — before 에선 모두 담았는데 after 에서 놓친 case. 요약 recall 은
     *        좋아진 case 와 나빠진 case 의 순증만 보여주므로, 승인하는 사람이 보는 별도 목록이다.
     */
    public record Comparison(int improved, List<FailingCase> regressed) {
        public Comparison {
            regressed = regressed == null ? List.of() : List.copyOf(regressed);
        }
    }

    public static Comparison compare(TopKFn before, TopKFn after, List<GoldCase> cases, int K,
                                     Map<Long, String> labels, Map<Long, String> exprs) {
        int improved = 0;
        List<FailingCase> regressed = new ArrayList<>();
        for (GoldCase c : cases) {
            Set<Long> expected = c.expectedIds();
            if (expected.isEmpty()) continue;
            boolean okBefore = before.topK(c, K).containsAll(expected);
            Set<Long> topAfter = after.topK(c, K);
            boolean okAfter = topAfter.containsAll(expected);
            if (!okBefore && okAfter) {
                improved++;
            } else if (okBefore && !okAfter) {
                regressed.add(buildFailingCase(c.query(), expected, topAfter, labels, exprs));
            }
        }
        return new Comparison(improved, regressed);
    }

    /**
     * Before/after 시점용 detailed eval — scalar 외에 실패 case 의 query 와 missing
     * expected 의 label 까지 수집. coord descent 안에서 매 evaluation 마다 부르면 성능이
     * 나빠지므로 양 끝점 2 회만 호출.
     *
     * @param labels id → 사람-읽기용 label. 누락 id 는 {@code "(unknown #id)"} fallback.
     * @param exprs  id → expr 본문 (semantic table domain 은 {@code null}).
     */
    public static DetailedResult evaluateDetailed(TopKFn topKFn,
                                                  List<GoldCase> cases,
                                                  int K,
                                                  Map<Long, String> labels,
                                                  Map<Long, String> exprs) {
        int evaluable = 0;
        int fullySatisfied = 0;
        List<FailingCase> failing = new ArrayList<>();
        for (GoldCase c : cases) {
            Set<Long> expected = c.expectedIds();
            if (expected.isEmpty()) continue;
            evaluable++;
            Set<Long> top = topKFn.topK(c, K);
            if (top.containsAll(expected)) {
                fullySatisfied++;
            } else {
                failing.add(buildFailingCase(c.query(), expected, top, labels, exprs));
            }
        }
        double setR = evaluable == 0 ? 1.0 : (double) fullySatisfied / evaluable;
        return new DetailedResult(setR, fullySatisfied, evaluable, failing);
    }

    private static FailingCase buildFailingCase(String query,
                                                Set<Long> expected,
                                                Set<Long> top,
                                                Map<Long, String> labels,
                                                Map<Long, String> exprs) {
        List<ExpectedItem> missing = new ArrayList<>();
        List<ExpectedItem> found = new ArrayList<>();
        for (Long id : expected) {
            String label = labels == null ? null : labels.get(id);
            if (label == null) label = "(unknown #" + id + ")";
            String expr = exprs == null ? null : exprs.get(id);
            ExpectedItem item = new ExpectedItem(id, label, expr);
            if (top.contains(id)) found.add(item); else missing.add(item);
        }
        return new FailingCase(query, missing, found);
    }
}
