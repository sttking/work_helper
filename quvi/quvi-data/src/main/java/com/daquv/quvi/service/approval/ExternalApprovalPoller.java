package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 바깥 PENDING 신청의 뒷일 — 보내지 못한 신청을 다시 보내고, 상태 주소가 설정됐으면 신청마다 결정을 물어 받는다.
 *
 * <p>일은 tick 스레드가 아니라 자기 스레드 하나에서 돌고, 인스턴스가 여럿이면 이름 붙은 lease 를 쥔 쪽만 돈다. lease 는 신청 하나를 묻는
 * 시간만 덮고 신청마다 늘린다. 받은 답을 서비스가 거절해도(결정한 사람이 신청자 등) 같은 답을 매 tick 다시 받지 않는다 — 신청은 PENDING
 * 으로 남아 기다림 한도에서 끝난다.
 */
@Slf4j
@Component
@Conditional(ExternalEndpointConfigured.Present.class)
public class ExternalApprovalPoller {

    private final ApprovalRequestService requests;
    private final ExternalApprovalForwarder forwarder;
    private final ExternalApprovalGateway gateway;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final long leaseSeconds;

    /** 서비스가 거절한 답 — 같은 신청에 같은 답이 또 오면 건너뛴다. 재시작하면 비고, 그러면 한 번 더 거절받고 다시 쌓인다. */
    private final Map<Long, ExternalDecision> refused = new ConcurrentHashMap<>();
    private final OwnThreadTick thread = new OwnThreadTick("approval-poll");

    public ExternalApprovalPoller(ApprovalRequestService requests, ExternalApprovalForwarder forwarder,
                                  ExternalApprovalGateway gateway, SchedulerLockService lockService,
                                  InstanceIdProvider instanceIdProvider,
                                  @Value("${quvi.approval.external.pending-poll-lease-seconds:300}") long leaseSeconds) {
        this.requests = requests;
        this.forwarder = forwarder;
        this.gateway = gateway;
        this.lockService = lockService;
        this.instanceIdProvider = instanceIdProvider;
        this.leaseSeconds = leaseSeconds;
    }

    @Scheduled(fixedDelayString = "${quvi.approval.external.poll-interval-ms:60000}",
            initialDelayString = "${quvi.approval.external.poll-interval-ms:60000}")
    public void tick() {
        thread.submit(this::runTick);
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }

    void runTick() {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_APPROVAL_POLL, instance, leaseSeconds)) {
            return;
        }
        try {
            forwarder.retryUnforwarded();
            if (gateway.polls()) {
                pollAnswers(instance);
            }
        } finally {
            lockService.release(SchedulerLock.LOCK_APPROVAL_POLL, instance);
        }
    }

    private void pollAnswers(String instance) {
        List<ApprovalRequest> waiting = requests.externalPending();
        refused.keySet().retainAll(waiting.stream().map(ApprovalRequest::getApprovalRequestId).toList());
        for (ApprovalRequest request : waiting) {
            // 보낸 적 없는 신청에는 물을 참조가 없다 — 다시 보내는 쪽이 먼저 보낸다.
            if (request.getExternalRef() == null) {
                continue;
            }
            if (!lockService.tryRenew(SchedulerLock.LOCK_APPROVAL_POLL, instance, leaseSeconds)) {
                log.info("[approval] lease 를 잃어 이번 tick 을 멈춘다 — 다른 instance 가 이어 돈다");
                return;
            }
            Long id = request.getApprovalRequestId();
            ExternalDecision answer = gateway.poll(request);
            if (answer.outcome() == ExternalDecision.Outcome.NONE || answer.equals(refused.get(id))) {
                continue;
            }
            try {
                requests.receiveExternal(id, answer);
            } catch (ApprovalRefusalException e) {
                refused.put(id, answer);
                log.info("[approval] 바깥 시스템의 답을 받지 않았다: requestId={}, refusal={}", id, e.getRefusal());
            } catch (RuntimeException e) {
                // 거절이 아니라 받다 난 실패(저장소 오류 등)다 — 기억하면 같은 답을 다시 받지 못한 채 신청이 만료된다.
                log.warn("[approval] 바깥 시스템의 답을 받다 실패: requestId={}, error={}", id, e.getClass().getSimpleName());
            }
        }
    }
}
