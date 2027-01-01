package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — instance 가 둘이어도 신청 하나는 바깥으로 한 번만 나간다. 신청을 받은 쪽이 보내는 동안 다른 쪽의 다시 보내기가 같은
 * 신청을 집으면 바깥 결재함에 같은 신청이 둘 생긴다.
 */
class OneInstanceSendsAnApprovalTest {

    @Test
    void theOtherInstanceDoesNotSendWhileOneIsSending() {
        ApprovalRequest request = ApprovalRequest.builder().approvalRequestId(41L).source(ApprovalSource.EXTERNAL)
                .requesterUserId("user1").state(ApprovalState.PENDING).createdAt(LocalDateTime.of(2026, 3, 2, 9, 0)).build();
        ApprovalRequestService requests = mock(ApprovalRequestService.class);
        when(requests.forwardSource(41L)).thenReturn(Optional.of(new ApprovalRequestService.ForwardSource(request, "why", "User One")));
        when(requests.externalPending()).thenReturn(List.of(request));
        Set<Long> held = ConcurrentHashMap.newKeySet();
        ExternalApprovalForwarder.Turn shared = new ExternalApprovalForwarder.Turn() {
            @Override public boolean take(Long id) { return held.add(id); }
            @Override public void giveBack(Long id) { held.remove(id); }
        };
        AtomicInteger sent = new AtomicInteger();
        ExternalApprovalForwarder[] other = new ExternalApprovalForwarder[1];
        ExternalApprovalGateway gateway = new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest r, String reason, String requesterNm) {
                if (sent.incrementAndGet() == 1) {
                    other[0].retryUnforwarded();
                }
                return Optional.of("ref-1");
            }
            @Override public ExternalDecision poll(ApprovalRequest r) { return ExternalDecision.none(); }
        };
        ApprovalAuditTrail audit = new ApprovalAuditTrail(mock(AuditLogService.class));
        other[0] = new ExternalApprovalForwarder(requests, gateway, audit, Clock.systemUTC(), Duration.ofMinutes(1), shared);

        new ExternalApprovalForwarder(requests, gateway, audit, Clock.systemUTC(), Duration.ofMinutes(1), shared).forward(41L);

        assertThat(sent).hasValue(1);
        assertThat(held).isEmpty();
    }
}
