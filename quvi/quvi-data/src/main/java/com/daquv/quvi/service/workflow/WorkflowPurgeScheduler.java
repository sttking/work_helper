package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.BotWorkflowFilter;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.scheduler.SliceSweepCycle;
import com.daquv.quvi.service.scheduler.SliceSweepCycle.Stop;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 만료된 agent 쪽 Workflow 를 DB 에서 지운다 — 메모리의 turn 상태만 걷는 {@link TurnMemoryEvictionScheduler} 와 다르다.
 * agent 쪽 {@code workflow_type}({@link BotWorkflowFilter}) 인 Workflow 와 연관된
 * quvi_generation / quvi_node / quvi_workflow 레코드와 그 turn 의 NL2SQL 결과 저장소를 주기적으로 삭제한다.
 *
 * 두 단계로 동작한다.
 *  - terminal: completed/error/canceled Workflow 는 expire-time-hours 이후 삭제
 *  - zombie:   active/waiting Workflow 는 zombie-expire-time-hours 이후 삭제 (crash 등으로 status update 못한 케이스)
 *
 * <p>한 주기는 lease 를 잡은 인스턴스 하나만 돌고, 시간 상한 안에서 turn 하나씩 자기 transaction 으로 지운다.
 * 남은 turn 은 다음 주기가 이어서 거둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowPurgeScheduler {

    private static final List<WorkflowStatus> TERMINAL_STATUSES =
            List.of(WorkflowStatus.completed, WorkflowStatus.error, WorkflowStatus.canceled);
    private static final List<WorkflowStatus> ZOMBIE_STATUSES =
            List.of(WorkflowStatus.active, WorkflowStatus.waiting);

    private static final int PAGE = 200;

    // 시간 상한과 조각 하나를 넉넉히 덮는다. 점유 인스턴스가 죽어도 이 시간 뒤 다른 인스턴스가 인계한다.
    private static final long LEASE_SECONDS = 120;

    private final WorkflowRepository workflowRepository;
    private final WorkflowDataEraser eraser;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final PlatformTransactionManager transactionManager;

    @Value("${quvi.workflow-data.expire-time-hours:168}")
    private int expireTimeHours;

    @Value("${quvi.workflow-data.zombie-expire-time-hours:720}")
    private int zombieExpireTimeHours;

    // 상수가 아닌 것은 test 가 낮추기 때문이다.
    private long slowSliceNanos = SliceSweepCycle.SLOW_SLICE.toNanos();

    @Scheduled(fixedRateString = "${quvi.workflow-data.cleanup-interval-ms:600000}")
    public void cleanupExpiredWorkflowData() {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP, instance, LEASE_SECONDS)) {
            return; // 다른 instance 가 이번 주기를 돌고 있다.
        }
        try {
            SliceSweepCycle cycle = new SliceSweepCycle(slowSliceNanos);
            Stop stop = cleanupBatch(LocalDateTime.now().minusHours(expireTimeHours), TERMINAL_STATUSES,
                    "terminal", expireTimeHours, cycle);
            if (stop == Stop.DONE) {
                cleanupBatch(LocalDateTime.now().minusHours(zombieExpireTimeHours), ZOMBIE_STATUSES,
                        "zombie", zombieExpireTimeHours, cycle);
            }
        } catch (Exception e) {
            log.error("Workflow 데이터 정리 중 오류 발생", e);
        } finally {
            lockService.release(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP, instance);
        }
    }

    private Stop cleanupBatch(LocalDateTime expiryDate, List<WorkflowStatus> statuses, String label, int hours,
                              SliceSweepCycle cycle) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int reaped = 0;
        Stop stop = Stop.DONE;
        List<String> page;
        do {
            page = workflowRepository.findIdsByBotWorkflowStartBeforeAndStatusIn(
                    expiryDate, statuses, PageRequest.of(0, PAGE));
            int reapedInPage = 0;
            for (String workflowId : page) {
                try {
                    stop = cycle.empty(() -> eraser.emptyResultSlice(workflowId));
                    if (stop != Stop.DONE) {
                        break;
                    }
                    tx.executeWithoutResult(status -> eraser.deleteWorkflow(workflowId));
                    reapedInPage++;
                } catch (Exception e) {
                    log.warn("[workflow-data] 정리 실패(다음 주기 재시도) - workflowId={}: {}", workflowId, e.getMessage());
                }
            }
            reaped += reapedInPage;
            // 한 건도 못 지운 쪽은 다음 쪽도 같은 목록이다 — 맴돌지 않고 다음 주기로 넘긴다.
            if (stop != Stop.DONE || reapedInPage == 0) {
                break;
            }
        } while (page.size() == PAGE);

        if (reaped > 0 || stop != Stop.DONE) {
            log.info("만료된 agent 데이터 정리 ({}) - workflow {}건 삭제 (기준: {}시간){}", label, reaped, hours,
                    stop.logSuffix());
        }
        return stop;
    }
}
