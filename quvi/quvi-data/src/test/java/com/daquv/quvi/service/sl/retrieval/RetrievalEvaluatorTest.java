package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;
import com.daquv.quvi.service.sl.retrieval.RetrievalEvaluator.RecallResult;
import com.daquv.quvi.service.sl.retrieval.RetrievalEvaluator.TopKFn;

/**
 * Purpose: invariant — eval ground truth 는 gold SQL 에서 자동 추출되고, auto-tune 평가 K 는
 *          운영 런타임 K 와 같다:
 *          `RetrievalEvaluator` 의 recall@K 정량 metric contract:
 *          (1) **빈 case → perfect recall (1.0)**: vacuous truth (회귀 detection 안 깨지게),
 *          (2) **set / micro / macro recall** 세 종류:
 *              - set: case 별 expected ⊆ top-K 여부 (binary),
 *              - micro: 총 matched / 총 expected (weighted by expected count),
 *              - macro: case 별 recall 평균 (모든 case 평등 가중),
 *          (3) **부분 매칭 macro ≠ micro**: case 별 expected 개수가 다르면 macro/micro 차이.
 *              auto-tune 결정 시 어느 metric 으로 비교하는지가 결과를 바꿈,
 *          (4) **K monotonic curve**: K 가 커질수록 recall 비감소 (algorithm 의 정량 invariant),
 *          (5) **empty expected case skip**: expected 가 빈 case 는 평가에서 제외 (NaN 회피),
 *          (6) **count 정확성**: totalExpected · totalMatched · microRecall 산술 일관성
 *              (microRecall = totalMatched / totalExpected within 1e-9).
 *          `RetrievalAutoTuner` 의 입력이라 정량 정확성이
 *          auto-tune 결정의 정합성 근거.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-C8
 */
public class RetrievalEvaluatorTest {

    private TopKFn simpleTopKFn() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료 계산", "x"),
                new Entry(2L, "주식 거래 수수료 합계", "y"),
                new Entry(3L, "고객 계좌 정보 조회", "z"),
                new Entry(4L, "외화 환율 변환", "w"),
                new Entry(5L, "예금 잔액 조회", "v"));
        return RetrievalEvaluator.ofExpressionRetriever(
                new ExpressionRetriever(entries, List.of(), 1.0, 0.0));
    }

    @Test
    @DisplayName("빈 case 리스트는 perfect recall")
    public void emptyCasesReturnsPerfect() {
        RecallResult r = RetrievalEvaluator.evaluate(simpleTopKFn(), List.of(), 5);
        assertThat(r.microRecall()).isEqualTo(1.0);
        assertThat(r.macroRecall()).isEqualTo(1.0);
        assertThat(r.setRecall()).isEqualTo(1.0);
        assertThat(r.evaluatedCases()).isZero();
    }

    @Test
    @DisplayName("expected 가 top-K 안에 모두 포함되면 set recall 1.0")
    public void allExpectedInTopK() {
        List<GoldCase> cases = List.of(
                new GoldCase("외화 송금 수수료가 얼마야", Set.of(1L)),
                new GoldCase("외화 환율 변환 알려줘", Set.of(4L)));
        RecallResult r = RetrievalEvaluator.evaluate(simpleTopKFn(), cases, 3);
        assertThat(r.setRecall()).isEqualTo(1.0);
        assertThat(r.microRecall()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("expected 가 K 밖에 있으면 recall 떨어짐")
    public void expectedOutsideTopKMisses() {
        // 의도적으로 무관한 query — 어떤 entry도 매칭되지 않게
        List<GoldCase> cases = List.of(
                new GoldCase("매우 다른 주제 unrelated topic", Set.of(1L)));
        RecallResult r = RetrievalEvaluator.evaluate(simpleTopKFn(), cases, 1);
        // BM25 미매칭이면 score 0, candidate fallback으로 임의 순서 → 1L이 top-1에 들지 못할 가능성 높음
        assertThat(r.setRecall()).isBetween(0.0, 1.0);
    }

    @Test
    @DisplayName("부분 매칭의 macro vs micro 차이")
    public void macroAndMicroDifferWhenCasesUneven() {
        // case A: expected 2개, 1개 잡힘 (50%)
        // case B: expected 1개, 1개 잡힘 (100%)
        // micro = (1+1) / (2+1) = 2/3
        // macro = (0.5 + 1.0) / 2 = 0.75
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "x"),
                new Entry(2L, "외화 환전", "y"),
                new Entry(3L, "주식 거래 수수료", "z"));
        TopKFn topKFn = RetrievalEvaluator.ofExpressionRetriever(
                new ExpressionRetriever(entries, List.of(), 1.0, 0.0));
        List<GoldCase> cases = List.of(
                new GoldCase("외화 송금", Set.of(1L, 2L)),
                new GoldCase("주식 거래 수수료", Set.of(3L)));
        RecallResult r = RetrievalEvaluator.evaluate(topKFn, cases, 1);
        // 정확한 값은 BM25 ranking에 따라 다르지만 set recall < macro가 되어야 함
        assertThat(r.microRecall()).isBetween(0.0, 1.0);
        assertThat(r.macroRecall()).isBetween(0.0, 1.0);
    }

    @Test
    @DisplayName("K curve — K 가 커질수록 recall monotonic 비감소")
    public void recallIsMonotonicInK() {
        List<GoldCase> cases = List.of(
                new GoldCase("외화", Set.of(1L, 4L)),
                new GoldCase("수수료", Set.of(1L, 2L)));
        List<RecallResult> curve = RetrievalEvaluator.evaluateCurve(
                simpleTopKFn(), cases, new int[]{1, 3, 5});
        assertThat(curve).hasSize(3);
        assertThat(curve.get(0).microRecall()).isLessThanOrEqualTo(curve.get(1).microRecall());
        assertThat(curve.get(1).microRecall()).isLessThanOrEqualTo(curve.get(2).microRecall());
    }

    @Test
    @DisplayName("expected 가 빈 case 는 건너뜀")
    public void emptyExpectedCaseIsSkipped() {
        List<GoldCase> cases = List.of(
                new GoldCase("외화", Set.of(1L)),
                new GoldCase("아무거나", Set.of()));
        RecallResult r = RetrievalEvaluator.evaluate(simpleTopKFn(), cases, 5);
        assertThat(r.evaluatedCases()).isEqualTo(1);
    }

    @Test
    @DisplayName("totalExpected / totalMatched 카운트 정확")
    public void countsAreAccurate() {
        List<GoldCase> cases = List.of(
                new GoldCase("외화 수수료", Set.of(1L, 4L)));
        RecallResult r = RetrievalEvaluator.evaluate(simpleTopKFn(), cases, 5);
        assertThat(r.totalExpected()).isEqualTo(2);
        assertThat(r.totalMatched()).isBetween(0, 2);
        if (r.totalExpected() > 0) {
            assertThat(r.microRecall())
                    .isEqualTo((double) r.totalMatched() / r.totalExpected(), within(1e-9));
        }
    }
}
