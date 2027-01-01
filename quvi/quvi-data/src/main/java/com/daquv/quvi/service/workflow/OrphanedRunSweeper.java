package com.daquv.quvi.service.workflow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.instance.InstanceRegistry;
import com.daquv.quvi.service.eval.EvalRunService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 재기동·비정상 종료로 실행이 사라졌는데 {@code active} 인 채 남은 질의와 {@code RUNNING} 인 채 남은 Eval Run 을
 * 기동 때와 주기로 끝낸다.
 *
 * <p>두 길이 있다. (1) 기동 때, {@code quvi.instance-id} 를 운영자가 정한 배포는 이 인스턴스가 owner 인 채 이 process 가
 * 뜨기 전에 시작한 질의를 시간 기준 없이 바로 끝낸다. (2) 그 밖의 질의(owner 가 NULL 인 옛 행, 다른 인스턴스의 행, id 를 안
 * 정한 배포)는 시작이 대기 수명보다 오래됐고 살아 있는 다른 process 가 owner 가 아닌 것이다.
 *
 * <p>Eval Run 도 두 길이다. (1) 은 같고, (2) 는 진행을 적는 곳이 없어 근거가 더 약하다 — 살아 있는
 * 다른 process 가 owner 가 아니며, 마지막 활동(저장된 결과의 turn 시작, 없으면 run 시작)이 케이스 상한의 두 배보다 오래된 것을
 * 죽은 것으로 본다. 살아 있는 run 은 케이스 하나가 상한 안에 끝나 결과를 저장하므로 그 안에 활동이 갱신된다.
 *
 * <p>Eval Run 의 질의는 대기 수명이 지난 되물음 대기도 {@code canceled} 로 끝낸다 — 답이 올 수 없는데 Trace 에 응답 대기로 남지 않게.
 *
 * <p>함정: 대상 type 은 이 레지스트리가 돌리는 진입뿐이다(Orchestrator 의 Trigger turn 은 그렇다). 콘솔 agent·보고서 등 다른
 * 진입의 turn 은 다른 곳이 돌려 이 레지스트리의 "돌고 있다" 기록에 없으므로, 넣으면 살아 있는 긴 turn 이 죽은 것으로 판정된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrphanedRunSweeper {

    private static final long DEFAULT_CASE_HARD_TIMEOUT_MS = 600_000L;

    static final List<String> NL2SQL_TYPES =
            List.of(WorkflowType.NL2SQL, WorkflowType.MCP, WorkflowType.TRIGGER, WorkflowType.EVAL, WorkflowType.BOT_TEST);

    // 되물음에 답하는 길이 Eval 화면뿐인(agent 의 test run 은 그 길도 없는) 진입. 사람의 대기 turn 은 수명이 지나도
    // 여기서 거두지 않는다 — 그 대화의 다음 발화가 재개 때 거두며 "만료" 로 답한다.
    static final List<String> TEST_TYPES = List.of(WorkflowType.EVAL, WorkflowType.BOT_TEST);

    private final WorkflowRepository workflowRepository;
    private final WorkflowService workflowService;
    private final EvalRunRepository evalRunRepository;
    private final EvalRunService evalRunService;
    private final InstanceIdProvider instanceIdProvider;
    private final InstanceRegistry instanceRegistry;

    @Value("${quvi.orphan-sweep.enabled:true}")
    private boolean enabled;

    @Value("${app.workflow.agent-state-expiry-ms:600000}")
    private long waitingStateExpiryMs;

    // 채점 케이스 상한과 같은 key·기본값 — 살아 있는 run 이 결과를 남기는 간격의 상한이다.
    @Value("${quvi.eval.case-hard-timeout-ms:${quvi.test.case-hard-timeout-ms:600000}}")
    private long caseHardTimeoutMs;

    private final AtomicBoolean sweeping = new AtomicBoolean(false);

    // 이 process 가 뜬 시각 — 이보다 먼저 시작한 행은 이전 process 의 것이다. bean 은 요청을 받기 전에 만들어진다.
    private final LocalDateTime bootedAt = LocalDateTime.now();

    // 별도 thread — 정리할 질의가 많아도 ApplicationReadyEvent 의 다른 listener 를 붙들지 않는다.
    @EventListener(ApplicationReadyEvent.class)
    public void sweepAfterBoot() {
        if (!enabled) {
            return;
        }
        Thread worker = new Thread(() -> sweep(true), "orphan-sweep");
        worker.setDaemon(true);
        worker.start();
    }

    @Scheduled(fixedDelayString = "${quvi.orphan-sweep.interval-ms:300000}",
            initialDelayString = "${quvi.orphan-sweep.interval-ms:300000}")
    public void sweepPeriodically() {
        if (enabled) {
            sweep();
        }
    }

    void sweep() {
        sweep(false);
    }

    /** 이미 도는 중이면 건너뛴다. 실패는 다음 점검이 다시 보므로 삼킨다. */
    void sweep(boolean afterBoot) {
        if (!sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            if (afterBoot) {
                retireLeftoversOfPreviousProcess();
            }
            int workflows = retireOrphanWorkflows();
            if (workflows > 0) {
                log.warn("실행이 사라진 active 질의 {}건을 error 로 끝냈습니다", workflows);
            }
            int waits = retireExpiredTestWaits();
            if (waits > 0) {
                log.info("대기 수명이 지난 Eval Run 의 되물음 대기 질의 {}건을 canceled 로 끝냈습니다", waits);
            }
            int runs = failOrphanRuns();
            if (runs > 0) {
                log.warn("실행이 사라진 RUNNING Eval Run {}건을 ERROR 로 마감했습니다", runs);
            }
        } catch (RuntimeException e) {
            log.warn("고아 점검 실패 — 다음 점검이 다시 본다: {}", e.toString());
        } finally {
            sweeping.set(false);
        }
    }

    /**
     * 같은 owner 의 process 는 이 하나뿐이므로, owner 가 나인데 내가 뜨기 전에 시작한 질의·run 을 돌리던 것은 방금 죽은 이전
     * process 다.
     *
     * <p>함정: 이 전제는 {@code quvi.instance-id} 를 운영자가 인스턴스마다 유일하게 정했을 때만 선다. 안 정하면 HOSTNAME 이나
     * 부팅마다 새 UUID 라 같은 값의 살아 있는 다른 process 의 질의를 끝낼 수 있다 — 그때는 시간 기준 점검만 돈다.
     */
    private void retireLeftoversOfPreviousProcess() {
        if (!instanceIdProvider.isExplicit()) {
            log.info("quvi.instance-id 가 정해지지 않아 기동 즉시 정리는 건너뜁니다 — 시간 기준 점검이 거둡니다");
            return;
        }
        String me = instanceIdProvider.get();
        int retired = 0;
        for (String workflowId : workflowRepository.findIdsByOwnerStatusStartedBefore(
                me, instanceIdProvider.bootId(), WorkflowStatus.active, bootedAt, NL2SQL_TYPES)) {
            try {
                if (workflowService.retireOrphan(workflowId)) {
                    retired++;
                }
            } catch (RuntimeException e) {
                log.warn("이전 process 의 질의 정리 실패 - workflowId={}: {}", workflowId, e.toString());
            }
        }
        int runs = 0;
        for (EvalRun run : evalRunRepository.findByOwnerInstanceAndStatus(me, EvalRunStatus.RUNNING)) {
            try {
                // 밖의 agent 가 도는 run 은 어느 process 도 돌리지 않는다 — 재기동이 끊은 것이 없다. 답이 끊기면 아래 나이 판정이 거둔다.
                if (run.getLastAnswerAt() == null
                        && !instanceIdProvider.bootId().equals(run.getOwnerBootId())
                        && run.getStartedAt() != null && run.getStartedAt().isBefore(bootedAt)) {
                    evalRunService.markError(run.getId());
                    runs++;
                }
            } catch (RuntimeException e) {
                log.warn("이전 process 의 Eval Run 정리 실패 - runId={}: {}", run.getId(), e.toString());
            }
        }
        if (retired > 0 || runs > 0) {
            log.warn("이전 process 가 남긴 active 질의 {}건·RUNNING Eval Run {}건을 즉시 끝냈습니다 (instance={})",
                    retired, runs, me);
        }
    }

    private int retireOrphanWorkflows() {
        // 고아 판정은 checkpoint 가 대기 수명보다 오래된 것이므로, 시작이 그보다 늦은 질의는 읽지도 않는다.
        LocalDateTime startedBefore =
                LocalDateTime.now().minus(Duration.ofMillis(waitingStateExpiryMs));
        int retired = 0;
        for (String workflowId : workflowRepository.findIdsByStatusStartedBefore(
                WorkflowStatus.active, startedBefore, NL2SQL_TYPES)) {
            try {
                var workflow = workflowRepository.findByWorkflowId(workflowId).orElse(null);
                if (workflow != null && !ownedByAnotherLiveProcess(workflow.getOwnerInstance(), workflow.getOwnerBootId())
                        && workflowService.retireOrphan(workflowId)) {
                    retired++;
                }
            } catch (RuntimeException e) {
                log.warn("고아 질의 정리 실패 - workflowId={}: {}", workflowId, e.toString());
            }
        }
        return retired;
    }

    // Eval Run 은 마감 때 답 없는 되물음을 Fail 로 확정하지만 그 turn 은 대기로 남긴다 — 수명 안에 온 답이 그 행을 고친다.
    // 수명이 지나면 답이 올 수 없는데, 그 turn 에 다시 올 사람은 없어 재개 때 거두는 길이 오지 않는다.
    private int retireExpiredTestWaits() {
        LocalDateTime startedBefore =
                LocalDateTime.now().minus(Duration.ofMillis(waitingStateExpiryMs));
        int retired = 0;
        for (String workflowId : workflowRepository.findIdsByStatusStartedBeforeOfTypes(
                WorkflowStatus.waiting, startedBefore, TEST_TYPES)) {
            try {
                if (workflowService.retireWaiting(workflowId)) {
                    retired++;
                }
            } catch (RuntimeException e) {
                log.warn("대기 수명이 지난 Eval Run 질의 정리 실패 - workflowId={}: {}", workflowId, e.toString());
            }
        }
        return retired;
    }

    private int failOrphanRuns() {
        // 0 이하는 기본값으로 읽는다 — 0 으로 재면 도는 run 이 전부 죽은 것으로 보인다.
        long limitMs = caseHardTimeoutMs > 0 ? caseHardTimeoutMs : DEFAULT_CASE_HARD_TIMEOUT_MS;
        LocalDateTime idleBefore = LocalDateTime.now().minus(Duration.ofMillis(2 * limitMs));
        int failed = 0;
        for (EvalRun run : evalRunRepository.findByStatus(EvalRunStatus.RUNNING)) {
            try {
                if (ownedByAnotherLiveProcess(run)) {
                    continue;
                }
                // 나이와 "아직 RUNNING" 은 마감 문장 안에서 본다 — 읽은 목록으로 정하면 그 사이 owner 가 저장한 결과나
                // 커밋한 마감을 ERROR 로 덮는다. 정상 마감과 같이 pending 의 FAIL 확정과 집계 재계산이 함께 돈다.
                if (evalRunService.markErrorIfIdle(run.getId(), idleBefore)) {
                    failed++;
                }
            } catch (RuntimeException e) {
                log.warn("고아 Eval Run 정리 실패 - runId={}: {}", run.getId(), e.toString());
            }
        }
        return failed;
    }

    // 도는 run 은 케이스 하나가 상한보다 오래 결과 없이 머물 수 있다(전역 채점 자리 대기) — 나이로만 보면 다른 인스턴스의
    // 살아 있는 run 을 끝낸다. 그 run 의 고아 판정은 owner process 자신의 몫이다. owner 를 적지 않은 옛 행과 이 process 의
    // 행은 false — 나이로 판정한다.
    private boolean ownedByAnotherLiveProcess(EvalRun run) {
        return ownedByAnotherLiveProcess(run.getOwnerInstance(), run.getOwnerBootId());
    }

    private boolean ownedByAnotherLiveProcess(String owner, String boot) {
        if (owner == null || boot == null) {
            return false;
        }
        if (owner.equals(instanceIdProvider.get()) && boot.equals(instanceIdProvider.bootId())) {
            return false;
        }
        return instanceRegistry.isLive(owner, boot);
    }
}
