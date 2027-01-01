package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: incident — 한글 오류 문구가 컬럼 폭(바이트)을 넘어 결과 행 INSERT 가 실패하면 결과 행이 한 건도 없는 run 이
 * 남는다. 컬럼에 싣는 문구는 글자 수가 아니라 UTF-8 바이트로 자른다(Oracle 은 VARCHAR 를 바이트로 잰다).
 */
class EvalRunResultColumnWidthTest {

    @Test
    void koreanErrorAndVerdictTextFitTheirColumnsInBytes() {
        EvalRunResultRepository resultRepository = mock(EvalRunResultRepository.class);
        EvalRunResult claimed = EvalRunResult.builder().runId(1L).evalCaseId(7).build();
        claimed.setId(42L);
        when(resultRepository.findById(42L)).thenReturn(Optional.of(claimed));
        when(resultRepository.save(any(EvalRunResult.class))).thenAnswer(inv -> inv.getArgument(0));
        EvalRunRepository runRepository = mock(EvalRunRepository.class);
        EvalRunService service = new EvalRunService(runRepository, resultRepository,
                mock(EvalRunResultToolCallRepository.class), mock(EvalRunResultToolCallStepRepository.class),
                mock(TextStoreService.class), mock(LayerVersionRepository.class), mock(EvalCaseVersionService.class),
                mock(StoredValueCipher.class), mock(InstanceIdProvider.class), 200);
        String korean = "되물음에 답하지 않았다 ".repeat(400);
        EvalComparisonResult result = EvalComparisonResult.builder()
                .workflowId("wf-1").errorMessage(korean).verdictDetail(korean).build();

        service.updateResultById(42L, "질문", result);

        ArgumentCaptor<EvalRunResult> saved = ArgumentCaptor.forClass(EvalRunResult.class);
        verify(resultRepository, atLeastOnce()).save(saved.capture());
        EvalRunResult row = saved.getAllValues().get(0);
        assertThat(row).isSameAs(claimed);
        assertThat(row.getErrorMessage().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(2000);
        assertThat(row.getVerdictDetail().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4000);
        assertThat(row.getErrorMessage()).isNotEmpty();
    }
}
