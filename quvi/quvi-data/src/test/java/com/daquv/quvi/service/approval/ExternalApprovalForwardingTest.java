package com.daquv.quvi.service.approval;

import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 바깥 승인 방식의 신청은 그것을 저장한 transaction 이 커밋된 뒤에야 바깥으로 나가고(되돌아간 신청은 바깥에서 살아 있지
 * 않다), 보내지 못해도 신청은 PENDING 으로 남을 뿐 승인으로 바뀌지 않는다. 보내지 못한 신청은 간격을 늘리며 정해진 횟수까지만 다시
 * 보내지고, 그 뒤는 기다림 한도에서 만료로 끝난다. 바깥이 참조를 주지 않아도 보냈다는 사실은 남아 두 번 보내지 않는다.
 *
 * Rule: AP-I6, AP-C1
 */
class ExternalApprovalForwardingTest extends ApprovalIntegrationTest {

    /** 보내는 일을 세고, 시킨 대로 답하거나 던지는 바깥 문. */
    private static final class Gate implements ExternalApprovalGateway {
        final AtomicInteger sent = new AtomicInteger();
        final Supplier<Optional<String>> answer;

        Gate(Supplier<Optional<String>> answer) {
            this.answer = answer;
        }

        @Override public boolean available() { return true; }
        @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
            sent.incrementAndGet();
            return answer.get();
        }
        @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
    }

    private record Setup(ApprovalRequestService service, ExternalApprovalForwarder forwarder, Gate gate, String requester) {
    }

    private Setup setup(Gate gate) {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestService service = requestService(ANY_RESULT, gate);
        return new Setup(service, forwarder(service, gate), gate, person(universeId));
    }

    private ApprovalRequest stored(Long id) {
        return requests.findById(id).orElseThrow();
    }

    private List<AuditLog> forwardLines(Long id) {
        return auditLinesOf(auditActorOf(id)).stream()
                .filter(l -> l.getAction().equals("approval.forward") && l.getTarget().equals("approval-request:" + id)).toList();
    }

    private String auditActorOf(Long id) {
        return stored(id).getRequesterUserId();
    }

    @Test
    void theRequestIsNotSentInsideItsTransactionButAnEventAnnouncesItForAfterTheCommit() {
        Setup s = setup(new Gate(() -> Optional.of("EXT-1")));

        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);

        assertThat(s.gate().sent).hasValue(0);
        assertThat(stored(view.id()).getExternalRef()).isNull();
        assertThat(published).containsExactly(new ExternalApprovalRequested(view.id()));

        s.forwarder().onRequested((ExternalApprovalRequested) published.get(0));

        assertThat(s.gate().sent).hasValue(1);
        assertThat(stored(view.id()).getExternalRef()).isEqualTo("EXT-1");
        assertThat(forwardLines(view.id())).singleElement().satisfies(l -> assertThat(l.isAllowed()).isTrue());
    }

    @Test
    void aRefusedRequestAnnouncesNothingSoNothingIsSent() {
        Long universeId = universe();
        String requester = person(universeId);
        Gate gate = new Gate(() -> Optional.of("EXT-1"));

        assertThatThrownBy(() -> requestService(ANY_RESULT, gate).request(requester, WORKFLOW, ITEM, "why", 3))
                .isInstanceOfSatisfying(ApprovalRefusalException.class,
                        e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.NO_APPROVAL_RULE));

        assertThat(published).isEmpty();
        assertThat(gate.sent).hasValue(0);
    }

    @Test
    void aBuiltInRequestIsNeverAnnounced() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);

        requestService().request(person(universeId), WORKFLOW, ITEM, "why", 3);

        assertThat(published).isEmpty();
    }

    @Test
    void aSendThatFailsLeavesTheRequestPendingAndNamesTheFailureByKindOnly() {
        Setup s = setup(new Gate(() -> {
            throw new ExternalApprovalException("timeout");
        }));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);

        s.forwarder().forward(view.id());

        ApprovalRequest saved = stored(view.id());
        assertThat(saved.getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(saved.getExternalRef()).isNull();
        assertThat(permitService().holdsMaskingRelease(s.requester(), WORKFLOW, ITEM)).isFalse();
        assertThat(forwardLines(view.id())).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getReason()).isEqualTo("timeout");
        });
    }

    @Test
    void anUnclassifiedFailureNeverCarriesItsMessageIntoTheRecord() {
        Setup s = setup(new Gate(() -> {
            throw new IllegalStateException("boom http://10.0.0.7/approve?key=leaky-token whsec_leakysecret");
        }));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);

        s.forwarder().forward(view.id());

        assertThat(forwardLines(view.id())).singleElement().satisfies(l -> {
            assertThat(l.getReason()).isEqualTo("error");
            assertThat(l.toString() + l.getRequestSummary()).doesNotContain("leaky").doesNotContain("10.0.0.7");
        });
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void aFailedSendIsTriedAgainWithGrowingGapsAndOnlyUpToTheLimit() {
        Setup s = setup(new Gate(() -> {
            throw new ExternalApprovalException("refused");
        }));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);
        s.forwarder().forward(view.id());
        List<Integer> sentAfterEachStep = new ArrayList<>();

        s.forwarder().retryUnforwarded();
        sentAfterEachStep.add(s.gate().sent.get());
        clock.advance(Duration.ofMinutes(1));
        s.forwarder().retryUnforwarded();
        sentAfterEachStep.add(s.gate().sent.get());
        s.forwarder().retryUnforwarded();
        sentAfterEachStep.add(s.gate().sent.get());
        clock.advance(Duration.ofMinutes(1));
        s.forwarder().retryUnforwarded();
        sentAfterEachStep.add(s.gate().sent.get());
        clock.advance(Duration.ofMinutes(1));
        s.forwarder().retryUnforwarded();
        sentAfterEachStep.add(s.gate().sent.get());

        // 첫 시도 뒤 곧바로 → 아직 간격 안, 1분 뒤 → 두 번째, 같은 때 또 → 안 보냄, 1분 뒤 → 아직 2분 간격 안, 다시 1분 뒤 → 세 번째.
        assertThat(sentAfterEachStep).containsExactly(1, 2, 2, 2, 3);

        for (int i = 0; i < 40; i++) {
            clock.advance(Duration.ofHours(1));
            s.forwarder().retryUnforwarded();
        }
        assertThat(s.gate().sent).hasValue(ExternalApprovalForwarder.MAX_ATTEMPTS);
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void whenNoSendEverSucceedsTheRequestExpiresAndNothingIsApproved() {
        Setup s = setup(new Gate(() -> {
            throw new ExternalApprovalException("http_5xx");
        }));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);
        s.forwarder().forward(view.id());

        clock.advance(Duration.ofDays(15));

        assertThat(s.service().mineOne(s.requester(), view.id()).displayState()).isEqualTo("EXPIRED");
        assertThat(s.service().externalPending()).extracting(ApprovalRequest::getApprovalRequestId)
                .doesNotContain(view.id());
        assertThatThrownBy(() -> s.service().receiveExternal(view.id(),
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, "ext-boss", null, null)))
                .isInstanceOfSatisfying(ApprovalRefusalException.class,
                        e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.NOT_PENDING));
        assertThat(permitService().holdsMaskingRelease(s.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void aSendTheOtherSideAnsweredWithoutAReferenceIsRememberedByTheRequestNumberAndNotSentTwice() {
        Setup s = setup(new Gate(Optional::empty));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);

        s.forwarder().forward(view.id());
        clock.advance(Duration.ofHours(1));
        s.forwarder().retryUnforwarded();
        s.forwarder().forward(view.id());

        assertThat(s.gate().sent).hasValue(1);
        assertThat(stored(view.id()).getExternalRef()).isEqualTo(String.valueOf(view.id()));
    }

    @Test
    void aRequestAlreadyDecidedOrCanceledIsNotSentLate() {
        Setup s = setup(new Gate(() -> Optional.of("EXT-1")));
        ApprovalRequestView view = s.service().request(s.requester(), WORKFLOW, ITEM, "why", 3);
        s.service().cancel(view.id(), s.requester());

        s.forwarder().forward(view.id());

        assertThat(s.gate().sent).hasValue(0);
        assertThat(stored(view.id()).getState()).isEqualTo(ApprovalState.CANCELED);
    }
}
