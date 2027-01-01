package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.ComparedColumn;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 케이스 pass = 전 턴 AND 이고, 저장은 text_store JSON(무테이블)이다. 멀티턴 케이스의 턴별 요약(turnResults)이 저장 후 복원되어
 * 뷰어가 "어느 턴이 깨졌는지"를 표시할 수 있어야 한다. 단일 턴은 turnResults 를 저장하지 않는다
 * (null → 미저장 = 기존 경로 불변).
 *
 * <p>실 text_store(H2)로 save→read round-trip 을 검증한다 (외부 의존성 아님 — 내부 영속 seam).
 *
 * Rule: TI-I29, TI-I31, TI-I32
 */
class EvalRunServiceTurnResultsPersistenceTest extends BaseIntegrationTest {

    private static final Integer DB = 99303;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private TextStoreService textStoreService;

    @Test
    void multiTurnResult_turnResultsRoundTripThroughTextStore() {
        // given: turn-0 + 후속 턴 1개의 요약을 담은 멀티턴 결과
        Long runId = newRun();
        List<TurnOutcome> turns = List.of(
                TurnOutcome.builder()
                        .turnIndex(0).question("5월 잔액은?")
                        .predSql("SELECT bal FROM t").goldSql("SELECT bal FROM t")
                        .finalAnswer("잔액은 100 입니다").overallPassed(true).resultPassed(true)
                        .build(),
                TurnOutcome.builder()
                        .turnIndex(1).question("그 중 상위 3개만")
                        .predSql("SELECT bal FROM t ORDER BY bal DESC")
                        .goldSql("SELECT bal FROM t ORDER BY bal DESC LIMIT 3")
                        .finalAnswer("상위 3개는 ...").overallPassed(false).resultPassed(false)
                        .resultFailReason("행 수 불일치").build());
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .goldSql("SELECT bal FROM t ORDER BY bal DESC LIMIT 3")
                .predSql("SELECT bal FROM t ORDER BY bal DESC")
                .turnResults(turns)
                .build();

        // when: 저장 후 상세 조회(FULL load)
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "5월 잔액은?", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then: 턴별 요약이 순서·필드 그대로 복원된다
        assertThat(dto.getTurnResults()).hasSize(2);
        assertThat(dto.getTurnResults().get(0).getTurnIndex()).isEqualTo(0);
        assertThat(dto.getTurnResults().get(0).getOverallPassed()).isTrue();
        assertThat(dto.getTurnResults().get(1).getTurnIndex()).isEqualTo(1);
        assertThat(dto.getTurnResults().get(1).getOverallPassed()).isFalse();
        assertThat(dto.getTurnResults().get(1).getResultFailReason()).isEqualTo("행 수 불일치");
        assertThat(dto.getTurnResults().get(1).getGoldSql())
                .isEqualTo("SELECT bal FROM t ORDER BY bal DESC LIMIT 3");
    }

    @Test
    void singleTurnResult_turnResultsNull_notPersisted() {
        // given: turnResults 없는 단일 턴 결과
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .goldSql("SELECT 1").predSql("SELECT 1")
                .build();

        // when
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 2, "단일 턴 질문", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then: 단일 턴은 turnResults 미저장 → null (기존 경로 불변)
        assertThat(dto.getTurnResults()).isNull();
    }

    @Test
    void unshapedSql_roundTripsPerResultAndPerTurn_andIsEmptyOnAResultThatNeverHadOne() {
        // boundary — 화면의 「실행문」(셰이핑 전 본문)은 작성 원문 + 변형 목록으로 되돌릴 수 없어 따로 남긴다.
        // 남긴 적 없는 결과(옛 run·실행되지 않은 pred)는 빈 채로 읽혀야 한다 — 원문으로 메우면 안 돈다.
        Long runId = newRun();
        List<TurnOutcome> turns = List.of(
                TurnOutcome.builder().turnIndex(0).question("5월 잔액은?")
                        .predSql("SELECT 잔액 FROM 거래").predUnshapedSql("SELECT bal FROM trx")
                        .goldSql("SELECT bal FROM trx WHERE d >= '{{m}}'")
                        .goldUnshapedSql("SELECT bal FROM trx WHERE d >= '2026-10-01'")
                        .overallPassed(true).build(),
                TurnOutcome.builder().turnIndex(1).question("상위 3개만")
                        .predSql("SELECT 잔액 FROM 거래 LIMIT 3").overallPassed(false).build());
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false)
                .goldSql("SELECT bal FROM trx WHERE d >= '{{m}}'")
                .goldUnshapedSql("SELECT bal FROM trx WHERE d >= '2026-10-01'")
                .predSql("SELECT 잔액 FROM 거래 LIMIT 3")
                .turnResults(turns)
                .build();

        EvalRunResultDto dto = evalRunService.getResultDetail(
                EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 4, "5월 잔액은?", r).getId());

        assertThat(dto.getGoldUnshapedSql()).isEqualTo("SELECT bal FROM trx WHERE d >= '2026-10-01'");
        assertThat(dto.getPredUnshapedSql()).isNull();
        assertThat(dto.getTurnResults().get(0).getPredUnshapedSql()).isEqualTo("SELECT bal FROM trx");
        assertThat(dto.getTurnResults().get(0).getGoldUnshapedSql())
                .isEqualTo("SELECT bal FROM trx WHERE d >= '2026-10-01'");
        assertThat(dto.getTurnResults().get(1).getPredUnshapedSql()).isNull();
    }

    @Test
    void nonSqlOutcomeFields_roundTripThroughTextStore() {
        // given: SQL 없이 끝나는 종류(ASKS_CLARIFICATION)를 담은 턴 요약
        Long runId = newRun();
        List<TurnOutcome> turns = List.of(
                TurnOutcome.builder()
                        .turnIndex(0).question("5월 잔액은?")
                        .overallPassed(true).resultPassed(true)
                        .outcomeExpected(OutcomeType.PRODUCES_SQL)
                        .outcomeActual(OutcomeType.PRODUCES_SQL)
                        .outcomeTypePassed(true)
                        .build(),
                TurnOutcome.builder()
                        .turnIndex(1).question("그 지점 매출은?")
                        .finalAnswer("어느 지점인가요?")
                        .overallPassed(false)
                        .outcomeExpected(OutcomeType.ASKS_CLARIFICATION)
                        .outcomeActual(OutcomeType.ASKS_CLARIFICATION)
                        .outcomeTypePassed(true)
                        .build());
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .turnResults(turns)
                .build();

        // when
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 3, "5월 잔액은?", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then: 뷰어가 종류 배지와 답 문장을 그리려면 이 필드들이 살아서 돌아와야 한다
        assertThat(dto.getTurnResults().get(1).getOutcomeExpected())
                .isEqualTo(OutcomeType.ASKS_CLARIFICATION);
        assertThat(dto.getTurnResults().get(1).getOutcomeTypePassed()).isTrue();
        assertThat(dto.getTurnResults().get(1).getFinalAnswer()).isEqualTo("어느 지점인가요?");
    }

    @Test
    void legacyTurnResultsJson_withMissingAndUnknownFields_restores() {
        // refactor-safety — 지금 필드 일부가 없고 지금은 없는 키를 가진 옛 turnResults JSON 이 그대로 읽혀야 한다.
        // strict 파싱으로 붙으면 과거 run 상세의 턴 카드가 통째로 사라진다.
        //
        // 구 스키마 JSON 을 직접 심는다. 결과를 한 번 쓴 뒤 덮어쓰지 않는 이유: 이 테스트는
        // @Transactional 이라 두 번째 write 의 bulk delete 가 1차 캐시의 TextStore 를 비우지 못해
        // 같은 복합키로 DuplicateKey 가 난다(테스트 하네스 한정 — 프로덕션은 필드당 1회 write).
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .build();   // turnResults 없음 → 이 필드는 미저장(위 singleTurn 테스트가 잠근 동작)
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 4, "q", r);

        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(saved.getId()),
                EvalRunService.FIELD_TURN_RESULTS,
                "[{\"turnIndex\":0,\"question\":\"q\",\"overallPassed\":true,\"resultPassed\":true,"
                        + "\"rubricPassed\":false,\"rubricFailReason\":\"금칙 언급: x\"}]");

        // when
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then
        assertThat(dto.getTurnResults()).hasSize(1);
        assertThat(dto.getTurnResults().get(0).getOverallPassed()).isTrue();
        assertThat(dto.getTurnResults().get(0).getOutcomeExpected()).isNull();
    }

    @Test
    void storedUndeclarableExpectedKind_inTurnSummary_readsAsUndeclared() {
        // invariant — 턴 요약에 저장된, 선언할 수 없는 기대 종류(ERROR)는 미선언으로 읽힌다. 실제 종류의 ERROR 는 그대로다.
        Long runId = newRun();
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 7, "q",
                EvalComparisonResult.builder().overallPassed(false).resultPassed(false).build());
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(saved.getId()),
                EvalRunService.FIELD_TURN_RESULTS,
                "[{\"turnIndex\":0,\"question\":\"q\",\"outcomeExpected\":\"ERROR\","
                        + "\"outcomeActual\":\"ERROR\"}]");

        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        assertThat(dto.getTurnResults()).hasSize(1);
        assertThat(dto.getTurnResults().get(0).getOutcomeExpected()).isNull();
        assertThat(dto.getTurnResults().get(0).getOutcomeActual()).isEqualTo(OutcomeType.ERROR);
    }

    @Test
    void comparedColumns_reopenWithNamesOnly_withoutMismatchValues() {
        // invariant — 저장된 결과를 다시 열어도 어느 열을 비교했는지 보이고, 열 대조의 값 예시(고객 데이터)는 남지 않는다.
        Long runId = newRun();
        SqlEvalResult ev = SqlEvalResult.fail(SqlEvalResult.Category.COLUMN_MATCH, "값 다름", 3, 3, List.of(
                new SqlEvalResult.ColumnMatch("cust_nm", "customer_name", true),
                new SqlEvalResult.ColumnMatch("loan_amt", null, false,
                        List.of(new SqlEvalResult.ValueMismatch(830000000L, 830500000L)), "값 다름 1건: 830500000")));
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .goldSql("SELECT cust_nm, loan_amt FROM t").predSql("SELECT customer_name, loan_balance FROM t")
                .evalResult(ev)
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 5, "q", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        assertThat(dto.getComparedColumns()).containsExactly(
                new ComparedColumn("cust_nm", "customer_name"), new ComparedColumn("loan_amt", null));
        String stored = textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(saved.getId()),
                EvalRunService.FIELD_COMPARED_COLUMNS);
        assertThat(stored).doesNotContain("830500000").doesNotContain("830000000");
    }

    @Test
    void comparedColumns_perTurn_roundTripThroughTurnResults() {
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .turnResults(List.of(TurnOutcome.builder()
                        .turnIndex(0).question("q").overallPassed(true).resultPassed(true)
                        .comparedColumns(List.of(new ComparedColumn("bal", "balance")))
                        .build()))
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 6, "q", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        assertThat(dto.getTurnResults().get(0).getComparedColumns())
                .containsExactly(new ComparedColumn("bal", "balance"));
    }

    @Test
    void altGoldPass_keepsItsIndexAndReason_onTheResultAndOnTheTurnSummary() {
        // invariant — 대체 gold 로 통과한 판정은 저장 뒤에도 그 1-based 번호와 이유를 보인다. 없으면 gold 칸의 대체 gold SQL 이
        // 주 gold 로 읽히고 통과가 주 gold 통과와 구분되지 않는다.
        Long runId = newRun();
        EvalComparisonResult single = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .goldSql("SELECT sa FROM t").predSql("SELECT sa FROM t")
                .matchedGoldVariant(2).matchedGoldReason("계절조정 계열")
                .build();
        EvalComparisonResult multi = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .matchedGoldVariant(1).matchedGoldReason("기간 경계")
                .turnResults(List.of(
                        TurnOutcome.builder().turnIndex(0).question("q").goldSql("SELECT alt FROM t")
                                .overallPassed(true).resultPassed(true)
                                .matchedGoldVariant(1).matchedGoldReason("기간 경계").build(),
                        TurnOutcome.builder().turnIndex(1).question("q2").overallPassed(true).resultPassed(true)
                                .build()))
                .build();
        EvalComparisonResult primary = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true).goldSql("SELECT 1").build();

        EvalRunResultDto singleDto = evalRunService.getResultDetail(
                EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 8, "q", single).getId());
        EvalRunResultDto multiDto = evalRunService.getResultDetail(
                EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 9, "q", multi).getId());
        EvalRunResultDto primaryDto = evalRunService.getResultDetail(
                EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 10, "q", primary).getId());

        assertThat(singleDto.getMatchedGoldVariant()).isEqualTo(2);
        assertThat(singleDto.getMatchedGoldReason()).isEqualTo("계절조정 계열");
        assertThat(multiDto.getMatchedGoldVariant()).isEqualTo(1);
        assertThat(multiDto.getTurnResults().get(0).getMatchedGoldVariant()).isEqualTo(1);
        assertThat(multiDto.getTurnResults().get(0).getMatchedGoldReason()).isEqualTo("기간 경계");
        assertThat(multiDto.getTurnResults().get(1).getMatchedGoldVariant()).isNull();
        assertThat(primaryDto.getMatchedGoldVariant()).isNull();
        assertThat(primaryDto.getMatchedGoldReason()).isNull();
    }

    private Long newRun() {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("turn-results-test")
                // 평가 실행은 범위 단위다 — 이 테스트가 보는 것은 아니지만 축 없이는 태어나지 않는다.
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build());
        return run.getId();
    }
}
