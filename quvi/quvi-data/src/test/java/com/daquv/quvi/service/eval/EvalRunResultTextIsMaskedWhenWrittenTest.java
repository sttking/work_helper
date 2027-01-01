package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.MaskDisplay;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 남는 기록은 적는 시점에 처리한다. eval 결과가 Hide from everyone column 에 닿았으면,
 * 불일치 사유·판정 상세·오류 문구도 표·답변과 함께 at-rest 암호화되어 저장된다 — 화면에서만 가리면 저장분을 직접
 * 보는 사람에게 원본이 그대로 보인다.
 */
class EvalRunResultTextIsMaskedWhenWrittenTest extends BaseIntegrationTest {

    private static final String SECRET = "900101-1234567";

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private TextStoreService textStoreService;

    @Test
    void textRecordsOfASensitiveResultCarryNoOriginalValue() {
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .sensitiveTouched(true)
                .operatorMask(new MaskDisplay(Map.of(), Map.of(), Map.of(SECRET, "******-*******")))
                .resultFailReason("gold[" + SECRET + "] ≠ pred[000000-0000000]")
                .verdictDetail("첫 불일치 행: " + SECRET)
                .errorMessage("값 " + SECRET + " 비교 중 실패")
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, newRun(), 1, "주민번호로 찾아줘", r);

        String failReason = textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT,
                String.valueOf(saved.getId()), EvalRunService.FIELD_RESULT_FAIL_REASON);
        EvalRunResult row = evalRunResultRepository.findById(saved.getId()).orElseThrow();
        assertThat(failReason).isNotBlank().doesNotContain(SECRET);
        assertThat(row.getVerdictDetail()).isNotBlank().doesNotContain(SECRET);
        assertThat(row.getErrorMessage()).isNotBlank().doesNotContain(SECRET);
    }

    @Test
    void aResultThatTouchedNothingSensitiveIsWrittenAsIs() {
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .resultFailReason("gold[100] ≠ pred[90]")
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, newRun(), 2, "잔액은?", r);

        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT,
                String.valueOf(saved.getId()), EvalRunService.FIELD_RESULT_FAIL_REASON))
                .isEqualTo("gold[100] ≠ pred[90]");
    }

    private Long newRun() {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("masked-text-test")
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build()).getId();
    }
}
