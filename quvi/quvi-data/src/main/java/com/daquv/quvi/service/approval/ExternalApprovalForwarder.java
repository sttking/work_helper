package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.service.scheduler.LeaseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 바깥 승인 방식의 신청을 바깥으로 보낸다 — 신청이 커밋된 뒤 한 번, 보내지 못한 것은 poller 의 tick 이 간격을 늘리며 다시.
 *
 * <p>invariant: 보내지 못해도 신청은 PENDING 으로 남을 뿐 승인으로 바뀌지 않는다. 시도는 {@link #MAX_ATTEMPTS} 번까지이고 그 뒤는 기다림
 * 한도에서 끝난다. 신청 하나는 한 instance 만 보낸다 — 커밋 뒤의 첫 발송과 다른 instance 의 다시 보내기가 겹치지 않게 lease 를 쥔다. 시도 횟수는 이 JVM 의 메모리에만 있다 — 재시작하면 다시 센다(저장하지 않는 대신 시도가 한도로 묶인다).
 */
@Slf4j
@Component
public class ExternalApprovalForwarder {

    static final int MAX_ATTEMPTS = 6;

    // 바깥 호출 하나의 시간 한도보다 넉넉하다 — 보내다 죽은 instance 의 신청은 이만큼 뒤에 다른 쪽이 다시 보낸다.
    private static final long SENDING_SECONDS = 300;

    /** 신청 하나를 보낼 자리 — 다른 instance 가 보내는 중이면 {@link #take} 가 false. */
    interface Turn {

        boolean take(Long requestId);

        void giveBack(Long requestId);
    }

    private static final Turn ALONE = new Turn() {
        @Override
        public boolean take(Long requestId) {
            return true;
        }

        @Override
        public void giveBack(Long requestId) {
            // 쥔 것이 없다
        }
    };

    private record Attempts(int count, Instant last) {
    }

    private final ApprovalRequestService requests;
    private final ExternalApprovalGateway gateway;
    private final ApprovalAuditTrail audit;
    private final Clock clock;
    private final Duration backoff;
    private final Turn turn;
    private final Map<Long, Attempts> attempts = new ConcurrentHashMap<>();

    @Autowired
    public ExternalApprovalForwarder(ApprovalRequestService requests, ExternalApprovalGateway gateway,
                                     ApprovalAuditTrail audit, LeaseService leases,
                                     @Value("${quvi.approval.external.poll-interval-ms:60000}") long retryBaseMs) {
        this(requests, gateway, audit, Clock.systemUTC(), Duration.ofMillis(Math.max(1L, retryBaseMs)), leased(leases));
    }

    private static Turn leased(LeaseService leases) {
        return new Turn() {
            @Override
            public boolean take(Long requestId) {
                return leases.tryAcquire("approval-forward:" + requestId, leases.self(), SENDING_SECONDS);
            }

            @Override
            public void giveBack(Long requestId) {
                leases.release("approval-forward:" + requestId, leases.self());
            }
        };
    }

    ExternalApprovalForwarder(ApprovalRequestService requests, ExternalApprovalGateway gateway, ApprovalAuditTrail audit,
                              Clock clock, Duration backoff) {
        this(requests, gateway, audit, clock, backoff, ALONE);
    }

    ExternalApprovalForwarder(ApprovalRequestService requests, ExternalApprovalGateway gateway, ApprovalAuditTrail audit,
                              Clock clock, Duration backoff, Turn turn) {
        this.turn = turn;
        this.requests = requests;
        this.gateway = gateway;
        this.audit = audit;
        this.clock = clock;
        this.backoff = backoff;
    }

    // 트랜잭션 밖에서 불린 신청(드문 경로)도 보낸다 — 버리면 그 신청은 다시 보내질 때까지 바깥이 모른다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onRequested(ExternalApprovalRequested event) {
        forward(event.requestId());
    }

    /** 한 신청을 보낸다. 보내지 못해도 예외를 던지지 않는다. */
    void forward(Long id) {
        if (!gateway.available() || !turn.take(id)) {
            return;
        }
        try {
            send(id);
        } finally {
            turn.giveBack(id);
        }
    }

    // 자리를 쥔 뒤에 다시 읽는다 — 다른 instance 가 방금 보냈으면 참조가 이미 있어 여기서 끝난다.
    private void send(Long id) {
        Optional<ApprovalRequestService.ForwardSource> source = requests.forwardSource(id);
        if (source.isEmpty()) {
            attempts.remove(id);
            return;
        }
        ApprovalRequest request = source.get().request();
        String target = ApprovalAuditTrail.requestTarget(id);
        int attempt = attempts.merge(id, new Attempts(1, clock.instant()),
                (old, fresh) -> new Attempts(old.count() + 1, fresh.last())).count();
        try {
            Optional<String> ref = gateway.forward(request, source.get().reason(), source.get().requesterNm());
            // 바깥이 참조를 주지 않으면 신청 번호가 참조다 — 보냈다는 사실이 남아야 다시 보내지 않는다.
            requests.markForwarded(id, ref.filter(r -> !r.isBlank()).orElse(String.valueOf(id)));
            attempts.remove(id);
            audit.done(request.getRequesterUserId(), ApprovalAuditTrail.FORWARD, target, "forwarded=true");
        } catch (ExternalApprovalException e) {
            failed(request, target, attempt, e.getCategory());
        } catch (RuntimeException e) {
            // 분류하지 못한 오류 — 예외 문구에 주소가 있을 수 있어 종류만 남긴다.
            failed(request, target, attempt, "error");
        }
    }

    private void failed(ApprovalRequest request, String target, int attempt, String category) {
        log.warn("[approval] 바깥 승인으로 보내지 못함: requestId={}, attempt={}, reason={}",
                request.getApprovalRequestId(), attempt, category);
        audit.failed(request.getRequesterUserId(), ApprovalAuditTrail.FORWARD, target, category, "attempt=" + attempt);
    }

    /** 아직 보내지 못한 PENDING 신청을 다시 보낸다 — 시도 한도 안이고 지난 시도로부터 간격이 지난 것만. */
    void retryUnforwarded() {
        if (!gateway.available()) {
            return;
        }
        List<ApprovalRequest> waiting = requests.externalPending();
        attempts.keySet().retainAll(waiting.stream().map(ApprovalRequest::getApprovalRequestId).toList());
        Instant now = clock.instant();
        for (ApprovalRequest request : waiting) {
            if (request.getExternalRef() != null) {
                continue;
            }
            Attempts done = attempts.get(request.getApprovalRequestId());
            if (done != null && (done.count() >= MAX_ATTEMPTS || now.isBefore(done.last().plus(delayAfter(done.count()))))) {
                continue;
            }
            forward(request.getApprovalRequestId());
        }
    }

    // 1회 뒤 한 간격, 그 뒤로 두 배씩 — 바깥 시스템이 잠깐 내려간 동안 매 tick 두드리지 않는다.
    private Duration delayAfter(int count) {
        return backoff.multipliedBy(1L << Math.min(count - 1, 10));
    }
}
