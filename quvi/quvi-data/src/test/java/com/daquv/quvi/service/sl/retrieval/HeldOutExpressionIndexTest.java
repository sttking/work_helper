package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;

/**
 * Purpose: invariant — <b>weight 를 고르는 objective 는 그 gold 질문을 corpus 에서 뺀 상태로 잰다.</b>
 *          expression corpus 에는 "그 expression 을 expected 로 갖는 gold test 의 질문" 이 붙어 있고
 *          라벨도 같은 pair 로 만들어지므로, 운영 corpus 그대로 재면 정답 문서 안에 채점용 질문이
 *          들어 있는 상태가 된다. 그 상태의 점수는 값이 부풀 뿐 아니라 bm25 를 올릴수록 좋아지는
 *          가짜 기울기를 만들어 탐색 방향 자체를 왜곡한다.
 *
 *          <p>함께 잠그는 것:
 *          (1) 제거는 <b>모든 entry</b> 에서 이뤄진다 (BM25 는 collection 통계를 쓴다),
 *          (2) 인덱스를 재사용하고 weight 만 갈아끼워도 채점 결과는 새로 지은 retriever 와 같다 —
 *              이 등가가 깨지면 held-out 튜닝이 조용히 다른 값을 최적화한다,
 *          (3) evalCaseId 가 없는 case 는 전체 corpus 로 채점된다 (뺄 질문을 특정할 수 없으므로).
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-C10, SLR-C11
 */
@ExtendWith(MockitoExtension.class)
class HeldOutExpressionIndexTest {

    /** 진행 보고는 화면용이라 이 테스트의 관심사가 아니다. */
    private static final Runnable NO_PROGRESS = () -> { };

    private static final Long VERSION_ID = 7L;
    private static final Long EVAL_CASE_ID = 10L;
    private static final String QUESTION = "알파 베타 감마";
    private static final long TARGET_ID = 1L;

    @Mock
    private ExpressionEvalCaseLabelLoader labelLoader;

    /**
     * 대상(1번)은 description 에 질문 토큰이 하나도 없고 corpus 보강으로만 매칭된다. 2·3번은
     * description 에 질문 토큰을 하나씩 갖고 있어, 보강이 사라지면 대상보다 위로 올라온다 —
     * 동점 없이 순위가 갈리도록 만든 배치다.
     */
    private static List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        out.add(new Entry(TARGET_ID, "정산 코드 기준", "body_1", QUESTION));
        out.add(new Entry(2L, "알파 정산", "body_2", ""));
        out.add(new Entry(3L, "베타 정산", "body_3", ""));
        for (int i = 4; i <= 30; i++) {
            out.add(new Entry((long) i, "topic " + i, "body_" + i, ""));
        }
        return out;
    }

    private static Map<String, Double> weights(double bm25) {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, bm25);
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 0.0);
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 0.0);
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 0.0);
        return w;
    }

    private RetrievalSimulator simulatorWithOneGoldTest() {
        when(labelLoader.loadExpectedByEvalCaseId(VERSION_ID))
                .thenReturn(Map.of(EVAL_CASE_ID, Set.of(TARGET_ID)));
        when(labelLoader.loadQuestionByEvalCaseId(VERSION_ID))
                .thenReturn(Map.of(EVAL_CASE_ID, QUESTION));
        return new RetrievalSimulator(labelLoader);
    }

    @Test
    @DisplayName("자기 질문이 corpus 에 있으면 잡히던 expression 이 held-out 에서는 밀린다")
    void heldOutRemovesTheCasesOwnQuestion() {
        List<Entry> entries = entries();
        List<GoldCase> cases = List.of(new GoldCase(EVAL_CASE_ID, QUESTION, Set.of(TARGET_ID)));
        Map<String, Double> w = weights(1.0);

        double corpusRecall = RetrievalEvaluator.setRecall(
                RetrievalEvaluator.ofExpressionRetriever(RetrievalSimulator.buildRetriever(entries, w)),
                cases, 1);
        double heldOutRecall = RetrievalEvaluator.setRecall(
                HeldOutExpressionIndex.build(simulatorWithOneGoldTest(), VERSION_ID, entries,
                                cases, 1, w, NO_PROGRESS).topKFn(w),
                cases, 1);

        assertThat(corpusRecall).isEqualTo(1.0);
        assertThat(heldOutRecall).isEqualTo(0.0);
    }

    @Test
    @DisplayName("제거는 대상 entry 만이 아니라 모든 entry 에서 — 남은 corpus 에 그 질문이 없다")
    void heldOutStripsQuestionFromEveryEntry() {
        List<Entry> entries = entries();
        RetrievalSimulator simulator = simulatorWithOneGoldTest();

        List<Entry> heldOut = simulator.entriesWithoutTest(VERSION_ID, EVAL_CASE_ID, entries);

        assertThat(heldOut).hasSameSizeAs(entries);
        assertThat(heldOut).allSatisfy(e -> assertThat(e.evalCasesText()).doesNotContain("알파"));
        // description·body 는 그대로 — held-out 이 지우는 건 corpus 보강분 하나뿐이다.
        assertThat(heldOut.get(0).description()).isEqualTo("정산 코드 기준");
        assertThat(heldOut.get(0).exprBody()).isEqualTo("body_1");
    }

    /**
     * 위 테스트는 corpus 문자열에서 질문이 사라졌는지만 본다. 그런데 held-out 이 실제로 지켜야 하는
     * 것은 <b>점수</b> 쪽이다 — 대상 문서에서만 빼도 문자열 검사는 통과하는데, BM25 는 collection
     * 통계를 쓰므로 그건 held-out 이 아니다. 그 차이를 여기서 잠근다.
     */
    @Test
    @DisplayName("held-out 은 무관한 문서의 bm25 점수까지 바꾼다 — collection 통계가 함께 움직인다")
    void heldOutShiftsCollectionStatisticsNotJustTheTargetDocument() {
        List<Entry> entries = entries();
        Map<String, Double> w = weights(1.0);
        RetrievalSimulator simulator = simulatorWithOneGoldTest();

        CandidateFeatures full =
                RetrievalSimulator.buildRetriever(entries, w).features("알파", 30);
        CandidateFeatures heldOut = RetrievalSimulator.buildRetriever(
                simulator.entriesWithoutTest(VERSION_ID, EVAL_CASE_ID, entries), w).features("알파", 30);

        // 2번은 "알파" 를 description 에 갖고 있어 held-out 이 지우는 corpus 보강분과 무관하다.
        // 그런데도 점수가 달라져야 한다 — 1번에서 질문이 빠지면 "알파" 를 가진 문서가 하나 줄어
        // df 가 내려가고(=idf 상승), 문서 하나가 짧아져 avgdl 도 바뀌기 때문이다.
        // 두 값이 같아진다면 제거가 대상 문서에만 적용됐다는 뜻이고, 그때 held-out 점수는 순위는
        // 그럴듯하게 나오면서 값만 낙관적으로 부푼다.
        assertThat(bm25Of(heldOut, 2L)).isNotEqualTo(bm25Of(full, 2L));
    }

    private static double bm25Of(CandidateFeatures features, long expressionId) {
        for (int i = 0; i < features.ids().length; i++) {
            if (features.ids()[i] == expressionId) return features.bm25()[i];
        }
        throw new AssertionError("후보에 없다: expressionId=" + expressionId);
    }

    @Test
    @DisplayName("인덱스를 재사용하고 weight 만 갈아끼운 결과 == 그 weight 로 새로 지은 결과")
    void reweightMatchesFreshBuild() {
        List<Entry> entries = entries();
        GoldCase gold = new GoldCase(EVAL_CASE_ID, QUESTION, Set.of(TARGET_ID));
        RetrievalSimulator simulator = simulatorWithOneGoldTest();
        HeldOutExpressionIndex index = HeldOutExpressionIndex.build(simulator,
                VERSION_ID, entries, List.of(gold), 5, weights(1.0), NO_PROGRESS);
        List<Entry> heldOutEntries = simulator.entriesWithoutTest(VERSION_ID, EVAL_CASE_ID, entries);

        for (double bm25 : new double[]{0.35, 1.0, 2.0}) {
            Map<String, Double> w = weights(bm25);
            w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 1.0);
            w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 0.7);
            w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 0.3);
            Set<Long> reused = index.topKFn(w).topK(gold, 5);
            Set<Long> fresh = RetrievalEvaluator.topKExpressionIds(
                    RetrievalSimulator.buildRetriever(heldOutEntries, w), QUESTION, 5);
            assertThat(reused).as("bm25=%s", bm25).isEqualTo(fresh);
        }
    }

    @Test
    @DisplayName("evalCaseId 없는 case 는 뺄 질문을 특정할 수 없어 전체 corpus 로 채점된다")
    void caseWithoutEvalCaseIdFallsBackToFullCorpus() {
        List<Entry> entries = entries();
        // evalCaseId 를 뺀 것 말고는 위 held-out 테스트와 같은 case.
        List<GoldCase> cases = List.of(new GoldCase(QUESTION, Set.of(TARGET_ID)));
        Map<String, Double> w = weights(1.0);
        // 라벨을 세운 simulator 를 쓴다 — build() 는 기준 corpus 를 entry 의 evalCasesText 가 아니라
        // 라벨에서 재조립한 것으로 맞추므로(델타와 같은 조립 규칙을 쓰려고), 라벨이 비면 기준 corpus
        // 자체가 비어 프로덕션과 다른 입력이 된다. 여기서 재는 것은 "evalCaseId 가 없으면 아무것도 빼지
        // 않는다" 이지 "corpus 가 비어도 되는가" 가 아니다.
        RetrievalSimulator simulator = simulatorWithOneGoldTest();

        double recall = RetrievalEvaluator.setRecall(
                HeldOutExpressionIndex.build(simulator,
                        VERSION_ID, entries, cases, 1, w, NO_PROGRESS).topKFn(w),
                cases, 1);

        assertThat(recall).isEqualTo(1.0);
    }
}
