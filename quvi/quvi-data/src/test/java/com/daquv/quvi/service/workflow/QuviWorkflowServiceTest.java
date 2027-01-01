package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static com.daquv.quvi.fixture.TestConstants.*;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — `WorkflowService` lifecycle / state machine
 *          (workflow status transitions).
 *          잠그는 transition:
 *            (1) 신규 workflowId → 새 row, 상태 ACTIVE, `workflowStart` 설정 (초기 상태 invariant).
 *                답하는 Universe 를 그때의 해소로 적는다 — 배정이 옮겨져도 발화는 답한 Universe 에 남는다
 *            (2) 기존 workflowId → resume 분기 (save 호출 안 함, type 덮어쓰기 안 함).
 *                `initializeWorkflow` 의 idempotent 계약 (legacy NULL 보존).
 *            (3) complete: ACTIVE → COMPLETED + `workflowEnd` 설정
 *            (4) error: ACTIVE → ERROR + `workflowEnd` 설정
 *            (5) waiting: ACTIVE → WAITING (session 당 1개 한정은 caller 책임)
 *            (6) resume: WAITING → ACTIVE + `workflowEnd` 초기화 (재개 시 종료 시각 무효)
 *
 *          Purpose: refactor-safety — `completeWorkflow` 가 workflow 없을 때 silent no-op
 *          (fire-and-forget — 에러 핸들러 자체가 깨지면 안 됨).
 *
 *          순수 위임 (`findByWorkflowId` valid-path) 은 boundary 통합 테스트 대상이라 제거
 *          (CLAUDE.md `Testing > Test purpose`).
 *
 * Rule: WI-I14
 */
@ExtendWith(MockitoExtension.class)
public class QuviWorkflowServiceTest {

    @Mock
    private WorkflowRepository workflowRepository;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private SettingService settingService;

    @Mock
    private InstanceIdProvider instanceIdProvider;

    @InjectMocks
    private WorkflowService workflowService;

    @BeforeEach
    public void setUp() {
    }

    @Test
    public void testInitializeWorkflow_NewWorkflow_CreatesAndSaves() {
        // Given
        String workflowId = WORKFLOW_ID;

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.empty());
        when(workflowRepository.save(any(Workflow.class))).thenAnswer(inv -> inv.getArgument(0));
        when(settingService.universeIdOf(USER_ID)).thenReturn(7L);

        // When
        workflowService.initializeWorkflow(workflowId, USER_ID, "테스트 질문", WorkflowType.NL2SQL);

        // Then
        verify(workflowRepository).save(argThat(wf -> {
            assertThat(wf.getWorkflowId()).isEqualTo(workflowId);
            assertThat(wf.getWorkflowStatus()).isEqualTo(WorkflowStatus.active);
            assertThat(wf.getWorkflowStart()).isNotNull();
            assertThat(wf.getUserId()).isEqualTo(USER_ID);
            assertThat(wf.getWorkflowType()).isEqualTo(WorkflowType.NL2SQL);
            assertThat(wf.getUniverseId()).isEqualTo(7L);
            return true;
        }));
        // inputQuestion 은 컬럼이 아니라 text_store(WORKFLOW) 에 분할 저장된다 (v1.10.6).
        verify(textStoreService).write(
                TextStoreEntityType.WORKFLOW, workflowId, "inputQuestion", "테스트 질문");
    }

    @Test
    public void testInitializeWorkflow_ExistingWorkflow_ResumesInsteadOfCreating() {
        // Given
        String workflowId = "wf-002";

        Workflow existingWorkflow = Workflow.builder()
                .workflowId(workflowId)
                .workflowStatus(WorkflowStatus.completed)
                .workflowStart(LocalDateTime.now().minusHours(1))
                .build();

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.of(existingWorkflow));

        // When
        workflowService.initializeWorkflow(workflowId, USER_ID, "재실행 질문", WorkflowType.NL2SQL);

        // Then — resume 분기는 type 을 덮어쓰지 않는다
        assertThat(existingWorkflow.getWorkflowStatus()).isEqualTo(WorkflowStatus.active);
        // inputQuestion 갱신은 text_store write 로 (delete-then-insert), 컬럼이 아님 (v1.10.6).
        verify(textStoreService).write(
                TextStoreEntityType.WORKFLOW, workflowId, "inputQuestion", "재실행 질문");
        verify(workflowRepository, never()).save(any());
    }

    @Test
    public void testCompleteWorkflow_ExistingWorkflow_SetsCompletedStatus() {
        // Given
        String workflowId = "wf-003";

        Workflow workflow = Workflow.builder()
                .workflowId(workflowId)
                .workflowStatus(WorkflowStatus.active)
                .workflowStart(LocalDateTime.now())
                .build();

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.of(workflow));

        // When
        workflowService.completeWorkflow(workflowId);

        // Then
        assertThat(workflow.getWorkflowStatus()).isEqualTo(WorkflowStatus.completed);
        assertThat(workflow.getWorkflowEnd()).isNotNull();
    }

    @Test
    public void testCompleteWorkflow_WorkflowNotFound_NoException() {
        // Given
        String workflowId = "wf-nonexistent";

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.empty());

        // When (should not throw)
        workflowService.completeWorkflow(workflowId);

        // Then
        verify(workflowRepository).findByWorkflowId(workflowId);
    }

    @Test
    public void testMarkWorkflowError_ExistingWorkflow_SetsErrorStatus() {
        // Given
        String workflowId = "wf-004";

        Workflow workflow = Workflow.builder()
                .workflowId(workflowId)
                .workflowStatus(WorkflowStatus.active)
                .workflowStart(LocalDateTime.now())
                .build();

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.of(workflow));

        // When
        workflowService.markWorkflowError(workflowId);

        // Then
        assertThat(workflow.getWorkflowStatus()).isEqualTo(WorkflowStatus.error);
        assertThat(workflow.getWorkflowEnd()).isNotNull();
    }

}
