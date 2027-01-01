package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.RetrievalEvaluator.TopKFn;

/**
 * Purpose: property — case 를 병렬로 채점하는 크기에서도 soft set recall 은 같은 입력에 매번 같은 비트를 내고,
 *          그 값은 case 순서대로 접은 합과 같다. weight 탐색이 strict `>` 로 후보를 고르므로 마지막 자리가
 *          흔들리면 같은 입력에 다른 가중치가 나온다.
 */
class RetrievalEvaluatorSoftRecallTest {

    private static final int K = 20;
    private static final int[] EXPECTED_SIZES = {3, 7, 11, 13, 9, 6};

    private final List<GoldCase> cases = new ArrayList<>();
    private final List<Double> expectedScores = new ArrayList<>();
    private final TopKFn topKFn;

    RetrievalEvaluatorSoftRecallTest() {
        int evaluable = RetrievalEvaluator.PARALLEL_CASE_THRESHOLD * 2;
        Map<String, Set<Long>> hitsByQuery = new HashMap<>();
        for (int i = 0; i < evaluable; i++) {
            // h/e 가 2진수로 정확히 떨어지지 않아 덧셈 순서가 결과의 마지막 자리를 바꾼다
            int e = EXPECTED_SIZES[i % EXPECTED_SIZES.length];
            int h = 1 + i % (e - 1);
            Set<Long> expected = new LinkedHashSet<>();
            Set<Long> hits = new LinkedHashSet<>();
            for (int j = 0; j < e; j++) {
                long id = i * 100L + j;
                expected.add(id);
                if (j < h) hits.add(id);
            }
            String query = "q" + i;
            cases.add(new GoldCase(query, expected));
            hitsByQuery.put(query, Set.copyOf(hits));
            expectedScores.add((double) h / e);
            // 채점 제외 case 를 섞어 둔다 — 병렬 경로에서도 점수 배열이 evaluableCases 순서와 맞는지 본다
            if (i % 10 == 0) cases.add(new GoldCase("empty" + i, Set.of()));
        }
        Map<String, Set<Long>> frozen = Map.copyOf(hitsByQuery);
        topKFn = (c, k) -> frozen.get(c.query());
    }

    @Test
    @DisplayName("병렬 채점 크기에서 soft set recall 은 case 순서대로 접은 합과 비트까지 같고, 반복해도 변하지 않는다")
    void softSetRecallIsBitStableAndFoldedInCaseOrder() {
        double fold = 0.0;
        for (double v : expectedScores) fold += v;
        double reference = fold / expectedScores.size();

        // 이 fixture 가 덧셈 순서를 실제로 구분하는지 — 스트림 sum() 으로 바꾸면 이 값이 나온다
        double streamSum = expectedScores.stream().mapToDouble(Double::doubleValue).sum();
        assertThat(streamSum / expectedScores.size()).isNotEqualTo(reference);

        for (int run = 0; run < 50; run++) {
            assertThat(RetrievalEvaluator.softSetRecall(topKFn, cases, K)).isEqualTo(reference);
        }
    }

    @Test
    @DisplayName("병렬 채점 크기에서 case 별 점수는 evaluableCases 와 같은 순서·길이다")
    void softCaseScoresAlignWithEvaluableCases() {
        List<GoldCase> evaluable = RetrievalEvaluator.evaluableCases(cases);
        assertThat(evaluable).hasSizeGreaterThanOrEqualTo(RetrievalEvaluator.PARALLEL_CASE_THRESHOLD);

        double[] scores = RetrievalEvaluator.softCaseScores(topKFn, cases, K);

        assertThat(scores).hasSize(evaluable.size());
        for (int i = 0; i < scores.length; i++) {
            assertThat(evaluable.get(i).query()).isEqualTo("q" + i);
            assertThat(scores[i]).isEqualTo(expectedScores.get(i));
        }
    }
}
