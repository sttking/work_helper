package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 되부름 대신 상태 주소를 가진 배포에서 quvi-data 는 참조가 있는 바깥 PENDING 신청마다 결정을 물어 받고(서명·일수 상한은 그
 * 결정이 지나는 같은 줄들이 가린다), 침묵·오류는 아무것도 바꾸지 않는다. 일은 lease 를 쥔 인스턴스 하나만 하고 lease 를 잃으면 멈추며,
 * 서비스가 거절한 답은 매 tick 다시 받지 않지만 받다 실패한 답은 다음 tick 에 다시 받는다. 보내지 못한 신청을 다시
 * 보내는 일이 같은 tick 에서 먼저 돈다.
 *
 * Rule: AP-C3, AP-I6
 */
class ExternalApprovalPollerTest extends ApprovalIntegrationTest {

    /** 신청 번호마다 정해 둔 답을 주고 몇 번 물었는지 세는 바깥 문. */
    private static final class AskedGate implements ExternalApprovalGateway {
        final Map<Long, ExternalDecision> answers = new HashMap<>();
        final AtomicInteger asked = new AtomicInteger();
        final AtomicBoolean polls = new AtomicBoolean(true);
        final AtomicBoolean forwardFails = new AtomicBoolean();

        @Override public boolean available() { return true; }
        @Override public boolean polls() { return polls.get(); }
        @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
            if (forwardFails.get()) {
                throw new ExternalApprovalException("refused");
            }
            return Optional.of("EXT-" + request.getApprovalRequestId());
        }
        @Override public ExternalDecision poll(ApprovalRequest request) {
            asked.incrementAndGet();
            return answers.getOrDefault(request.getApprovalRequestId(), ExternalDecision.none());
        }
    }

    private final SchedulerLockService locks = mock(SchedulerLockService.class);
    private final AskedGate gate = new AskedGate();

    private ExternalApprovalPoller poller() {
        return poller(requestService(ANY_RESULT, gate));
    }

    private ExternalApprovalPoller poller(ApprovalRequestService service) {
        return new ExternalApprovalPoller(service, forwarder(service, gate), gate, locks, new InstanceIdProvider("test-1"), 300);
    }

    private ApprovalRequestView forwarded(String requester) {
        ApprovalRequestService service = requestService(ANY_RESULT, gate);
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);
        forwarder(service, gate).forward(view.id());
        return view;
    }

    private String requesterWithExternalRule(int maxDays) {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, maxDays);
        return person(universeId);
    }

    private ApprovalRequest stored(Long id) {
        return requests.findById(id).orElseThrow();
    }

    private static ExternalDecision approvedBy(String who, Integer days) {
        return new ExternalDecision(ExternalDecision.Outcome.APPROVED, who, days, null);
    }

    private void leaseIsHeld() {
        when(locks.tryAcquire(eq(SchedulerLock.LOCK_APPROVAL_POLL), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(eq(SchedulerLock.LOCK_APPROVAL_POLL), anyString(), anyLong())).thenReturn(true);
    }

    @Test
    void aPolledApprovalIsTakenInUnderTheSameCapAsAnyOtherAndASilentOneChangesNothing() {
        leaseIsHeld();
        String asker = requesterWithExternalRule(3);
        ApprovalRequestView answered = forwarded(asker);
        ApprovalRequestView silent = forwarded(requesterWithExternalRule(7));
        gate.answers.put(answered.id(), approvedBy("ext-boss", 60));

        poller().runTick();

        ApprovalRequest taken = stored(answered.id());
        assertThat(taken.getState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(taken.getDecidedBy()).isEqualTo("ext-boss");
        assertThat(taken.getPermitUntil()).isEqualTo(taken.getDecidedAt().plusDays(3));
        assertThat(permitService().holdsMaskingRelease(asker, WORKFLOW, ITEM)).isTrue();
        assertThat(stored(silent.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void aPolledRejectionEndsTheRequest() {
        leaseIsHeld();
        ApprovalRequestView view = forwarded(requesterWithExternalRule(7));
        gate.answers.put(view.id(), new ExternalDecision(ExternalDecision.Outcome.REJECTED, "ext-boss", null, null));

        poller().runTick();

        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.REJECTED);
    }

    @Test
    void aRequestNeverSentHasNothingToAskAbout() {
        leaseIsHeld();
        gate.forwardFails.set(true);
        ApprovalRequestView notSent = requestService(ANY_RESULT, gate)
                .request(requesterWithExternalRule(7), WORKFLOW, ITEM, "why", 5);
        gate.answers.put(notSent.id(), approvedBy("ext-boss", null));

        poller().runTick();

        assertThat(gate.asked).hasValue(0);
        assertThat(stored(notSent.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void aRequestThatWaitedPastTheLimitIsNotAskedAndNeverApproved() {
        leaseIsHeld();
        ApprovalRequestView old = forwarded(requesterWithExternalRule(7));
        gate.answers.put(old.id(), approvedBy("ext-boss", null));
        clock.advance(Duration.ofDays(15));

        poller().runTick();

        assertThat(gate.asked).hasValue(0);
        assertThat(stored(old.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void aRequestThatCouldNotBeSentIsSentAgainByTheSameTickBeforeItIsAsked() {
        leaseIsHeld();
        gate.forwardFails.set(true);
        ApprovalRequestView view = requestService(ANY_RESULT, gate)
                .request(requesterWithExternalRule(7), WORKFLOW, ITEM, "why", 5);
        ExternalApprovalPoller poller = poller();
        poller.runTick();
        assertThat(stored(view.id()).getExternalRef()).isNull();

        gate.forwardFails.set(false);
        gate.answers.put(view.id(), approvedBy("ext-boss", null));
        clock.advance(Duration.ofMinutes(5));
        poller.runTick();

        assertThat(stored(view.id()).getExternalRef()).isEqualTo("EXT-" + view.id());
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    void withoutAStatusAddressNothingIsAsked() {
        leaseIsHeld();
        ApprovalRequestView view = forwarded(requesterWithExternalRule(7));
        gate.answers.put(view.id(), approvedBy("ext-boss", null));
        gate.polls.set(false);

        poller().runTick();

        assertThat(gate.asked).hasValue(0);
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void anAnswerTheServiceRefusesIsNotTakenAgainOnTheNextTick() {
        leaseIsHeld();
        String asker = requesterWithExternalRule(7);
        ApprovalRequestView view = forwarded(asker);
        gate.answers.put(view.id(), approvedBy(asker, null));
        ExternalApprovalPoller poller = poller();

        poller.runTick();
        poller.runTick();
        poller.runTick();

        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(auditLinesOf(asker).stream().filter(l -> l.getAction().equals("approval.receive")
                && l.getTarget().equals("approval-request:" + view.id()))).hasSize(1);
        // 답이 바뀌면 다시 받는다.
        gate.answers.put(view.id(), approvedBy("ext-boss", null));
        poller.runTick();
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    void anAnswerThatFailedWhileBeingTakenInIsTakenInOnTheNextTick() {
        leaseIsHeld();
        ApprovalRequestView view = forwarded(requesterWithExternalRule(7));
        gate.answers.put(view.id(), approvedBy("ext-boss", null));
        ApprovalRequestService service = spy(requestService(ANY_RESULT, gate));
        doThrow(new QueryTimeoutException("store is busy")).doCallRealMethod()
                .when(service).receiveExternal(eq(view.id()), any());
        ExternalApprovalPoller poller = poller(service);

        poller.runTick();
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.PENDING);

        poller.runTick();
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.APPROVED);
    }

    @Test
    void withoutTheLeaseNothingIsDoneAndAfterLosingItTheTickStops() {
        ApprovalRequestView first = forwarded(requesterWithExternalRule(7));
        ApprovalRequestView second = forwarded(requesterWithExternalRule(7));
        gate.answers.put(first.id(), approvedBy("ext-boss", null));
        gate.answers.put(second.id(), approvedBy("ext-boss", null));
        when(locks.tryAcquire(eq(SchedulerLock.LOCK_APPROVAL_POLL), anyString(), anyLong())).thenReturn(false);

        poller().runTick();
        assertThat(gate.asked).hasValue(0);

        when(locks.tryAcquire(eq(SchedulerLock.LOCK_APPROVAL_POLL), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(eq(SchedulerLock.LOCK_APPROVAL_POLL), anyString(), anyLong())).thenReturn(false);
        poller().runTick();

        assertThat(gate.asked).hasValue(0);
        assertThat(stored(first.id()).getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(stored(second.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }
}
