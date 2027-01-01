package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.instance.InstanceRegistry;

/**
 * Purpose: invariant — 제출된 workflow 는 켜고 끄는 것과 무관하게 가져가 돌리고, 죽은 owner 의 active workflow 는 한 번 가져가
 * 이어 돌며(이 인스턴스가 돌리는 것·살아 있는 다른 process 가 owner 인 것·최근까지 저장한 것은 건드리지 않는다), 너무 오래 멈췄거나 이어 가도 다시 멈춘 것은 이어
 * 가지 않고 사유와 함께 끝낸다. 가져가기(선점·인수)는 점검 때가 아니라 그 workflow 가 실제로 돌기 시작할 때 한다 — 줄에서
 * 기다린 시간이 시작 뒤로 쌓여 다른 인스턴스가 죽은 것으로 읽고 두 번 돌지 않게.
 *

 */
class InterruptedWorkflowSweeperTest {

    private static final String ID = "wf-1";
    private static final long LIFETIME_MS = 600_000L;

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowService workflowService = mock(WorkflowService.class);
    private final NodeService nodeService = mock(NodeService.class);
    private final WorkflowResumer resumer = mock(WorkflowResumer.class);
    private final InstanceRegistry instanceRegistry = mock(InstanceRegistry.class);

    @BeforeEach
    void setUp() {
        when(resumer.workflowType()).thenReturn(WorkflowType.SURVEY_ANSWER);
        when(nodeService.loadLatestState(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void 죽은_owner_의_active_workflow_는_한_번_가져가_이어_돈다() {
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.takeOver(ID, "quvi-dead", null)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        assertThat(startRun(ID)).isTrue();
        verify(workflowService).recordResume(ID);
    }

    @Test
    void 이_인스턴스가_돌리는_workflow_는_오래돼_보여도_건드리지_않는다() {
        active("quvi-a", LocalDateTime.now().minusHours(1));
        when(resumer.runsHere(ID)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(workflowService, never()).takeOver(anyString(), any(), any());
        verify(resumer, never()).resume(anyString(), any());
    }

    @Test
    void 최근까지_node_를_저장한_workflow_는_살아_있는_것으로_둔다() {
        active("quvi-b", LocalDateTime.now().minusHours(1));
        when(nodeService.loadLatestState(ID)).thenReturn(Optional.of(
                new NodeService.StateCheckpoint(Map.of(), LocalDateTime.now().minusSeconds(30))));

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(workflowService, never()).takeOver(anyString(), any(), any());
    }

    @Test
    void 살아_있는_다른_process_가_owner_면_오래_저장하지_않았어도_가져가지도_끝내지도_않는다() {
        active("quvi-b", "boot-b", LocalDateTime.now().minusHours(5));
        when(instanceRegistry.isLive("quvi-b", "boot-b")).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(resumer, never()).resume(anyString(), any());
        verify(resumer, never()).giveUp(anyString(), any());
        verify(workflowService, never()).retireOrphan(anyString());
    }

    @Test
    void owner_process_가_사라졌으면_대기_수명_뒤에_가져가_이어_돈다() {
        active("quvi-b", "boot-b", LocalDateTime.now().minusMinutes(30));
        when(instanceRegistry.isLive("quvi-b", "boot-b")).thenReturn(false);
        when(workflowService.takeOver(ID, "quvi-b", "boot-b")).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        assertThat(startRun(ID)).isTrue();
    }

    @Test
    void 인스턴스_id_를_정한_배포는_기동_때_내가_뜨기_전에_시작한_것을_바로_이어_돈다() {
        active("quvi-a", LocalDateTime.now().minusSeconds(20));
        when(workflowService.takeOver(ID, "quvi-a", null)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(true);

        assertThat(startRun(ID)).isTrue();
    }

    @Test
    void 기동_때의_바로_이어_돌기는_주기_점검에서는_쓰지_않는다() {
        active("quvi-a", LocalDateTime.now().minusSeconds(20));

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(resumer, never()).resume(anyString(), any());
    }

    @Test
    void 너무_오래_멈춘_workflow_는_이어_가지_않고_사유와_함께_끝낸다() {
        active("quvi-dead", LocalDateTime.now().minusHours(5));
        when(workflowService.retireOrphan(ID)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(resumer, never()).resume(anyString(), any());
        verify(resumer).giveUp(eq(ID), any());
    }

    @Test
    void 이어_가도_다시_멈춘_workflow_는_상한_뒤에_사유와_함께_끝낸다() {
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.resumeAttempts(ID)).thenReturn(2);
        when(workflowService.retireOrphan(ID)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(workflowService, never()).takeOver(anyString(), any(), any());
        verify(resumer, never()).resume(anyString(), any());
        verify(resumer).giveUp(eq(ID), any());
    }

    @Test
    void 가져가기에_진_점검은_이어_돌지_않는다() {
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.takeOver(ID, "quvi-dead", null)).thenReturn(false);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        assertThat(startRun(ID)).isFalse();
        verify(workflowService, never()).recordResume(anyString());
    }

    @Test
    void 이어_가기를_꺼도_제출된_workflow_는_가져가_돌고_죽은_것은_가져가지_않는다() {
        pending();
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.claimPending("pending-1")).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), false).sweep(false);

        assertThat(startRun("pending-1")).isTrue();
        verify(workflowService, never()).takeOver(anyString(), any(), any());
    }

    @Test
    void 다른_점검이_먼저_가져간_제출은_돌리지_않는다() {
        pending();
        when(workflowService.claimPending("pending-1")).thenReturn(false);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        assertThat(startRun("pending-1")).isFalse();
    }

    @Test
    void 제출의_선점과_죽은_owner_의_인수는_줄에서_실제로_돌기_시작할_때_한다() {
        pending();
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.claimPending("pending-1")).thenReturn(true);
        when(workflowService.takeOver(ID, "quvi-dead", null)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);

        verify(workflowService, never()).claimPending(anyString());
        verify(workflowService, never()).takeOver(anyString(), any(), any());
        verify(workflowService, never()).recordResume(anyString());

        assertThat(startRun("pending-1")).isTrue();
        assertThat(startRun(ID)).isTrue();
        verify(workflowService).claimPending("pending-1");
        verify(workflowService).takeOver(ID, "quvi-dead", null);
        verify(workflowService).recordResume(ID);
    }

    @Test
    void 줄에서_기다리는_사이_owner_가_node_를_저장했으면_가져가지_않는다() {
        active("quvi-b", LocalDateTime.now().minusMinutes(30));
        when(workflowService.takeOver(ID, "quvi-b", null)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);
        when(nodeService.loadLatestState(ID)).thenReturn(Optional.of(
                new NodeService.StateCheckpoint(Map.of(), LocalDateTime.now())));

        assertThat(startRun(ID)).isFalse();
        verify(workflowService, never()).takeOver(anyString(), any(), any());
    }

    @Test
    void 줄에서_기다리는_사이_다른_인스턴스가_가져갔으면_가져가지_않는다() {
        active("quvi-dead", LocalDateTime.now().minusMinutes(30));
        when(workflowService.takeOver(ID, "quvi-dead", null)).thenReturn(true);

        sweeper(new InstanceIdProvider("quvi-a"), true).sweep(false);
        when(workflowRepository.findByWorkflowId(ID)).thenReturn(Optional.of(Workflow.builder().workflowId(ID)
                .workflowType(WorkflowType.SURVEY_ANSWER).workflowStatus(WorkflowStatus.active)
                .ownerInstance("quvi-b").workflowStart(LocalDateTime.now().minusMinutes(30)).build()));

        assertThat(startRun(ID)).isFalse();
        verify(workflowService, never()).takeOver(anyString(), any(), any());
    }

    // resume 에 넘긴 take 를, 줄에 선 run 이 실제로 돌기 시작할 때처럼 부른다.
    private boolean startRun(String id) {
        ArgumentCaptor<BooleanSupplier> take = ArgumentCaptor.forClass(BooleanSupplier.class);
        verify(resumer).resume(eq(id), take.capture());
        return take.getValue().getAsBoolean();
    }

    private InterruptedWorkflowSweeper sweeper(InstanceIdProvider instanceId, boolean enabled) {
        InterruptedWorkflowSweeper sweeper = new InterruptedWorkflowSweeper(workflowRepository, workflowService,
                nodeService, instanceId, instanceRegistry, List.of(resumer));
        ReflectionTestUtils.setField(sweeper, "enabled", enabled);
        ReflectionTestUtils.setField(sweeper, "waitingStateExpiryMs", LIFETIME_MS);
        ReflectionTestUtils.setField(sweeper, "maxAgeMs", 7_200_000L);
        ReflectionTestUtils.setField(sweeper, "maxAttempts", 2);
        return sweeper;
    }

    private void active(String owner, LocalDateTime start) {
        active(owner, null, start);
    }

    private void active(String owner, String ownerBoot, LocalDateTime start) {
        Workflow w = Workflow.builder().workflowId(ID).workflowType(WorkflowType.SURVEY_ANSWER)
                .workflowStatus(WorkflowStatus.active).ownerInstance(owner).ownerBootId(ownerBoot)
                .workflowStart(start).build();
        when(workflowRepository.findByWorkflowStatusAndWorkflowTypeIn(eq(WorkflowStatus.active), any()))
                .thenReturn(List.of(w));
        when(workflowRepository.findByWorkflowId(ID)).thenReturn(Optional.of(w));
    }

    private void pending() {
        when(workflowRepository.findByWorkflowStatusAndWorkflowTypeIn(eq(WorkflowStatus.pending), any()))
                .thenReturn(List.of(Workflow.builder().workflowId("pending-1")
                        .workflowType(WorkflowType.SURVEY_ANSWER).workflowStatus(WorkflowStatus.pending)
                        .workflowStart(LocalDateTime.now()).build()));
    }
}
