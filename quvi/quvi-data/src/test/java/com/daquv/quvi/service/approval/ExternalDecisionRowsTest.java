package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 바깥 승인 시스템의 결정은 바깥 주소가 설정된 배포에서, 바깥 것이고 아직 PENDING 인 신청에, 신청자가 아닌 사람이 낸
 * 승인 또는 거절일 때만 받아들인다. 그 밖은 아무것도 바꾸지 않고 거절한다. 이 줄들은 바깥 시스템 없이 서비스 안에서 닿는다. 바깥 결정자는 quvi 계정이 아니어도
 * 되고 이름 그대로 남으며, 사람이 여기서 바깥 신청을 결정하는 길은 없다. 한 번 받은 결정은 두 번 받지 않는다.
 *
 * Rule: AP-C2, AP-A1
 */
class ExternalDecisionRowsTest extends ApprovalIntegrationTest {

    private static final ExternalApprovalGateway ENABLED = new ExternalApprovalGateway() {
        @Override public boolean available() { return true; }
        @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
            return Optional.empty();
        }
        @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
    };

    private record Pending(Long universeId, String requester, ApprovalRequestView request, ApprovalRule rule) {
    }

    private Pending pendingExternal(int maxDays, int asked) {
        Long universeId = universe();
        ApprovalRule rule = rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, maxDays);
        String requester = person(universeId);
        ApprovalRequestView request = requestService(ANY_RESULT, ENABLED).request(requester, WORKFLOW, ITEM, "why", asked);
        return new Pending(universeId, requester, request, rule);
    }

    private ApprovalRequestService service() {
        return requestService(ANY_RESULT, ENABLED);
    }

    private static ExternalDecision approvedBy(String who, Integer days) {
        return new ExternalDecision(ExternalDecision.Outcome.APPROVED, who, days, "ok by " + who);
    }

    private static void refusedWith(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    @Test
    void row1_aDeploymentWithNoExternalEndpointTakesNoExternalDecision() {
        Pending p = pendingExternal(30, 5);
        ApprovalRequestService withoutEndpoint = requestService(ANY_RESULT, new DisabledExternalApprovalGateway());

        refusedWith(() -> withoutEndpoint.receiveExternal(p.request().id(), approvedBy("ext-boss", null)),
                ApprovalRefusal.EXTERNAL_UNAVAILABLE);

        assertThat(requests.findById(p.request().id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void row3_aRequestThatDoesNotExistIsNotBuiltInOrIsNoLongerPendingIsRefused() {
        Pending p = pendingExternal(30, 5);

        refusedWith(() -> service().receiveExternal(987_654_321L, approvedBy("ext-boss", null)),
                ApprovalRefusal.NO_SUCH_REQUEST);

        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestView builtIn = service().request(person(universeId), WORKFLOW, ITEM, "why", 5);
        refusedWith(() -> service().receiveExternal(builtIn.id(), approvedBy("ext-boss", null)),
                ApprovalRefusal.NO_SUCH_REQUEST);
        assertThat(requests.findById(builtIn.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);

        service().receiveExternal(p.request().id(), approvedBy("ext-boss", null));
        refusedWith(() -> service().receiveExternal(p.request().id(), approvedBy("ext-other", null)),
                ApprovalRefusal.NOT_PENDING);
        refusedWith(() -> service().receiveExternal(p.request().id(),
                new ExternalDecision(ExternalDecision.Outcome.REJECTED, "ext-other", null, null)),
                ApprovalRefusal.NOT_PENDING);
        assertThat(requests.findById(p.request().id()).orElseThrow().getDecidedBy()).isEqualTo("ext-boss");
    }

    @Test
    void row4_aDeciderEqualToTheRequestersAccountIdIsRefused() {
        Pending p = pendingExternal(30, 5);

        refusedWith(() -> service().receiveExternal(p.request().id(), approvedBy(p.requester(), null)),
                ApprovalRefusal.SELF_DECISION);
        refusedWith(() -> service().receiveExternal(p.request().id(), approvedBy(p.requester().toUpperCase(), null)),
                ApprovalRefusal.SELF_DECISION);
        refusedWith(() -> service().receiveExternal(p.request().id(),
                new ExternalDecision(ExternalDecision.Outcome.REJECTED, " " + p.requester() + " ", null, null)),
                ApprovalRefusal.SELF_DECISION);

        assertThat(requests.findById(p.request().id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void row5_anApprovalMakesAPermitThatNeverPassesWhatWasAskedOrTheRulesCap() {
        Pending p = pendingExternal(7, 30);

        ApprovalRequestView approved = service().receiveExternal(p.request().id(), approvedBy("ext-boss", 60));

        assertThat(approved.state()).isEqualTo("APPROVED");
        assertThat(approved.permitUntil()).isEqualTo(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).plusDays(7));
        assertThat(approved.decisionNote()).isEqualTo("ok by ext-boss");
        assertThat(permitService().holdsMaskingRelease(p.requester(), WORKFLOW, ITEM)).isTrue();
    }

    @Test
    void row5_withoutARuleAnyMoreAnApprovalIsRefusedRatherThanGrantedWithoutACap() {
        Pending p = pendingExternal(7, 30);
        rules.delete(p.rule());
        rules.flush();

        refusedWith(() -> service().receiveExternal(p.request().id(), approvedBy("ext-boss", null)),
                ApprovalRefusal.NO_APPROVAL_RULE);

        assertThat(requests.findById(p.request().id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
    }

    @Test
    void row6_aRejectionEndsTheRequestWithoutAPermit() {
        Pending p = pendingExternal(30, 5);

        ApprovalRequestView rejected = service().receiveExternal(p.request().id(),
                new ExternalDecision(ExternalDecision.Outcome.REJECTED, "ext-boss", null, "not now"));

        assertThat(rejected.state()).isEqualTo("REJECTED");
        assertThat(rejected.permitUntil()).isNull();
        assertThat(permitService().holdsMaskingRelease(p.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void row7_anythingElseIsRefusedAndChangesNothing() {
        Pending p = pendingExternal(30, 5);

        refusedWith(() -> service().receiveExternal(p.request().id(), ExternalDecision.none()),
                ApprovalRefusal.INVALID_DECISION);
        refusedWith(() -> service().receiveExternal(p.request().id(), null), ApprovalRefusal.INVALID_DECISION);

        ApprovalRequest stored = requests.findById(p.request().id()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(stored.getDecidedBy()).isNull();
    }

    @Test
    void theExternalDeciderNeedNotBeAQuviAccountAndIsRecordedAsItNamedItself() {
        Pending p = pendingExternal(30, 5);
        String named = "Approval Desk / Lee (HQ)";

        ApprovalRequestView approved = service().receiveExternal(p.request().id(), approvedBy(named, null));

        assertThat(users.findLive(named)).isEmpty();
        assertThat(approved.decidedBy()).isEqualTo(named);
    }

    @Test
    void aPersonHereCannotDecideAnExternalRequestEvenAsUniverseAdmin() {
        Pending p = pendingExternal(30, 5);
        String universeAdmin = person(p.universeId(), QuviRole.UNIVERSE_ADMIN);

        refusedWith(() -> service().approve(p.request().id(), universeAdmin, null, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> service().reject(p.request().id(), universeAdmin, null), ApprovalRefusal.NOT_DECIDER);

        assertThat(requests.findById(p.request().id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
    }
}
