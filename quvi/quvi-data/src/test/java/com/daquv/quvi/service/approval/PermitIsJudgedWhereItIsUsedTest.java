package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Permit 를 쥐었는지는 쓰는 그때 저장소의 행과 시계에서 읽는다. 끝이 지나면(끝 순간 포함) 다음 읽기부터 없고, 거둔 것도
 * 다음 읽기부터 없다. 신청자가 아닌 사람, 다른 결과는 쥐지 못한다. 결정 전·거절·취소의 신청은 Permit 가 아니고, 끝이 비어 있는 승인 행은 끝난 것으로
 * 읽는다.
 *
 * Rule: AP-I7
 */
class PermitIsJudgedWhereItIsUsedTest extends ApprovalIntegrationTest {

    private record Approved(ApprovalRequestService service, String requester, String decider, ApprovalRequestView request) {
    }

    private Approved approvedFor(int days) {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView request = service.request(requester, WORKFLOW, ITEM, "why", days);
        return new Approved(service, requester, decider, service.approve(request.id(), decider, null, null));
    }

    @Test
    void thePermitHoldsFromTheDecisionAndEndsAtItsEndMoment() {
        Approved a = approvedFor(3);
        PermitService permits = permitService();

        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isTrue();
        clock.advance(Duration.ofDays(3).minusSeconds(1));
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void aRevokeTakesEffectAtTheNextUse() {
        Approved a = approvedFor(30);
        PermitService permits = permitService();
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isTrue();

        a.service().revoke(a.request().id(), a.decider(), "withdrawn");

        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isFalse();
    }

    @Test
    void theStoreIsReadEveryTimeNothingIsRememberedBetweenUses() {
        Approved a = approvedFor(30);
        PermitService permits = permitService();
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isTrue();

        ApprovalRequest row = requests.findById(a.request().id()).orElseThrow();
        row.setState(ApprovalState.REVOKED);
        requests.saveAndFlush(row);
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).isFalse();

        row.setState(ApprovalState.APPROVED);
        row.setPermitUntil(null);
        requests.saveAndFlush(row);
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM)).as("end missing reads as ended").isFalse();
    }

    @Test
    void onlyTheRequesterHoldsItAndOnlyOverTheRequestedResult() {
        Approved a = approvedFor(30);
        PermitService permits = permitService();
        String someoneElse = person(universe());

        assertThat(permits.holdsMaskingRelease(someoneElse, WORKFLOW, ITEM)).isFalse();
        assertThat(permits.holdsMaskingRelease(a.decider(), WORKFLOW, ITEM)).isFalse();
        assertThat(permits.holdsMaskingRelease(a.requester(), WORKFLOW, ITEM + 1)).isFalse();
        assertThat(permits.holdsMaskingRelease(null, WORKFLOW, ITEM)).isFalse();
        assertThat(permits.holdsMaskingRelease(a.requester(), null, ITEM)).isFalse();
    }

    @Test
    void aRequestNobodyApprovedIsNotAPermit() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        PermitService permits = permitService();

        ApprovalRequestView pending = service.request(requester, WORKFLOW, ITEM, "why", 5);
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
        service.reject(pending.id(), decider, null);
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
        ApprovalRequestView canceled = service.request(requester, WORKFLOW, ITEM, "again", 5);
        service.cancel(canceled.id(), requester);
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW, ITEM)).isFalse();
    }
}
