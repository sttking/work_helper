package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.MDC;

import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;

/**
 * Purpose: invariant — Query Guard Schedule 의 단계가 던지면 step row 의 오류 칸과 단계 실행 응답의 error 에는 예외 원문이
 * 아니라 정해진 문구와 오류 ID 가 실린다. 사람에게 쓴 거절만 그 문장 그대로 나간다.
 *
 * Rule: SS-I9
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardScheduleFailureHidesRawTextTest {

    private static final String RUN_ID = "run-raw-text";
    private static final String REQUEST_ID = "req-pipeline-1";
    private static final String RAW = "relation \"quvi_internal_tbl\" does not exist at 10.0.3.7";

    @Mock private QueryGuardRunService runService;
    @Mock private QueryGuardExecuteService executeService;
    @Mock private QueryGuardPoolCycleService poolCycleService;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private QueryGuardSettingsResolver settingsResolver;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardScheduleService service;

    @BeforeEach
    void setUp() {
        MDC.put("requestId", REQUEST_ID);
        when(runService.startStep(anyString(), anyString(), any())).thenReturn(7L);
    }

    @AfterEach
    void clear() {
        MDC.remove("requestId");
    }

    @Test
    void aStageFailureIsShownAsTheIncidentWordingWithTheErrorId() {
        when(lifecycle.purgeExpiredEvents()).thenThrow(new IllegalStateException(RAW));

        service.continueCycleAsync(RUN_ID, null, null);

        ArgumentCaptor<String> stepError = ArgumentCaptor.forClass(String.class);
        verify(runService).endStep(eq(7L), eq(QueryGuardRunStatus.FAILED), stepError.capture(), isNull());
        ArgumentCaptor<String> cycleError = ArgumentCaptor.forClass(String.class);
        verify(runService).endCycle(eq(RUN_ID), eq(QueryGuardRunStatus.FAILED), cycleError.capture());
        assertThat(List.of(stepError.getValue(), cycleError.getValue()))
                .allSatisfy(text -> assertThat(text).contains(QueryGuardFailureWording.STEP_FAILED)
                        .contains("오류 ID: " + REQUEST_ID).doesNotContain("quvi_internal_tbl").doesNotContain("10.0.3.7"));
    }

    @Test
    void aManualStepFailureAnswersWithTheIncidentWordingWithTheErrorId() {
        when(lifecycle.purgeExpiredEvents()).thenThrow(new IllegalStateException(RAW));

        Map<String, Object> response = service.runStep(RUN_ID, "purge", null);

        assertThat(response.get("status")).isEqualTo(QueryGuardRunStatus.FAILED);
        assertThat((String) response.get("error")).contains(QueryGuardFailureWording.STEP_FAILED)
                .contains("오류 ID: " + REQUEST_ID).doesNotContain("quvi_internal_tbl");
    }

    @Test
    void aRefusalWrittenForThePersonIsShownAsIs() {
        when(lifecycle.purgeExpiredEvents()).thenThrow(new BusinessException(ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS));

        Map<String, Object> response = service.runStep(RUN_ID, "purge", null);

        assertThat(response.get("error")).isEqualTo(ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS.getMessage());
    }
}
