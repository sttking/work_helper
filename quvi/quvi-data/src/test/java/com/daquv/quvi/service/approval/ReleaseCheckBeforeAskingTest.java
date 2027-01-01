package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — before a person is asked to approve a Masking Release write (request, withdraw, approve, reject,
 * revoke), the check refuses exactly what the write itself would refuse — another person's result, someone else's
 * request, a person who may not decide, a request in the wrong state — and the check writes nothing, so a question is
 * never put to a person whose answer could not be carried out and asking alone changes no request.
 *
 * Rule: MSF-SC10
 */
class ReleaseCheckBeforeAskingTest extends ApprovalIntegrationTest {

    private static void refusedWith(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    @Test
    void aRequestIsCheckedAsItWouldBePlacedAndTheCheckPlacesNothing() {
        Long universeId = universe();
        String asker = person(universeId);
        String other = person(universeId);
        // 다른 사람이 질문한 결과 — 가리킬 곳의 판정이 거절한다.
        ApprovalRequestService service = requestService((userId, workflowId, itemIndex) -> userId.equals(asker)
                ? Optional.empty() : Optional.of(ApprovalRefusal.NOT_ASKER), new DisabledExternalApprovalGateway());

        refusedWith(() -> service.checkRequest(asker, WORKFLOW, ITEM, "why", 7), ApprovalRefusal.NO_APPROVAL_RULE);
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        refusedWith(() -> service.checkRequest(other, WORKFLOW, ITEM, "why", 7), ApprovalRefusal.NOT_ASKER);
        refusedWith(() -> service.checkRequest(asker, WORKFLOW, ITEM, " ", 7), ApprovalRefusal.REASON_REQUIRED);
        refusedWith(() -> service.checkRequest(asker, WORKFLOW, ITEM, "why", 0), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        refusedWith(() -> service.checkRequest(asker, WORKFLOW, ITEM, "why", null), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        service.checkRequest(asker, WORKFLOW, ITEM, "why", 7);
        assertThat(requests.findByRequesterUserId(asker)).isEmpty();

        service.request(asker, WORKFLOW, ITEM, "why", 7);
        refusedWith(() -> service.checkRequest(asker, WORKFLOW, ITEM, "why", 7), ApprovalRefusal.ALREADY_REQUESTED);
        assertThat(requests.findByRequesterUserId(asker)).hasSize(1);
    }

    @Test
    void withdrawingIsCheckedForTheRequesterAndAPendingRequestOnly() {
        Long universeId = universe();
        String asker = person(universeId);
        String other = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView placed = service.request(asker, WORKFLOW, ITEM, "why", 7);

        refusedWith(() -> service.checkCancel(placed.id(), other), ApprovalRefusal.NO_SUCH_REQUEST);
        assertThat(service.checkCancel(placed.id(), asker).id()).isEqualTo(placed.id());
        assertThat(requests.findById(placed.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);

        service.approve(placed.id(), decider, null, null);
        refusedWith(() -> service.checkCancel(placed.id(), asker), ApprovalRefusal.NOT_PENDING);
    }

    @Test
    void aDecisionIsCheckedForWhoMayDecideAndTheStateAndTheCheckDecidesNothing() {
        Long universeId = universe();
        String asker = person(universeId);
        String bystander = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView placed = service.request(asker, WORKFLOW, ITEM, "why", 7);

        refusedWith(() -> service.checkApprove(placed.id(), asker, null, null), ApprovalRefusal.SELF_DECISION);
        refusedWith(() -> service.checkReject(placed.id(), bystander, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> service.checkApprove(placed.id(), decider, 0, null), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        refusedWith(() -> service.checkRevoke(placed.id(), decider, null), ApprovalRefusal.NOT_APPROVED);
        refusedWith(() -> service.checkApprove(Long.MAX_VALUE, decider, null, null), ApprovalRefusal.NO_SUCH_REQUEST);
        assertThat(service.checkApprove(placed.id(), decider, 3, "ok").id()).isEqualTo(placed.id());
        assertThat(service.checkReject(placed.id(), decider, null).id()).isEqualTo(placed.id());
        assertThat(requests.findById(placed.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);

        service.approve(placed.id(), decider, null, null);
        refusedWith(() -> service.checkApprove(placed.id(), decider, null, null), ApprovalRefusal.NOT_PENDING);
        refusedWith(() -> service.checkReject(placed.id(), decider, null), ApprovalRefusal.NOT_PENDING);
        assertThat(service.checkRevoke(placed.id(), decider, null).state()).isEqualTo("APPROVED");
        assertThat(requests.findById(placed.id()).orElseThrow().getState()).isEqualTo(ApprovalState.APPROVED);
    }
}
