package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 기다림 한도(14일)를 넘도록 어떤 결정도 닿지 않은 PENDING 신청은 만료로 읽히고 그 뒤에는 승인·거절·취소되지 않으며
 * 결정할 목록에도 없다. 바깥 시스템의 침묵·오류·읽을 수 없는 답은 승인이 아니다 — 신청은 PENDING 으로 남다 만료된다. 기다림의 끝은 저장된
 * 행이 아니라 읽는 순간의 시계로 잰다.
 *
 * Rule: AP-I6
 */
class UndecidedRequestExpiresTest extends ApprovalIntegrationTest {

    private static void refusedWith(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    private ExternalApprovalGateway silentGateway() {
        return new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
                return Optional.empty();
            }
            @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
        };
    }

    @Test
    void justBeforeTheLimitItStillWaitsAndAtTheLimitItIsExpired() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);

        clock.advance(Duration.ofDays(14).minusSeconds(1));
        assertThat(service.mineOne(requester, view.id()).displayState()).isEqualTo("PENDING");
        assertThat(service.decidableCount(decider)).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        assertThat(service.mineOne(requester, view.id()).displayState()).isEqualTo("EXPIRED");
        assertThat(service.mineOne(requester, view.id()).state()).isEqualTo("PENDING");
        assertThat(service.decidableCount(decider)).isZero();
        assertThat(service.decidable(decider, 0, 20).content()).isEmpty();
    }

    @Test
    void anExpiredRequestCanNeitherBeApprovedNorRejectedNorCanceled() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);
        clock.advance(Duration.ofDays(15));

        refusedWith(() -> service.approve(view.id(), decider, null, null), ApprovalRefusal.NOT_PENDING);
        refusedWith(() -> service.reject(view.id(), decider, null), ApprovalRefusal.NOT_PENDING);
        refusedWith(() -> service.cancel(view.id(), requester), ApprovalRefusal.NOT_PENDING);

        assertThat(requests.findById(view.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(permitService().holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void anExpiredRequestDoesNotBlockAFreshOne() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        ApprovalRequestService service = requestService();
        service.request(requester, WORKFLOW, ITEM, "why", 5);
        clock.advance(Duration.ofDays(15));

        assertThat(service.forResult(requester, WORKFLOW, ITEM).releasable()).isTrue();
        assertThat(service.request(requester, WORKFLOW, ITEM, "again", 5).displayState()).isEqualTo("PENDING");
    }

    @Test
    void silenceAnErrorOrAnUnreadableAnswerFromTheExternalSourceNeverApproves() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        ApprovalRequestService service = requestService(ANY_RESULT, silentGateway());
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);

        List<ExternalDecision> notDecisions = List.of(
                ExternalDecision.none(),
                new ExternalDecision(null, "ext-boss", 3, null),
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, null, 3, null),
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, "  ", 3, null),
                new ExternalDecision(ExternalDecision.Outcome.NONE, "ext-boss", null, null));
        for (ExternalDecision decision : notDecisions) {
            refusedWith(() -> service.receiveExternal(view.id(), decision), ApprovalRefusal.INVALID_DECISION);
        }

        assertThat(requests.findById(view.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(permitService().holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void anExternalApprovalArrivingAfterTheLimitIsNotTakenIn() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        ApprovalRequestService service = requestService(ANY_RESULT, silentGateway());
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);
        clock.advance(Duration.ofDays(15));

        refusedWith(() -> service.receiveExternal(view.id(),
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, "ext-boss", null, null)),
                ApprovalRefusal.NOT_PENDING);

        assertThat(permitService().holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
        assertThat(service.externalPending()).extracting(ApprovalRequest::getApprovalRequestId)
                .doesNotContain(view.id());
    }
}
