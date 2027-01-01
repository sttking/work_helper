package com.daquv.quvi.service.approval;

import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.universe.teardown.UniverseConfigTeardown;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사람을 지우면 그 사람의 신청(사유·결정 메모 글까지)이 함께 지워지고, Universe 를 해체하면 그
 * Universe 의 Approval Rule 과 신청이 함께 지워진다. 로그인 id 는 삭제 즉시 다시 쓸 수 있어, 남은 신청과 Permit 는 같은 id 의 새 계정이
 * 승계한다. 두 정리는 남의 것을 건드리지 않고, 해체의 요약은 지울 수를 센다.
 */
class ApprovalCleanupTest extends ApprovalIntegrationTest {

    @Autowired private List<UserDeletionParticipant> participants;
    @Autowired private UniverseConfigTeardown teardown;

    private String reasonOf(Long requestId) {
        return textStoreService.read(TextStoreEntityType.APPROVAL_REQUEST, String.valueOf(requestId), "reason");
    }

    @Test
    void aDeletedPersonLeavesNoRequestNoReasonAndNoPermit() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String leaving = person(universeId);
        String staying = person(universeId);
        ApprovalRequestService service = requestService();
        ApprovalRequestView gone = service.request(leaving, WORKFLOW, ITEM, "leaving reason", 5);
        ApprovalRequestView goneToo = service.request(leaving, WORKFLOW, ITEM + 1, "leaving reason two", 5);
        ApprovalRequestView kept = service.request(staying, WORKFLOW, ITEM, "staying reason", 5);

        participants.forEach(p -> p.purgeForUserDeletion(leaving));

        assertThat(requests.findByRequesterUserId(leaving)).isEmpty();
        assertThat(reasonOf(gone.id())).isNull();
        assertThat(reasonOf(goneToo.id())).isNull();
        assertThat(permitService().holdsMaskingRelease(leaving, WORKFLOW, ITEM)).isFalse();
        assertThat(requests.findById(kept.id())).isPresent();
        assertThat(reasonOf(kept.id())).isEqualTo("staying reason");
    }

    @Test
    void aDissolvedUniverseTakesItsRulesRequestsAndTheirTextAndLeavesOthersAlone() {
        Long dissolved = universe();
        Long other = universe();
        rule(dissolved, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        rule(other, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView inDissolved = service.request(person(dissolved), WORKFLOW, ITEM, "doomed", 5);
        ApprovalRequestView inOther = service.request(person(other), WORKFLOW, ITEM, "safe", 5);

        UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary = UniverseDeletionSummary.builder();
        teardown.count(dissolved, summary);
        UniverseDeletionSummary counted = summary.build();
        assertThat(counted.approvalRules()).isEqualTo(1);
        assertThat(counted.approvalRequests()).isEqualTo(1);

        teardown.deletions(dissolved).forEach(Runnable::run);

        assertThat(rules.findByUniverseIdOrderByActionAsc(dissolved)).isEmpty();
        assertThat(requests.findById(inDissolved.id())).isEmpty();
        assertThat(reasonOf(inDissolved.id())).isNull();
        assertThat(rules.findByUniverseIdOrderByActionAsc(other)).hasSize(1);
        assertThat(requests.findById(inOther.id())).isPresent();
        assertThat(reasonOf(inOther.id())).isEqualTo("safe");
    }

    @Test
    void customRolesBelongToTheDeploymentAndSurviveAUniverseDissolving() {
        Long dissolved = universe();
        CustomRole role = customRole("deployment-wide");
        rule(dissolved, ApprovalSource.BUILT_IN, ApproverKind.CUSTOM_ROLE, role.getCustomRoleId(), 30);

        teardown.deletions(dissolved).forEach(Runnable::run);

        assertThat(customRoles.findById(role.getCustomRoleId())).isPresent();
    }
}
