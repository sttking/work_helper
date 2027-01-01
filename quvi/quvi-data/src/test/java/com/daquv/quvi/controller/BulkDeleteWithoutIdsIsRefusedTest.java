package com.daquv.quvi.controller;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.dto.eval.EvalCaseBulkDeleteRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.eval.EvalCaseClassificationService;
import com.daquv.quvi.service.eval.EvalCaseReferenceService;
import com.daquv.quvi.service.eval.EvalCaseSearchService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EffortPresetVerdictService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.eval.casefile.EvalCaseFileService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — SQL Eval Case 일괄 삭제가 {@code ids} 없는 본문({@code {}})을 받으면 NPE 로 500 이
 * 되던 것을, 입력 오류(INVALID_INPUT)로 거절한다.
 */
class BulkDeleteWithoutIdsIsRefusedTest {

    private final EvalExecutionController controller = new EvalExecutionController(
            mock(GlobalEvalSettingsService.class), mock(EvalCrudService.class),
            mock(EvalRunService.class), mock(EvalRunComparisonService.class), mock(EffortPresetVerdictService.class),
            mock(EvalCaseClassificationService.class), mock(EvalCaseReferenceService.class),
            mock(UniverseScopeGuard.class), mock(EvalProfileService.class), mock(EvalCaseFileService.class),
            mock(EvalCaseImpactService.class), mock(EvalCaseSearchService.class));

    @Test
    void bodyWithoutIdsIsRefusedAsInvalidInput() {
        assertThatThrownBy(() -> controller.deleteEvalCases(new EvalCaseBulkDeleteRequest()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
    }
}
