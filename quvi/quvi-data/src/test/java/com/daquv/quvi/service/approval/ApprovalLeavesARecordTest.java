package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.service.audit.AuditActionKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 신청·승인·거절·취소·거둠·바깥 결정을 받음·바깥으로 보냄·Permit 를 쓴 일은 각각 행위자·신청·결과를 적은 Audit Log 한
 * 줄을 남기고, 거절한 일도 한 줄 남긴다(거절한 줄은 허용되지 않음과 그 까닭의 이름이 실린다). 바깥 결정자는 바깥 시스템이 자기를 부른 이름으로 남는다.
 * 이 줄들은 변경 갈래로 읽혀 Audit Log 의 처음 범위(바뀐 것·막힌 것)에 보인다.
 *
 * Rule: AP-I9
 */
class ApprovalLeavesARecordTest extends ApprovalIntegrationTest {

    private static final ExternalApprovalGateway FORWARDING = new ExternalApprovalGateway() {
        @Override public boolean available() { return true; }
        @Override public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
            return Optional.of("ext-ref-" + request.getApprovalRequestId());
        }
        @Override public ExternalDecision poll(ApprovalRequest request) { return ExternalDecision.none(); }
    };

    private List<AuditLog> lines(String actor, String action) {
        return auditLinesOf(actor).stream().filter(l -> l.getAction().equals(action)).toList();
    }

    @Test
    void requestApproveRejectCancelAndRevokeEachLeaveOneLineWithTheActorAndTheRequest() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView approved = service.request(requester, WORKFLOW, ITEM, "why", 5);
        service.approve(approved.id(), decider, null, "fine");
        service.revoke(approved.id(), decider, "changed my mind");
        ApprovalRequestView rejected = service.request(requester, WORKFLOW, ITEM, "again", 5);
        service.reject(rejected.id(), decider, "no");
        ApprovalRequestView canceled = service.request(requester, WORKFLOW, ITEM, "third", 5);
        service.cancel(canceled.id(), requester);

        assertThat(lines(requester, "approval.request")).hasSize(3).allSatisfy(l -> {
            assertThat(l.isAllowed()).isTrue();
            assertThat(l.getTarget()).startsWith("approval-request:");
        });
        assertThat(lines(requester, "approval.cancel")).singleElement()
                .satisfies(l -> assertThat(l.getTarget()).isEqualTo("approval-request:" + canceled.id()));
        assertThat(lines(decider, "approval.approve")).singleElement().satisfies(l -> {
            assertThat(l.getTarget()).isEqualTo("approval-request:" + approved.id());
            assertThat(l.getRequestSummary()).contains("requester=" + requester).contains("state=APPROVED");
        });
        assertThat(lines(decider, "approval.revoke")).singleElement()
                .satisfies(l -> assertThat(l.getRequestSummary()).contains("state=REVOKED"));
        assertThat(lines(decider, "approval.reject")).singleElement()
                .satisfies(l -> assertThat(l.getTarget()).isEqualTo("approval-request:" + rejected.id()));
    }

    @Test
    void aRefusedRequestOrDecisionLeavesALineSayingWhyItWasRefused() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String bystander = person(universeId);
        String lonely = person(universe());
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);

        assertThatThrownBy(() -> service.request(lonely, WORKFLOW, ITEM, "why", 5))
                .isInstanceOf(ApprovalRefusalException.class);
        assertThatThrownBy(() -> service.approve(view.id(), bystander, null, null))
                .isInstanceOf(ApprovalRefusalException.class);
        assertThatThrownBy(() -> service.approve(view.id(), requester, null, null))
                .isInstanceOf(ApprovalRefusalException.class);

        assertThat(lines(lonely, "approval.request")).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getReason()).isEqualTo(ApprovalRefusal.NO_APPROVAL_RULE.name());
        });
        assertThat(lines(bystander, "approval.approve")).singleElement()
                .satisfies(l -> assertThat(l.getReason()).isEqualTo(ApprovalRefusal.NOT_DECIDER.name()));
        assertThat(lines(requester, "approval.approve")).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getReason()).isEqualTo(ApprovalRefusal.SELF_DECISION.name());
        });
    }

    @Test
    void aForwardAndAnExternalDecisionLeaveLinesAndTheDeciderKeepsItsOwnName() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        ApprovalRequestService service = requestService(ANY_RESULT, FORWARDING);
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);
        forwarder(service, FORWARDING).forward(view.id());
        String externalName = "ext-desk-" + view.id();

        service.receiveExternal(view.id(), new ExternalDecision(ExternalDecision.Outcome.APPROVED, externalName, null, null));
        assertThatThrownBy(() -> service.receiveExternal(view.id(),
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, externalName, null, null)))
                .isInstanceOf(ApprovalRefusalException.class);

        assertThat(lines(requester, "approval.forward")).singleElement()
                .satisfies(l -> assertThat(l.getTarget()).isEqualTo("approval-request:" + view.id()));
        assertThat(lines(externalName, "approval.receive")).hasSize(2);
        assertThat(lines(externalName, "approval.receive")).filteredOn(AuditLog::isAllowed).hasSize(1);
        assertThat(lines(externalName, "approval.receive")).filteredOn(l -> !l.isAllowed()).singleElement()
                .satisfies(l -> assertThat(l.getReason()).isEqualTo(ApprovalRefusal.NOT_PENDING.name()));
    }

    @Test
    void anExternalDecisionRefusedForAnOverLongNoteLeavesALineInTheDecidersName() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.EXTERNAL, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        ApprovalRequestService service = requestService(ANY_RESULT, FORWARDING);
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);
        String externalName = "ext-desk-" + view.id();

        assertThatThrownBy(() -> service.receiveExternal(view.id(), new ExternalDecision(
                ExternalDecision.Outcome.APPROVED, externalName, null, "x".repeat(ApprovalRequestService.NOTE_MAX + 1))))
                .isInstanceOfSatisfying(ApprovalRefusalException.class,
                        e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.INVALID_DECISION));

        assertThat(requests.findById(view.id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(lines(externalName, "approval.receive")).singleElement().satisfies(l -> {
            assertThat(l.isAllowed()).isFalse();
            assertThat(l.getTarget()).isEqualTo("approval-request:" + view.id());
            assertThat(l.getReason()).isEqualTo(ApprovalRefusal.INVALID_DECISION.name());
        });
    }

    @Test
    void eachUseOfAPermitLeavesALineAndAUseWithoutOneLeavesNone() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        PermitService permits = permitService();
        ApprovalRequestView view = service.request(requester, WORKFLOW, ITEM, "why", 5);

        assertThat(permits.maskingReleasePermit(requester, WORKFLOW, ITEM)).isEmpty();

        service.approve(view.id(), decider, null, null);
        long permit = permits.maskingReleasePermit(requester, WORKFLOW, ITEM).orElseThrow();
        permits.recordUse(permit, requester, WORKFLOW, ITEM, "chat-table");
        permits.recordUse(permit, requester, WORKFLOW, ITEM, "download");

        assertThat(lines(requester, "approval.permit-use")).hasSize(2).allSatisfy(l -> {
            assertThat(l.getTarget()).isEqualTo("approval-request:" + view.id());
            assertThat(l.getRequestSummary()).contains("workflow=" + WORKFLOW).contains("item=" + ITEM);
        });
        assertThat(lines(requester, "approval.permit-use")).extracting(AuditLog::getRequestSummary)
                .anyMatch(s -> s.contains("channel=download")).anyMatch(s -> s.contains("channel=chat-table"));
    }

    @Test
    void theApprovalLinesAreChangesNotReads() {
        for (String action : List.of("approval.request", "approval.approve", "approval.reject", "approval.cancel",
                "approval.revoke", "approval.receive", "approval.forward", "approval.permit-use")) {
            assertThat(AuditActionKind.of(action, null).isChange()).as(action).isTrue();
        }
        assertThat(AuditActionKind.of("POST /custom-roles/{id}/members", null)).isEqualTo(AuditActionKind.ROLE);
        assertThat(AuditActionKind.of("POST /universes/{universeId}/approval-rules", null).isChange()).isTrue();
        assertThat(AuditActionKind.of("POST /chat/release-request/decidable/{id}/approve", null).isChange()).isTrue();
    }
}
