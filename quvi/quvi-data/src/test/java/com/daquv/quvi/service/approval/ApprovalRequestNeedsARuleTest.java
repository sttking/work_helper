package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.approval.ReleaseStatus;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Masking Release 는 신청자가 선 Universe 에 그 동작의 Approval Rule 이 있고 그 승인 방식을 쓸 수 있을 때만
 * 신청할 수 있다. 규칙이 없거나 다른 Universe 에만 있거나, 바깥 승인인데 이 배포에 바깥 주소가 없으면 신청은 거절되고 아무 행도 서지 않는다.
 * 같은 결과로 진행 중인 신청이나 유효한 Permit 가 있으면 새 신청은 거절되고, 결정·취소·만료로 끝나면 다시 낼 수 있다.
 * 신청을 받는 Universe 인지를 화면에 알리는 판정도 같은 규칙을 따른다.
 *
 * Rule: AP-I3
 */
class ApprovalRequestNeedsARuleTest extends ApprovalIntegrationTest {

    private static void refused(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    @Test
    void withoutARuleInTheRequestersUniverseNothingIsRequested() {
        Long mine = universe();
        Long other = universe();
        rule(other, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(mine);
        ApprovalRequestService service = requestService();
        long before = requests.count();

        refused(() -> service.request(requester, WORKFLOW, ITEM, "need it", 3), ApprovalRefusal.NO_APPROVAL_RULE);

        assertThat(requests.count()).isEqualTo(before);
        assertThat(service.forResult(requester, WORKFLOW, ITEM).refusal()).isEqualTo("NO_APPROVAL_RULE");
    }

    @Test
    void aUniverseTakesRequestsOnlyWithAUsableRule() {
        Long none = universe();
        Long builtIn = universe();
        Long external = universe();
        rule(builtIn, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        rule(external, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String bystander = person(none);
        String requester = person(builtIn);
        String outsider = person(external);
        ApprovalRequestService service = requestService();

        assertThat(service.takesRequests(bystander)).isFalse();
        assertThat(service.takesRequests(outsider)).isFalse();
        assertThat(service.takesRequests(requester)).isTrue();
        assertThat(service.hasRequested(requester)).isFalse();

        service.request(requester, WORKFLOW, ITEM, "need it", 3);

        assertThat(service.hasRequested(requester)).isTrue();
        assertThat(service.hasRequested(bystander)).isFalse();
    }

    @Test
    void aBuiltInRuleLetsTheRequestStandPendingWithItsReasonInTheTextStore() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);

        ApprovalRequestView view = requestService().request(requester, WORKFLOW, ITEM, "  audit sample  ", 3);

        assertThat(view.state()).isEqualTo("PENDING");
        assertThat(view.displayState()).isEqualTo("PENDING");
        assertThat(view.source()).isEqualTo("BUILT_IN");
        assertThat(view.reason()).isEqualTo("audit sample");
        assertThat(view.requesterUserId()).isEqualTo(requester);
        assertThat(view.requestedDays()).isEqualTo(3);
        assertThat(requests.findById(view.id())).get().extracting(ApprovalRequest::getUniverseId).isEqualTo(universeId);
    }

    @Test
    void anExternalRuleIsNotUsableWhereTheDeploymentHasNoExternalEndpoint() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);

        refused(() -> requestService().request(requester, WORKFLOW, ITEM, "need it", 3),
                ApprovalRefusal.NO_APPROVAL_RULE);
    }

    @Test
    void anExternalRuleWithAnEndpointForwardsTheRequestAndKeepsTheReferenceItGets() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        ExternalApprovalGateway gateway = new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
                return Optional.of("ext-" + request.getApprovalRequestId());
            }
            @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
        };

        ApprovalRequestService service = requestService(ANY_RESULT, gateway);
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "need it", 3);
        forwarder(service, gateway).forward(view.id());

        assertThat(view.source()).isEqualTo("EXTERNAL");
        assertThat(requests.findById(view.id()).orElseThrow().getExternalRef()).isEqualTo("ext-" + view.id());
    }

    @Test
    void aGateThatCannotSendLeavesTheRequestPendingNotApproved() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        ExternalApprovalGateway broken = new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
                throw new IllegalStateException("connection refused");
            }
            @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
        };

        ApprovalRequestService service = requestService(ANY_RESULT, broken);
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "need it", 3);
        forwarder(service, broken).forward(view.id());

        assertThat(view.state()).isEqualTo("PENDING");
        assertThat(requests.findById(view.id()).orElseThrow().getExternalRef()).isNull();
    }

    @Test
    void aReasonAndAnInRangeNumberOfDaysAreRequired() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        ApprovalRequestService service = requestService();

        refused(() -> service.request(requester, WORKFLOW, ITEM, "  ", 3), ApprovalRefusal.REASON_REQUIRED);
        refused(() -> service.request(requester, WORKFLOW, ITEM, null, 3), ApprovalRefusal.REASON_REQUIRED);
        refused(() -> service.request(requester, WORKFLOW, ITEM, "why", 0), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        refused(() -> service.request(requester, WORKFLOW, ITEM, "why", 91), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        refused(() -> service.request(requester, WORKFLOW, ITEM, "why", null), ApprovalRefusal.DAYS_OUT_OF_RANGE);
        assertThat(requests.findByRequesterUserId(requester)).isEmpty();
    }

    @Test
    void aResultTheTargetsRefuseIsNotRequestedAndTheStatusSaysWhy() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        ReleaseTargets notTheAskers = (userId, workflowId, itemIndex) -> Optional.of(ApprovalRefusal.NOT_ASKER);

        refused(() -> requestService(notTheAskers, new DisabledExternalApprovalGateway())
                .request(requester, WORKFLOW, ITEM, "why", 3), ApprovalRefusal.NOT_ASKER);

        ReleaseStatus status = requestService(notTheAskers, new DisabledExternalApprovalGateway())
                .forResult(requester, WORKFLOW, ITEM);
        assertThat(status.releasable()).isFalse();
        assertThat(status.refusal()).isEqualTo("NOT_ASKER");
    }

    @Test
    void aPendingOrLivePermitBlocksANewRequestForTheSameResultOnly() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView first = service.request(requester, WORKFLOW, ITEM, "why", 3);
        refused(() -> service.request(requester, WORKFLOW, ITEM, "again", 3), ApprovalRefusal.ALREADY_REQUESTED);
        assertThat(service.forResult(requester, WORKFLOW, ITEM).releasable()).isFalse();
        assertThat(service.request(requester, WORKFLOW, ITEM + 1, "other item", 3).id()).isNotEqualTo(first.id());

        service.approve(first.id(), decider, null, null);
        refused(() -> service.request(requester, WORKFLOW, ITEM, "again", 3), ApprovalRefusal.ALREADY_REQUESTED);

        clock.advance(Duration.ofDays(4));
        ReleaseStatus afterEnd = service.forResult(requester, WORKFLOW, ITEM);
        assertThat(afterEnd.releasable()).isTrue();
        assertThat(afterEnd.request().displayState()).isEqualTo("EXPIRED");
        assertThat(service.request(requester, WORKFLOW, ITEM, "again", 3).state()).isEqualTo("PENDING");
    }

    @Test
    void aRejectedOrCanceledRequestCanBeMadeAgain() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView first = service.request(requester, WORKFLOW, ITEM, "why", 3);
        service.reject(first.id(), decider, "no");
        ApprovalRequestView second = service.request(requester, WORKFLOW, ITEM, "why", 3);
        service.cancel(second.id(), requester);

        assertThat(service.request(requester, WORKFLOW, ITEM, "why", 3).state()).isEqualTo("PENDING");
    }
}
