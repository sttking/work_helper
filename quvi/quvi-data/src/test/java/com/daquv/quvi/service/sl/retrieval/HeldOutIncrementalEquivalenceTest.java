package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * Purpose: invariant — <b>held-out 색인을 증분으로 만들어도 전체 재구축과 같은 재료가 나온다.</b>
 *
 * <p>case 마다 corpus 에서 빠지는 질문은 한두 문서에만 붙어 있지만, BM25 는 collection 통계를 쓰므로
 * 그 제거가 <b>모든 문서의 점수</b>를 움직인다 — 단어가 문서에서 사라지면 {@code df} 가 줄어 idf 가
 * 오르고, 문서가 짧아지면 {@code avgdl} 이 바뀌어 길이 정규화가 전부 달라진다. 증분 경로가 이 셋 중
 * 하나라도 빠뜨리면 결과는 예외가 아니라 <b>조금 다른 숫자</b>로 나오고, 그 숫자로 고른 가중치는
 * 운영에서 최적이 아니게 된다.
 *
 * <p>비교 대상(oracle)은 기존의 느린 경로다 — 기대값을 사람이 적지 않으므로 픽스처가 늘어도 유지
 * 비용이 안 는다. {@code ids} 는 <b>순서까지</b> 비교한다: 동점이면 배열 앞쪽이 이기는 규칙이라
 * (CandidateFeatures#topK) 순서가 갈리면 top-K 경계에서 다른 답이 된다.
 *
 * <p>픽스처는 위 세 통계가 실제로 흔들리도록 짜여 있다. 무작위 데이터로는 통계가 거의 안 움직여
 * 잘못된 증분 구현도 통과한다.
 */
@ExtendWith(MockitoExtension.class)
class HeldOutIncrementalEquivalenceTest {

    private static final Long VERSION_ID = 42L;

    @Mock
    private ExpressionEvalCaseLabelLoader labelLoader;

    // ── 픽스처 ────────────────────────────────────────────────────────────────
    // evalCaseId → 질문. 3·4 번이 같은 문자열인 것은 의도다(중복 질문 함정).
    private static final Map<Long, String> QUESTIONS = new LinkedHashMap<>();
    // evalCaseId → 그 질문이 붙는 expressionId 들.
    private static final Map<Long, Set<Long>> EXPECTED = new LinkedHashMap<>();

    static {
        // 1: "고유단어" 는 이 질문에만 있다 → 빼면 df 가 0 이 된다.
        QUESTIONS.put(1L, "고유단어 정산 금액");
        EXPECTED.put(1L, Set.of(10L));
        // 2: "정산" 은 다른 문서에도 있다 → 빼도 df 는 남는다 (과다 차감 방지).
        QUESTIONS.put(2L, "정산 잔액");
        EXPECTED.put(2L, Set.of(11L));
        // 3·4: 같은 질문 문자열이 두 test 에 — 하나만 빠져야 한다.
        QUESTIONS.put(3L, "중복 질문 문장");
        EXPECTED.put(3L, Set.of(12L));
        QUESTIONS.put(4L, "중복 질문 문장");
        EXPECTED.put(4L, Set.of(12L));
        // 5: 한 test 가 expression 두 개에 붙는다 → 문서 두 개가 동시에 바뀐다.
        QUESTIONS.put(5L, "다중 라벨 대상");
        EXPECTED.put(5L, Set.of(13L, 14L));
        // 6: 이 질문을 빼면 15 번의 corpus 가 빈 문자열이 된다 → 문서 길이 0.
        QUESTIONS.put(6L, "유일 보강 문장 하나");
        EXPECTED.put(6L, Set.of(15L));
        // 7: 질문이 blank — 조립에서 제외되는 규칙이 양쪽 경로에서 같아야 한다.
        QUESTIONS.put(7L, "   ");
        EXPECTED.put(7L, Set.of(16L));
    }

    /** description 은 짧게 유지해 corpus 보강분이 문서 길이를 크게 흔들도록 둔다. */
    private static List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        out.add(new Entry(10L, "정산 코드", "body_10", ""));
        out.add(new Entry(11L, "잔액 조회", "body_11", ""));
        out.add(new Entry(12L, "중복 처리", "body_12", ""));
        out.add(new Entry(13L, "다중 라벨", "body_13", ""));
        out.add(new Entry(14L, "라벨 보조", "body_14", ""));
        out.add(new Entry(15L, "보강 대상", "body_15", ""));
        out.add(new Entry(16L, "blank 대상", "body_16", ""));
        // 질문이 하나도 안 붙는 문서들 — avgdl·df 변화의 영향을 받는 쪽이다(직접 바뀌지 않는다).
        for (int i = 17; i <= 40; i++) {
            out.add(new Entry((long) i, "무관 주제 " + i, "body_" + i, ""));
        }
        return out;
    }

    private static List<GoldCase> cases() {
        List<GoldCase> out = new ArrayList<>();
        for (Map.Entry<Long, String> e : QUESTIONS.entrySet()) {
            out.add(new GoldCase(e.getKey(), e.getValue(),
                    new LinkedHashSet<>(EXPECTED.get(e.getKey()))));
        }
        // evalCaseId 가 없는 case — 뺄 질문을 특정할 수 없어 전체 corpus 로 채점된다.
        out.add(new GoldCase("고유단어 정산 금액", Set.of(10L)));
        return out;
    }

    private static Map<String, Double> weights() {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, 1.0);
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 1.0);
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 1.0);
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 1.0);
        return w;
    }

    private RetrievalSimulator simulator() {
        when(labelLoader.loadExpectedByEvalCaseId(VERSION_ID)).thenReturn(EXPECTED);
        when(labelLoader.loadQuestionByEvalCaseId(VERSION_ID)).thenReturn(QUESTIONS);
        return new RetrievalSimulator(labelLoader);
    }

    /**
     * 증분이 전체 재구축과 같은 재료를 내는지 — 이 테스트 하나가 C 최적화의 안전망이다.
     * 픽스처의 7 개 case 가 각각 다른 함정을 건드린다(위 상수 주석 참고).
     */
    @Test
    @DisplayName("case 마다 증분으로 만든 재료가 전체 재구축과 값·순서까지 같다")
    void incrementalMatchesFullRebuildForEveryCase() {
        List<Entry> entries = entries();
        Map<String, Double> w = weights();
        RetrievalSimulator simulator = simulator();
        RetrievalSimulator.HeldOutCorpusSource source = simulator.heldOutCorpusSource(VERSION_ID);

        // 프로덕션과 같은 입력 상태 — entry 가 이미 전체 corpus 를 들고 온다.
        // (evalCaseId 가 없는 case 를 프로덕션이 어디로 보내는지는 HeldOutExpressionIndexTest 소관이다.
        //  여기서는 델타 자체의 등가만 본다 — 그 case 는 델타가 비어 base 그대로여야 한다.)
        List<Entry> withFullCorpus = withCorpus(entries, source.fullCorpus());
        ExpressionRetriever base = RetrievalSimulator.buildRetriever(withFullCorpus, w);

        for (GoldCase c : cases()) {
            CandidateFeatures expected = RetrievalSimulator.buildRetriever(
                    simulator.entriesWithoutTest(VERSION_ID, c.evalCaseId(), withFullCorpus), w)
                    .features(c.query(), 5);
            CandidateFeatures actual =
                    base.withCorpusReplaced(source.corpusWithout(c.evalCaseId())).features(c.query(), 5);

            String where = "evalCaseId=" + c.evalCaseId();
            assertThat(actual.ids()).as("%s ids", where).containsExactly(expected.ids());
            assertThat(actual.bm25()).as("%s bm25", where)
                    .containsExactly(expected.bm25(), within(1e-12));
            assertThat(actual.pairwise().length).as("%s strategy 수", where)
                    .isEqualTo(expected.pairwise().length);
            for (int s = 0; s < expected.pairwise().length; s++) {
                assertThat(actual.pairwise()[s]).as("%s pairwise[%d]", where, s)
                        .containsExactly(expected.pairwise()[s], within(1e-12));
            }
        }
    }

    /**
     * 위 테스트가 통과해도 델타가 base 를 오염시키면 <b>두 번째 case 부터</b> 틀린다. 순회 순서에
     * 의존하지 않도록 같은 base 를 반복해서 쓰고 결과가 매번 같은지 본다.
     */
    @Test
    @DisplayName("델타는 기준 색인을 오염시키지 않는다 — 같은 base 를 몇 번 써도 결과가 같다")
    void deltaDoesNotMutateTheBaseIndex() {
        List<Entry> entries = entries();
        Map<String, Double> w = weights();
        RetrievalSimulator simulator = simulator();
        RetrievalSimulator.HeldOutCorpusSource source = simulator.heldOutCorpusSource(VERSION_ID);
        ExpressionRetriever base = RetrievalSimulator.buildRetriever(
                withCorpus(entries, source.fullCorpus()), w);

        CandidateFeatures fullFirst = base.features("고유단어 정산 금액", 5);
        // 사이에 여러 case 의 델타를 만들어 쓴다 — base 를 건드렸다면 아래에서 드러난다.
        for (GoldCase c : cases()) {
            base.withCorpusReplaced(source.corpusWithout(c.evalCaseId())).features(c.query(), 5);
        }
        CandidateFeatures fullAgain = base.features("고유단어 정산 금액", 5);

        assertThat(fullAgain.ids()).containsExactly(fullFirst.ids());
        assertThat(fullAgain.bm25()).containsExactly(fullFirst.bm25(), within(1e-12));
    }

    private static List<Entry> withCorpus(List<Entry> entries, Map<Long, String> corpus) {
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            out.add(new Entry(e.expressionId(), e.description(), e.exprBody(),
                    corpus.getOrDefault(e.expressionId(), "")));
        }
        return out;
    }
}
