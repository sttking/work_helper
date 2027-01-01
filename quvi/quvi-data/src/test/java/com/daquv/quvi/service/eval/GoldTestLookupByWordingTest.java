package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldCase;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Starter Question 과 gold 케이스의 연결은 <b>저장된 참조가 아니라 발화</b>다. 그래서
 * 판정이 gold 등록 게이트와 <b>같은 규칙</b>이어야 한다 — 앞뒤 공백만 걷고 비교한다
 * ({@code EvalCrudService.canonicalQuestion}). 한쪽만 다듬으면 "gold 있음"이라 보여 준 질문이
 * 등록에서는 새 케이스가 되고, 그 어긋남은 아무 오류도 내지 않는다.
 *
 * <p>없는 발화가 키에서 빠지는 것도 여기서 잠근다. 빈 값으로 채우면 호출부가 "gold 없음"과
 * "gold 는 있는데 판정이 없음"을 구별하지 못한다.
 *
 * <p>고르는 목록의 쪽 나눔도 여기서 잠근다: 한 쪽은 자기가 무엇을 남겼는지(전체 건수)를 함께 들고
 * 와야 한다 — 조용히 자르면 그 쪽이 전부인 줄 알고 없는 gold 를 다시 만든다.
 *
 * Rule: SQ-C3, SQ-C4, SQ-I11, SQ-I12, SQ-I18
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GoldTestLookupByWordingTest {

    private static final Long UNIVERSE = 3L;
    private static final Long MAIN = 30L;

    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private EvalRunService evalRunService;
    @Mock private TextStoreService textStoreService;
    @Mock private EvalCaseVersionService evalCaseVersionService;
    @InjectMocks private GoldEvalCaseLookupService goldEvalCaseLookupService;

    @Test
    void aQuestionFindsItsGoldCaseWhenTheWordingMatchesAfterTrimming() {
        given(Map.of(11, "이번 달 장기재고 현황을 알려줘"), Map.of());

        Map<String, GoldCase> links = goldEvalCaseLookupService.byQuestion(UNIVERSE,
                List.of("이번 달 장기재고 현황을 알려줘"));

        assertThat(links).containsOnlyKeys("이번 달 장기재고 현황을 알려줘");
        assertThat(links.get("이번 달 장기재고 현황을 알려줘").displayNo()).isEqualTo(111);
    }

    /**
     * 잠그는 주장: 앞뒤 공백은 <b>양쪽 모두</b>에서 걷힌다. Starter Question 은 저장할 때 본문을
     * 다듬으므로, 다듬기 전 표기로 남은 옛 gold 행이 "뒷받침 없음" 으로 보이면 안 된다.
     */
    @Test
    void surroundingWhitespaceIsTrimmedOnBothSidesJustLikeTheRegistrationGate() {
        given(Map.of(11, "  이번 달 장기재고 현황을 알려줘 "), Map.of());

        Map<String, GoldCase> links = goldEvalCaseLookupService.byQuestion(UNIVERSE,
                List.of("이번 달 장기재고 현황을 알려줘"));

        assertThat(links).containsOnlyKeys("이번 달 장기재고 현황을 알려줘");
        assertThat(links.get("이번 달 장기재고 현황을 알려줘").evalCaseId()).isEqualTo(11);
    }

    /** 공백 밖의 차이는 여전히 다른 발화다 — 다듬기가 matching 을 느슨하게 만들지 않는다. */
    @Test
    void aDifferentWordingIsStillADifferentQuestion() {
        given(Map.of(11, "이번 달 장기재고 현황을 알려줘"), Map.of());

        assertThat(goldEvalCaseLookupService.byQuestion(UNIVERSE,
                List.of("이번달 장기재고 현황을 알려줘"))).isEmpty();
    }

    @Test
    void aQuestionWithNoGoldCaseIsAbsentRatherThanEmpty() {
        given(Map.of(11, "다른 질문"), Map.of());

        assertThat(goldEvalCaseLookupService.byQuestion(UNIVERSE, List.of("추천 질문"))).isEmpty();
    }

    @Test
    void theLastVerdictRidesAlongAndNullMeansNotJudgedRatherThanFailed() {
        given(Map.of(11, "질문 A", 12, "질문 B"), Map.of(11, Boolean.FALSE));

        Map<String, GoldCase> links = goldEvalCaseLookupService.byQuestion(
                UNIVERSE, List.of("질문 A", "질문 B"));

        assertThat(links.get("질문 A").lastRunPassed()).isFalse();
        assertThat(links.get("질문 B").lastRunPassed()).isNull();
    }

    /** 뽑기 후보는 통과가 확인된 것만 — 실패한 것도, 판정이 없는 것도 사람 앞에 서지 않는다. */
    @Test
    void onlyGoldThatPassedItsLastRunIsADrawCandidate() {
        given(Map.of(11, "통과", 12, "실패", 13, "판정 없음"), Map.of(11, Boolean.TRUE, 12, Boolean.FALSE));

        assertThat(goldEvalCaseLookupService.drawCandidates(UNIVERSE))
                .extracting(GoldCase::question)
                .containsExactly("통과");
    }

    /** 운영자가 Eval Case 에서 뽑기를 끈 gold 는 통과했어도 후보가 아니다 — 값이 없는 케이스는 그대로 후보다. */
    @Test
    void goldWithStarterDrawTurnedOffIsNotADrawCandidateEvenWhenItPassed() {
        given(Map.of(11, "뽑힘", 12, "뺌"), Map.of(11, Boolean.TRUE, 12, Boolean.TRUE));
        evalCaseRepository.findByVersionIdOrderByIdAsc(MAIN).get(1).setStarterDraw(Boolean.FALSE);

        assertThat(goldEvalCaseLookupService.drawCandidates(UNIVERSE))
                .extracting(GoldCase::question)
                .containsExactly("뽑힘");
    }

    /**
     * 잠그는 주장: turn 0 이 되물음을 기대하는 케이스는 통과했어도 후보가 아니다 — Gold SQL 이 없어 gold 케이스가 아니고, 그 통과는
     * 문장이 답이 아니라 되물음을 받는다는 증거다. 뽑기와 운영자의 후보 수가 같은 자리를 읽으므로 둘 다 이것을 따른다.
     */
    @Test
    void aCaseWhoseTurnZeroExpectsAClarificationIsNotADrawCandidateEvenWhenItPassed() {
        given(Map.of(11, "SQL 기대", 12, "되물음 기대", 13, "명시한 SQL 기대"),
                Map.of(11, Boolean.TRUE, 12, Boolean.TRUE, 13, Boolean.TRUE));
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(MAIN);
        tests.get(1).setTurn0OutcomeType(OutcomeType.ASKS_CLARIFICATION.name());
        tests.get(2).setTurn0OutcomeType(OutcomeType.PRODUCES_SQL.name());

        assertThat(goldEvalCaseLookupService.drawCandidates(UNIVERSE))
                .extracting(GoldCase::question)
                .containsExactly("SQL 기대", "명시한 SQL 기대");
    }

    /** 중복 거부 게이트가 생기기 전 행 — 어느 쪽도 그 질문의 정답이라, 조회마다 흔들리지 않게 고른다. */
    @Test
    void olderDeploymentsWithTwoCasesOnTheSameWordingAlwaysShowTheFirstOne() {
        given(Map.of(11, "같은 질문", 12, "같은 질문"), Map.of());

        assertThat(goldEvalCaseLookupService.byQuestion(UNIVERSE, List.of("같은 질문")).get("같은 질문")
                .evalCaseId()).isEqualTo(11);
    }

    /**
     * 잠그는 주장: 고르는 목록은 <b>번호 순</b>으로 선다. 화면은 이 쪽이 전체의 어디인지를
     * "몇 번째–몇 번째 / 몇 건" 으로 말하는데, 목록이 역순이면 1–20 이라 적힌 쪽에 158..139 가
     * 서서 그 두 수가 서로 다른 것을 가리킨다.
     */
    @Test
    void theGoldPickListRunsInNumberOrderSoThePositionsMatchTheNumbers() {
        given(Map.of(11, "먼저 등록", 12, "나중 등록"), Map.of());

        assertThat(goldEvalCaseLookupService.pageOf(UNIVERSE, 0, 10).cases())
                .extracting(GoldCase::question)
                .containsExactly("먼저 등록", "나중 등록");
    }

    @Test
    void aPageCarriesHowManyItLeftBehindAndTheNextPageContinuesFromThere() {
        given(Map.of(11, "하나", 12, "둘", 13, "셋"), Map.of());

        GoldPage first = goldEvalCaseLookupService.pageOf(UNIVERSE, 0, 2);
        assertThat(first.cases()).extracting(GoldCase::question).containsExactly("하나", "둘");
        assertThat(first.total()).isEqualTo(3);

        assertThat(goldEvalCaseLookupService.pageOf(UNIVERSE, 2, 2).cases())
                .extracting(GoldCase::question)
                .containsExactly("셋");
    }

    /** 그 사이 케이스가 줄면 화면이 들고 있던 자리가 끝을 넘는다 — 그것은 오류가 아니라 빈 쪽이다. */
    @Test
    void askingPastTheEndIsAnEmptyPageRatherThanAnError() {
        given(Map.of(11, "하나"), Map.of());

        GoldPage page = goldEvalCaseLookupService.pageOf(UNIVERSE, 50, 10);

        assertThat(page.cases()).isEmpty();
        assertThat(page.total()).isEqualTo(1);
    }

    private void given(Map<Integer, String> questionByEvalCaseId, Map<Integer, Boolean> verdicts) {
        List<EvalCase> tests = questionByEvalCaseId.keySet().stream().sorted()
                .map(GoldTestLookupByWordingTest::test)
                .toList();
        when(evalCaseVersionService.readVersion(null, UNIVERSE)).thenReturn(MAIN);
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(MAIN)).thenReturn(tests);
        when(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), anyList(),
                eq("inputQuestion")))
                .thenReturn(questionByEvalCaseId.entrySet().stream().collect(
                        Collectors.toMap(e -> String.valueOf(e.getKey()), Map.Entry::getValue)));
        // 현재 main 의 케이스로 옮긴 판정 (전역 최신이 아니다) — 판정 조회가 결과 화면과 같은 자리를 쓴다.
        when(evalRunService.latestOverallPassedByCase(UNIVERSE, MAIN)).thenReturn(verdicts);
    }

    private static EvalCase test(Integer id) {
        return EvalCase.builder().id(id).universeId(UNIVERSE).displayNo(id * 10 + 1).build();
    }

}
