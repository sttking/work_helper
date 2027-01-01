package com.daquv.quvi.service.eval;

import java.util.Set;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.security.QuviRole;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.Optional;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.MaskDisplay;
import com.daquv.quvi.dto.eval.ResultPreview;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;

import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 민감 컬럼에 닿은 eval 결과가 저장소로 내보내는 텍스트 필드 중 민감 값의
 * 평문 출현 횟수 = 0, 그리고 at-rest 암호화한 필드는 열면 원래대로 돌아온다. 같은 저장분을 채점 화면으로 열면
 * 열람자의 역할에 맞게 가린 사본이 나간다.
 *
 * <p>eval 는 chat 과 <b>같은 값</b>을 다른 표에 한 번 더 적는다 — gold 표와 pred 표를 나란히,
 * 멀티턴이면 턴별 결과에 두 표의 표본과 답변까지. chat 결과만 at-rest 암호화하면 채점 화면이 같은 값을 평문으로
 * 도로 연다. 그래서 필드를 골라 보지 않고 이 결과로 나가는 write 전부를 훑는다.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 저장 경계로 나가는 문자열만 보면 된다.
 *
 * Rule: DM-C2, DM-O3, DM-O8, DM-O13
 */
class EvalResultSealingTest {

    private static final String AT_REST_KEY =
            Base64.getEncoder().encodeToString("quvi-test-at-rest-key-32bytes!!!".getBytes(StandardCharsets.UTF_8));
    private static final String SSN = "9001011234567";
    private static final String NAME = "홍길동";
    private static final String ANSWER = NAME + " 님의 주민번호는 " + SSN + " 입니다";

    private TextStoreService textStoreService;
    private EvalRunResultRepository resultRepository;
    private StoredValueCipher cipher;
    private EvalRunService service;
    // null 이면 열람자의 역할로 판정한다 — Masking Exception 은 정적 연결을 바꾸지 않고 이것으로 준다.
    private MaskingView exception;

    @BeforeEach
    void setUp() {
        textStoreService = mock(TextStoreService.class);
        resultRepository = mock(EvalRunResultRepository.class);
        // 맡은 행이 42 번으로 들어가고, 채우는 쪽이 그 행을 id 로 다시 읽는다.
        EvalRunResult[] claimed = new EvalRunResult[1];
        when(resultRepository.save(any(EvalRunResult.class))).thenAnswer(inv -> {
            EvalRunResult saved = inv.getArgument(0);
            saved.setId(42L);
            claimed[0] = saved;
            return saved;
        });
        when(resultRepository.findById(42L)).thenAnswer(inv -> Optional.ofNullable(claimed[0]));
        cipher = new StoredValueCipher(new SecretCipher(AT_REST_KEY, false));
        EvalRunRepository runRepository = mock(EvalRunRepository.class);
        service = new EvalRunService(runRepository, resultRepository,
                mock(EvalRunResultToolCallRepository.class), mock(EvalRunResultToolCallStepRepository.class),
                textStoreService, mock(LayerVersionRepository.class), mock(EvalCaseVersionService.class), cipher,
                mock(InstanceIdProvider.class), 100, Clock.systemDefaultZone(),
                () -> exception != null ? exception : MaskingViewer.currentView());
    }

    private static SqlResult table() {
        return new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("ssn", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{NAME, SSN})));
    }

    private static EvalComparisonResult result(boolean sensitiveTouched) {
        TurnOutcome turn = new TurnOutcome();
        turn.setTurnIndex(1);
        turn.setFinalAnswer(ANSWER);
        return EvalComparisonResult.builder()
                .workflowId("wf-test-1")
                .goldSql("SELECT name, ssn FROM emp")
                .predSql("SELECT name, ssn FROM emp")
                .goldResult(table())
                .predResult(table())
                .turnResults(List.of(turn))
                .finalAnswer(ANSWER)
                .sensitiveTouched(sensitiveTouched)
                // Masking 재료는 원본 값을 담는다 — 아래 "어떤 필드에도 평문이 없다" 가 이 필드까지 훑는다.
                .operatorMask(sensitiveTouched ? mask(Map.of(1, MaskFormat.FULL), Map.of(SSN, "***")) : null)
                .userMask(sensitiveTouched
                        ? mask(Map.of(0, MaskFormat.FULL, 1, MaskFormat.FULL), Map.of(SSN, "***", NAME, "***")) : null)
                .build();
    }

    private static MaskDisplay mask(Map<Integer, MaskFormat> plan, Map<String, String> values) {
        return new MaskDisplay(plan, plan, values);
    }

    /** 저장으로 나간 필드를 그대로 되읽게 한 뒤, 그 역할로 상세를 연다. */
    private EvalRunResultDto detailAs(String who, Set<QuviRole> roles, Map<String, String> stored) {
        EvalRunResult row = new EvalRunResult();
        row.setId(42L);
        return detailAs(who, roles, row, stored);
    }

    private EvalRunResultDto detailAs(String who, Set<QuviRole> roles, EvalRunResult row, Map<String, String> stored) {
        when(resultRepository.findById(42L)).thenReturn(Optional.of(row));
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_RUN_RESULT), any(), any()))
                .thenReturn(Map.of("42", stored));
        UserFixtures.setAuthentication(UserFixtures.createUser("u-" + who), roles);
        try {
            return service.getResultDetail(42L);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * 채점 화면은 사람에게 나가는 출구다 — 복호화한 원본이 아니라 열람자용으로 가린 사본을 낸다. 모든 사람에게
     * 가리는 컬럼(ssn)은 운영자에게도 가려지고, 일반 사용자에게만 가리는 컬럼(name)은 운영자에게만 보인다.
     */
    @Test
    void theScoringScreenShowsEachViewerTheirOwnMaskedCopy() {
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", result(true));
        Map<String, String> stored = writtenFields();

        EvalRunResultDto forOperator = detailAs("operator", UserFixtures.OPERATOR_ROLES, stored);
        EvalRunResultDto forUser = detailAs("customer", Set.of(), stored);

        assertThat(forOperator.getPredResult().rows().get(0)).containsExactly(NAME, "***");
        assertThat(forOperator.getGoldResult().rows().get(0)).containsExactly(NAME, "***");
        assertThat(forOperator.getFinalAnswer()).contains(NAME).doesNotContain(SSN);
        assertThat(forOperator.getTurnResults().get(0).getFinalAnswer()).contains(NAME).doesNotContain(SSN);
        assertThat(forUser.getPredResult().rows().get(0)).containsExactly("***", "***");
        assertThat(forUser.getFinalAnswer()).doesNotContain(NAME).doesNotContain(SSN);
        assertThat(forUser.getTurnResults().get(0).getFinalAnswer()).doesNotContain(NAME).doesNotContain(SSN);
    }

    /** Time·Trajectory 실패 사유도 결과·답변과 같은 입구에서 가린다 — 저장분은 원본을 풀어 두므로 읽는 쪽이 유일한 가림이다. */
    @Test
    void timeAndTrajectoryFailReasonsAreMaskedLikeTheResultReason() {
        EvalComparisonResult r = result(true);
        r.setTimeFailReason("시간 초과: " + SSN);
        r.setTrajectoryFailReason("호출 순서 불일치: " + SSN);
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", r);
        Map<String, String> stored = writtenFields();

        EvalRunResultDto forUser = detailAs("customer", Set.of(), stored);
        EvalRunResultDto forOperator = detailAs("operator", UserFixtures.OPERATOR_ROLES, stored);

        assertThat(forUser.getTimeFailReasonText()).isNotBlank().doesNotContain(SSN);
        assertThat(forUser.getTrajectoryFailReasonText()).isNotBlank().doesNotContain(SSN);
        assertThat(forOperator.getTimeFailReasonText()).isNotBlank().doesNotContain(SSN);
        assertThat(forOperator.getTrajectoryFailReasonText()).isNotBlank().doesNotContain(SSN);
    }

    /** 원본 예외를 받은 열람자는 저장분을 다시 열 때 원본을 본다 — 표·답은 at-rest 암호화로 원본이 남아 있다. */
    @Test
    void aPassOriginalExceptionShowsTheStoredOriginalOnReopening() {
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", result(true));
        Map<String, String> stored = writtenFields();

        exception = MaskingView.ORIGINAL;
        EvalRunResultDto shown = detailAs("editor", Set.of(QuviRole.SL_EDITOR), stored);

        assertThat(shown.getPredResult().rows().get(0)).containsExactly(NAME, SSN);
        assertThat(shown.getFinalAnswer()).isEqualTo(ANSWER);
    }

    /** 채점 화면을 여는 Semantic Layer 역할·Auditor 는 Masking 에서 customer 다 — 운영자는 Universe Admin·System Admin 뿐이다. */
    @Test
    void curationReadersWhoAreNotOperatorsSeeTheCustomerCopy() {
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", result(true));
        Map<String, String> stored = writtenFields();

        for (QuviRole role : List.of(QuviRole.SL_EDITOR, QuviRole.AUDITOR)) {
            EvalRunResultDto shown = detailAs(role.name(), Set.of(role), stored);

            assertThat(shown.getPredResult().rows().get(0)).containsExactly("***", "***");
            assertThat(shown.getFinalAnswer()).doesNotContain(NAME).doesNotContain(SSN);
        }
    }

    /**
     * 멀티턴 케이스의 앞 턴은 자기 표를 따로 싣는다 — 합친 재료의 표 판정은 마지막 턴 것이라, 앞 턴 표는 그 턴에 남긴
     * 판정으로 가린다. 턴의 오류 문구도 같은 값 집합으로 가린다. 턴 판정이 없는 옛 저장분이면 그 턴의 표를 버린다.
     */
    @Test
    void anEarlierTurnsTablesAndErrorAreMaskedByThatTurnsOwnPlan() {
        TurnOutcome first = new TurnOutcome();
        first.setTurnIndex(0);
        first.setError("조회 실패: " + SSN);
        // 이 턴의 표는 열 순서가 마지막 턴과 다르다 — ssn 이 0번 자리다.
        first.setGoldResultPreview(new ResultPreview(1, List.of("ssn", "name"),
                new ArrayList<>(List.<Object[]>of(new Object[]{SSN, NAME})), new ArrayList<>()));
        first.setPredResultPreview(new ResultPreview(1, List.of("ssn", "name"),
                new ArrayList<>(List.<Object[]>of(new Object[]{SSN, NAME})), new ArrayList<>()));
        TurnOutcome last = new TurnOutcome();
        last.setTurnIndex(1);
        MaskDisplay lastTurn = mask(Map.of(1, MaskFormat.FULL), Map.of(SSN, "***"));
        EvalComparisonResult r = result(true);
        r.setTurnResults(List.of(first, last));
        r.setOperatorMask(lastTurn.withTurns(List.of(
                new MaskDisplay.TurnPlan(Map.of(0, MaskFormat.FULL), Map.of(0, MaskFormat.FULL)),
                MaskDisplay.TurnPlan.of(lastTurn))));
        r.setUserMask(null);

        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", r);
        TurnOutcome shown = detailAs("operator", UserFixtures.OPERATOR_ROLES, writtenFields())
                .getTurnResults().get(0);

        assertThat(shown.getGoldResultPreview().getHead().get(0)).containsExactly("***", NAME);
        assertThat(shown.getPredResultPreview().getHead().get(0)).containsExactly("***", NAME);
        assertThat(shown.getError()).doesNotContain(SSN);

        r.setOperatorMask(lastTurn);
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", r);
        TurnOutcome legacy = detailAs("operator", UserFixtures.OPERATOR_ROLES, writtenFields())
                .getTurnResults().get(0);
        assertThat(legacy.getGoldResultPreview()).isNull();
        assertThat(legacy.getPredResultPreview()).isNull();
    }

    /** 재료는 따로 커밋된다 — 그 write 만 실패한 결과를 다시 열면, 가릴 것이 없던 결과로 읽지 않고 표·문장을 전부 가린다. */
    @Test
    void aResultWhoseMaskingMaterialWasNotWrittenIsShownFullyMaskedOnReopening() {
        doThrow(new IllegalStateException("text_store down")).when(textStoreService).write(
                eq(TextStoreEntityType.EVAL_RUN_RESULT), anyString(), eq(EvalRunService.FIELD_MASK_DISPLAY), anyString());
        EvalRunResult saved = EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", result(true));
        Map<String, String> stored = writtenFields();
        stored.remove(EvalRunService.FIELD_MASK_DISPLAY);

        for (Set<QuviRole> roles : List.of(UserFixtures.OPERATOR_ROLES, Set.<QuviRole>of())) {
            EvalRunResultDto shown = detailAs("viewer", roles, saved, stored);

            assertThat(shown.getGoldResult()).isNull();
            assertThat(shown.getPredResult()).isNull();
            assertThat(shown.getFinalAnswer()).isEqualTo(SensitiveMasker.RESTORE_FAILED_MARKER);
            assertThat(shown.getTurnResults().get(0).getFinalAnswer()).isEqualTo(SensitiveMasker.RESTORE_FAILED_MARKER);
        }
    }

    /** EVAL_RUN_RESULT 로 나간 field → 값. 같은 field 가 두 번 나가면 뒤 값이 이긴다(저장소의 replace 와 같다). */
    private Map<String, String> writtenFields() {
        ArgumentCaptor<String> field = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(textStoreService, atLeastOnce()).write(
                eq(TextStoreEntityType.EVAL_RUN_RESULT), anyString(), field.capture(), text.capture());
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < field.getAllValues().size(); i++) {
            out.put(field.getAllValues().get(i), text.getAllValues().get(i));
        }
        return out;
    }

    @Test
    void aSensitiveResultLeavesNoPlaintextValueInAnyStoredField_andOpensBack() {
        EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", result(true));

        Map<String, String> fields = writtenFields();
        assertThat(fields.values())
                .as("채점 화면으로 가는 어떤 필드에도 민감 값이 평문으로 남지 않는다")
                .noneMatch(text -> text.contains(SSN) || text.contains(NAME));
        for (String sealed : List.of(EvalRunService.FIELD_GOLD_RESULT, EvalRunService.FIELD_PRED_RESULT,
                EvalRunService.FIELD_TURN_RESULTS, EvalRunService.FIELD_FINAL_ANSWER)) {
            assertThat(cipher.open(fields.get(sealed)))
                    .as("%s 는 별표가 아니라 at-rest 암호화다 — 다시 열면 채점 당시의 표가 그대로 선다", sealed)
                    .contains(SSN);
        }
        assertThat(fields.get(EvalRunService.FIELD_TURN_RESULTS))
                .as("턴별 결과 안의 답변도 결과 답변과 같은 기준으로 at-rest 암호화된다")
                .doesNotContain(ANSWER);
        assertThat(cipher.open(fields.get(EvalRunService.FIELD_TURN_RESULTS))).contains(ANSWER);
    }

    /** 사유·판정 상세·오류 문구는 행의 원본 값을 싣는다 — 한 결과 안에서 이것만 가린 채로 적으면 그 기준이 갈린다. */
    private static EvalComparisonResult withTexts(EvalComparisonResult r) {
        r.setResultFailReason("gold[" + NAME + ", " + SSN + "] ≠ pred[" + NAME + "]");
        r.setTimeFailReason("느림: " + SSN);
        r.setTrajectoryFailReason("도구 인자: " + NAME);
        r.setVerdictDetail("첫 불일치 행: " + NAME + " / " + SSN);
        r.setErrorMessage("값 " + SSN + " 비교 중 실패");
        return r;
    }

    @Test
    void reasonsVerdictDetailAndErrorOfASensitiveResultAreSealed_andShownMaskedPerViewer() {
        EvalRunResult row = EvalAnswers.answer(service, resultRepository, 1L, 7, "고객 주민번호 보여줘", withTexts(result(true)));
        Map<String, String> fields = writtenFields();

        assertThat(fields.values())
                .as("짧은 값(이름)도, 운영자에게 가리지 않는 값도 평문으로 남지 않는다")
                .noneMatch(text -> text.contains(SSN) || text.contains(NAME));
        assertThat(row.getVerdictDetail()).isEqualTo(EvalRunService.SEALED_IN_TEXT_STORE);
        assertThat(row.getErrorMessage()).isEqualTo(EvalRunService.SEALED_IN_TEXT_STORE);
        for (String sealed : List.of(EvalRunService.FIELD_RESULT_FAIL_REASON, EvalRunService.FIELD_VERDICT_DETAIL,
                EvalRunService.FIELD_ERROR_MESSAGE)) {
            assertThat(cipher.open(fields.get(sealed))).as(sealed).contains(SSN);
        }

        EvalRunResultDto forOperator = detailAs("operator", UserFixtures.OPERATOR_ROLES, row, fields);
        assertThat(forOperator.getVerdictDetail()).contains(NAME).doesNotContain(SSN);
        assertThat(forOperator.getErrorMessage()).startsWith("값 ").doesNotContain(SSN);
        assertThat(forOperator.getResultFailReasonText()).contains(NAME).doesNotContain(SSN);
        assertThat(forOperator.getTrajectoryFailReasonText()).isEqualTo("도구 인자: " + NAME);
        EvalRunResultDto forUser = detailAs("customer", Set.of(), row, fields);
        assertThat(forUser.getVerdictDetail()).doesNotContain(NAME).doesNotContain(SSN);
        assertThat(forUser.getResultFailReasonText()).doesNotContain(NAME).doesNotContain(SSN);
    }

    @Test
    void aResultThatNeverTouchedASensitiveColumnIsStoredInTheClear() {
        // chat 결과와 같은 기준 — 닿지 않은 결과까지 at-rest 암호화하면 모든 채점 이력이 키 하나에 묶인다.
        EvalRunResult row = EvalAnswers.answer(service, resultRepository, 1L, 7, "부서 목록", withTexts(result(false)));

        Map<String, String> fields = writtenFields();
        assertThat(row.getVerdictDetail()).contains(NAME);
        assertThat(row.getErrorMessage()).contains(SSN);
        assertThat(fields).doesNotContainKeys(EvalRunService.FIELD_VERDICT_DETAIL, EvalRunService.FIELD_ERROR_MESSAGE);
        assertThat(fields.get(EvalRunService.FIELD_RESULT_FAIL_REASON)).contains(NAME);
        assertThat(fields.get(EvalRunService.FIELD_GOLD_RESULT)).contains(NAME);
        assertThat(fields.get(EvalRunService.FIELD_FINAL_ANSWER)).contains(NAME);
        assertThat(fields.get(EvalRunService.FIELD_TURN_RESULTS)).contains(ANSWER);
    }

    /** 닿지 않은 결과의 Masking 재료(Hide on screens·Hide from users 값)는 평문이라, 키가 바뀌어도 표·문장이 살아 있다. */
    @Test
    void aResultThatNeverTouchedASensitiveColumnKeepsItsMaskingMaterialInTheClear() {
        EvalComparisonResult r = result(false);
        r.setOperatorMask(mask(Map.of(), Map.of()));
        r.setUserMask(mask(Map.of(0, MaskFormat.FULL), Map.of(NAME, "***")));
        EvalAnswers.answer(service, resultRepository, 1L, 7, "부서 목록", r);
        Map<String, String> fields = writtenFields();

        assertThat(fields.get("maskDisplay"))
                .as("재료는 at-rest 암호화되지 않은 JSON 이다")
                .contains(NAME)
                .isEqualTo(cipher.open(fields.get("maskDisplay")));

        StoredValueCipher lostKey = new StoredValueCipher(new SecretCipher(
                Base64.getEncoder().encodeToString("another-at-rest-key-32-bytes!!!!".getBytes(StandardCharsets.UTF_8)),
                false));
        ReflectionTestUtils.setField(service, "storedValueCipher", lostKey);
        EvalRunResultDto shown = detailAs("customer", Set.of(), fields);
        assertThat(shown.getPredResult()).isNotNull();
        assertThat(shown.getPredResult().rows().get(0)).containsExactly("***", SSN);
    }
}
