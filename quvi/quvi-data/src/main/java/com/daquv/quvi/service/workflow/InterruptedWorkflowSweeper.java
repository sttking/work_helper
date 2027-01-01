package com.daquv.quvi.service.workflow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.instance.InstanceRegistry;

import lombok.extern.slf4j.Slf4j;

/**
 * 어느 인스턴스도 가져가지 않은 제출({@code pending})과, 실행이 죽은 채 {@code active} 로 남은 workflow 를 종류별
 * {@link WorkflowResumer} 에 넘겨 이어 돌게 한다. resumer 를 둔 종류만 다룬다 — 나머지는 이 sweeper 가 건드리지 않는다.
 *
 * <p>죽었다는 판정은 {@link OrphanedRunSweeper} 와 같은 기준이다. (1) 기동 때 {@code quvi.instance-id} 를 운영자가 정한 배포는
 * owner 가 이 인스턴스인 채 이 process 가 뜨기 전에 시작한 것을 바로 죽은 것으로 보고, (2) 그 밖에는 이 인스턴스가 돌리지
 * 않고, 살아 있는 다른 process 가 owner 가 아니며, 마지막 node 저장(없으면 시작)이 대기 수명보다 오래됐을 때다.
 *
 * <p>함정: 이어 가기를 끄면({@code quvi.workflow-resume.enabled=false}) 가져가기만 멈춘다. 제출({@code pending})은 끄고
 * 켜는 것과 무관하게 가져간다.
 */
@Slf4j
@Component
public class InterruptedWorkflowSweeper {

    private final WorkflowRepository workflowRepository;
    private final WorkflowService workflowService;
    private final NodeService nodeService;
    private final InstanceIdProvider instanceIdProvider;
    private final InstanceRegistry instanceRegistry;
    private final Map<String, WorkflowResumer> resumers;

    @Value("${quvi.workflow-resume.enabled:true}")
    private boolean enabled;

    // 마지막 node 저장이 이보다 오래된 active workflow 는 죽은 것으로 본다.
    @Value("${app.workflow.agent-state-expiry-ms:600000}")
    private long waitingStateExpiryMs;

    // 멈춘 지 이만큼 지난 workflow 는 이어 가지 않는다 — 배포 직후 오래 묵은 것을 한꺼번에 되살려 LLM 호출이 몰리지 않게.
    @Value("${quvi.workflow-resume.max-age-ms:7200000}")
    private long maxAgeMs;

    @Value("${quvi.workflow-resume.max-attempts:2}")
    private int maxAttempts;

    private final AtomicBoolean sweeping = new AtomicBoolean(false);

    // 이 process 가 뜬 시각 — 이보다 먼저 시작한 행은 이전 process 의 것이다. bean 은 요청을 받기 전에 만들어진다.
    private final LocalDateTime bootedAt = LocalDateTime.now();

    public InterruptedWorkflowSweeper(WorkflowRepository workflowRepository, WorkflowService workflowService,
                                      NodeService nodeService,
                                      InstanceIdProvider instanceIdProvider, InstanceRegistry instanceRegistry,
                                      List<WorkflowResumer> resumers) {
        this.workflowRepository = workflowRepository;
        this.workflowService = workflowService;
        this.nodeService = nodeService;
        this.instanceIdProvider = instanceIdProvider;
        this.instanceRegistry = instanceRegistry;
        this.resumers = resumers.stream().collect(Collectors.toMap(WorkflowResumer::workflowType, Function.identity()));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void sweepAfterBoot() {
        Thread worker = new Thread(() -> sweep(true), "workflow-resume-sweep");
        worker.setDaemon(true);
        worker.start();
    }

    @Scheduled(fixedDelayString = "${quvi.workflow-resume.interval-ms:30000}",
            initialDelayString = "${quvi.workflow-resume.interval-ms:30000}")
    public void sweepPeriodically() {
        sweep(false);
    }

    /** 이미 도는 중이면 건너뛴다. 실패는 다음 점검이 다시 보므로 삼킨다. */
    void sweep(boolean afterBoot) {
        if (resumers.isEmpty() || !sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            for (WorkflowResumer resumer : resumers.values()) {
                takePending(resumer);
                if (enabled) {
                    takeInterrupted(resumer, afterBoot);
                }
            }
        } catch (RuntimeException e) {
            log.warn("[resume] 점검 실패 — 다음 점검이 다시 본다: {}", e.toString());
        } finally {
            sweeping.set(false);
        }
    }

    private void takePending(WorkflowResumer resumer) {
        for (Workflow w : workflowRepository.findByWorkflowStatusAndWorkflowTypeIn(
                WorkflowStatus.pending, List.of(resumer.workflowType()))) {
            String id = w.getWorkflowId();
            if (resumer.runsHere(id)) {
                continue;
            }
            resumer.resume(id, () -> {
                if (!workflowService.claimPending(id)) {
                    return false;
                }
                log.info("[resume] 제출된 workflow 를 가져갔다 - workflowId={}", id);
                return true;
            });
        }
    }

    private void takeInterrupted(WorkflowResumer resumer, boolean afterBoot) {
        LocalDateTime now = LocalDateTime.now();
        for (Workflow w : workflowRepository.findByWorkflowStatusAndWorkflowTypeIn(
                WorkflowStatus.active, List.of(resumer.workflowType()))) {
            String id = w.getWorkflowId();
            try {
                if (resumer.runsHere(id)) {
                    continue;
                }
                LocalDateTime lastSaved = lastSaved(w);
                if (!isDead(w, lastSaved, now, afterBoot)) {
                    continue;
                }
                String reason = refusal(id, lastSaved, now);
                if (reason != null) {
                    if (workflowService.retireOrphan(id)) {
                        log.warn("[resume] 이어 가지 않고 끝낸다 - workflowId={}: {}", id, reason);
                        resumer.giveUp(id, reason);
                    }
                    continue;
                }
                String owner = w.getOwnerInstance();
                String ownerBoot = w.getOwnerBootId();
                resumer.resume(id, () -> takeOver(id, owner, ownerBoot, afterBoot));
            } catch (RuntimeException e) {
                log.warn("[resume] 중단된 workflow 처리 실패 - workflowId={}: {}", id, e.toString());
            }
        }
    }

    // 줄에서 기다리는 사이 owner 가 node 를 저장했으면 죽은 게 아니었다 — 점검 때의 판정을 다시 본 뒤에 가져간다.
    private boolean takeOver(String id, String owner, String ownerBoot, boolean afterBoot) {
        Workflow w = workflowRepository.findByWorkflowId(id).orElse(null);
        if (w == null || w.getWorkflowStatus() != WorkflowStatus.active
                || !Objects.equals(owner, w.getOwnerInstance())
                || !Objects.equals(ownerBoot, w.getOwnerBootId())
                || !isDead(w, lastSaved(w), LocalDateTime.now(), afterBoot)
                || !workflowService.takeOver(id, owner, ownerBoot)) {
            return false;
        }
        workflowService.recordResume(id);
        int attempt = workflowService.resumeAttempts(id);
        log.warn("[resume] 중단된 workflow 를 이어 간다 ({}/{}) - workflowId={}", attempt, maxAttempts, id);
        return true;
    }

    private boolean isDead(Workflow w, LocalDateTime lastSaved, LocalDateTime now, boolean afterBoot) {
        if (afterBoot && instanceIdProvider.isExplicit() && instanceIdProvider.get().equals(w.getOwnerInstance())
                && fromEarlierProcess(w)) {
            return true;
        }
        if (ownedByAnotherLiveProcess(w)) {
            return false;
        }
        return lastSaved.isBefore(now.minus(Duration.ofMillis(waitingStateExpiryMs)));
    }

    // 도는 workflow 는 한 단계에 대기 수명을 넘길 수 있다 — 나이로만 보면 다른 인스턴스가 아직 돌리는 것을 가져가 두 번 돌거나
    // 끝낸다. 그 판정은 owner process 자신의 몫이다. owner 를 적지 않은 옛 행과 이 process 의 행은 false — 나이로 판정한다.
    private boolean ownedByAnotherLiveProcess(Workflow w) {
        String owner = w.getOwnerInstance();
        String boot = w.getOwnerBootId();
        if (owner == null || boot == null) {
            return false;
        }
        if (owner.equals(instanceIdProvider.get()) && boot.equals(instanceIdProvider.bootId())) {
            return false;
        }
        return instanceRegistry.isLive(owner, boot);
    }

    // boot id 가 적힌 행은 그것으로 가른다. 옛 행은 이 process 가 뜨기 전에 시작했는지로 본다.
    private boolean fromEarlierProcess(Workflow w) {
        if (w.getOwnerBootId() != null) {
            return !w.getOwnerBootId().equals(instanceIdProvider.bootId());
        }
        return w.getWorkflowStart() != null && w.getWorkflowStart().isBefore(bootedAt);
    }

    /** 이어 가지 않는 까닭 — 이어 가도 되면 null. */
    private String refusal(String workflowId, LocalDateTime lastSaved, LocalDateTime now) {
        if (lastSaved.isBefore(now.minus(Duration.ofMillis(maxAgeMs)))) {
            return "멈춘 지 너무 오래돼 이어 가지 않았습니다";
        }
        if (workflowService.resumeAttempts(workflowId) >= maxAttempts) {
            return "이어 가도 다시 멈춰 " + maxAttempts + "번 뒤에 그만뒀습니다";
        }
        return null;
    }

    private LocalDateTime lastSaved(Workflow w) {
        LocalDateTime saved = nodeService.loadLatestState(w.getWorkflowId())
                .map(NodeService.StateCheckpoint::savedAt)
                .orElse(w.getWorkflowStart());
        LocalDateTime resumed = workflowService.resumedAt(w.getWorkflowId());
        return resumed != null && resumed.isAfter(saved) ? resumed : saved;
    }
}
