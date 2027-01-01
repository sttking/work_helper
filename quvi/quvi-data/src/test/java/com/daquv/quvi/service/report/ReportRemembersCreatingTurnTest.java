package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서를 저장하면 그 문서를 만든 턴(직전 generate/refine 의 workflow)이 자기가
 *          만든 보고서를 기억한다. 운영자 화면이 그 턴 상세에서 사용자가 받은 보고서로 건너가는 길이고,
 *          이 기록이 비면 길이 조용히 사라진다(오류가 아니라 "카드가 안 뜬다" 로만 나타난다). 기억하는
 *          쪽은 턴이지 보고서 행이 아니다 — 호출 식별자는 data 의 속성이 되지 않는다.
 *
 *          반대쪽도 같이 잠근다 — 턴 없이 만들어진 보고서(가져오기·복사)는 빈 칸으로 남고,
 *          저장하는 사람 자신의 보고서 턴이 아닌 값은 실어 와도 적히지 않는다. 지어낸 손잡이는
 *          운영자를 엉뚱한 턴으로 보내고, 남의 발화 상세에 남이 고른 제목의 카드를 세운다.
 *
 * Rule: CR-I13
 */
@ExtendWith(MockitoExtension.class)
class ReportRemembersCreatingTurnTest {

    private static final String USER = "user-1";
    private static final String CREATING_TURN = "wf-generate-1";

    @Mock private ReportRepository reportRepository;
    @Mock private SettingService settingService;
    @Mock private TextStoreService textStoreService;
    @Mock private ObjectMapper objectMapper;
    @Mock private WorkflowRepository workflowRepository;
    @Mock private ReportDocumentRecorder documentRecorder;
    @Mock private ReportVersionService versionService;

    @InjectMocks private ReportCrudService crudService;

    @Test
    @DisplayName("저장된 보고서에 그 문서를 만든 턴이 적힌다")
    void savedReportRecordsTheTurnThatMadeIt() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("분기 매출");
        request.setWorkflowId(CREATING_TURN);
        when(settingService.requireUniverseIdOf(USER)).thenReturn(7L);
        when(workflowRepository.findByWorkflowId(CREATING_TURN))
                .thenReturn(Optional.of(turn(CREATING_TURN, USER, WorkflowType.REPORT)));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        Report saved = crudService.save(request, USER);

        verify(documentRecorder).recordMade(eq(CREATING_TURN), any());
    }

    @Test
    @DisplayName("턴을 안 실어 온 저장(가져오기·복사 등)은 빈 칸으로 남는다 — 없는 손잡이를 지어내지 않는다")
    void savesWithoutATurnLeaveTheHandleEmpty() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("분기 매출");
        when(settingService.requireUniverseIdOf(USER)).thenReturn(7L);
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        crudService.save(request, USER);

        verify(documentRecorder, never()).recordMade(notNull(), any());
    }

    @Test
    @DisplayName("남의 턴을 실어 오면 그 턴은 적히지 않는다 — 저장 자체는 막지 않는다")
    void aTurnBelongingToSomeoneElseIsNotRecorded() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("분기 매출");
        request.setWorkflowId(CREATING_TURN);
        when(settingService.requireUniverseIdOf(USER)).thenReturn(7L);
        when(workflowRepository.findByWorkflowId(CREATING_TURN))
                .thenReturn(Optional.of(turn(CREATING_TURN, "user-2", WorkflowType.REPORT)));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        Report saved = crudService.save(request, USER);

        assertThat(saved.getTitle()).isEqualTo("분기 매출"); // 보고서는 그대로 저장된다
        verify(documentRecorder, never()).recordMade(notNull(), any());
    }

    @Test
    @DisplayName("실재하지 않는 턴, 보고서가 아닌 턴도 적히지 않는다")
    void unknownOrNonReportTurnsAreNotRecorded() {
        when(settingService.requireUniverseIdOf(USER)).thenReturn(7L);
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        ReportSaveRequest unknown = new ReportSaveRequest();
        unknown.setWorkflowId("wf-nonexistent");
        when(workflowRepository.findByWorkflowId("wf-nonexistent")).thenReturn(Optional.empty());
        crudService.save(unknown, USER);

        ReportSaveRequest chatTurn = new ReportSaveRequest();
        chatTurn.setWorkflowId("wf-nl2sql-1");
        when(workflowRepository.findByWorkflowId("wf-nl2sql-1"))
                .thenReturn(Optional.of(turn("wf-nl2sql-1", USER, WorkflowType.NL2SQL)));
        crudService.save(chatTurn, USER);

        verify(documentRecorder, never()).recordMade(notNull(), any());
    }

    private static Workflow turn(String workflowId, String userId, String workflowType) {
        return Workflow.builder()
                .workflowId(workflowId)
                .userId(userId)
                .workflowType(workflowType)
                .build();
    }
}
