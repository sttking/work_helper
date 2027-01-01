package com.daquv.quvi.service.report;

import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/**
 * Purpose: property — 턴 기록은 사용자의 턴을 인질로 잡지 않는다. 이 기록은 그 턴에 붙는 관측이라,
 *          실패하면 <b>조용히 안 남기고 끝난다</b>.
 */
@ExtendWith(MockitoExtension.class)
class ReportDocumentRecorderTest {

    private static final String WORKFLOW_ID = "wf-1";

    @Mock private WorkflowRepository workflowRepository;

    @InjectMocks private ReportDocumentRecorder recorder;

    @Test
    @DisplayName("기록이 실패해도 턴으로 예외가 새지 않는다")
    void recordingFailureNeverReachesTheTurn() {
        doThrow(new RuntimeException("db down")).when(workflowRepository).recordSubjectReport(any(), any());
        doThrow(new RuntimeException("db down")).when(workflowRepository).recordMadeReport(any(), any());

        assertThatCode(() -> recorder.recordSubject(WORKFLOW_ID, 51L)).doesNotThrowAnyException();
        assertThatCode(() -> recorder.recordMade(WORKFLOW_ID, 51L)).doesNotThrowAnyException();
    }
}
