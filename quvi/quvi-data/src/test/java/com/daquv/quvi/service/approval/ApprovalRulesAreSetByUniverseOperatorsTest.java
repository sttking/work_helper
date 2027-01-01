package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRulesView;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Approval Rule 은 그 Universe 의 Universe Admin·System Admin 이 저장하고 Auditor 까지 읽는다. 규칙은 이 배포가 쓸 수 있는
 * 승인 방식만(바깥 주소가 없으면 EXTERNAL 은 고를 수 없다), 실재하는 Custom Role 만, 1일 이상 90일 이하의 상한으로만 선다. 남의 Universe 의
 * 규칙은 읽지도 쓰지도 못한다. 같은 Universe·동작에는 규칙이 하나다.
 *
 * Rule: AP-I3
 */
class ApprovalRulesAreSetByUniverseOperatorsTest extends ApprovalIntegrationTest {

    @Autowired private ApprovalRuleService service;

    private static void refusedWith(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    private Long operatorsUniverse() {
        Long universeId = universe();
        actAs(person(universeId, QuviRole.UNIVERSE_ADMIN), QuviRole.UNIVERSE_ADMIN);
        return universeId;
    }

    @Test
    void savingTwiceKeepsOneRuleAndTheLaterOneWins() {
        Long universeId = operatorsUniverse();

        service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 7);
        ApprovalRulesView after = service.upsert(universeId, "masking_release", "BUILT_IN", "UNIVERSE_ADMIN", null, 30);

        assertThat(after.actions()).containsExactly("MASKING_RELEASE");
        assertThat(after.externalAvailable()).isFalse();
        assertThat(after.rules()).singleElement().satisfies(rule -> {
            assertThat(rule.maxDays()).isEqualTo(30);
            assertThat(rule.approverKind()).isEqualTo("UNIVERSE_ADMIN");
        });
        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).hasSize(1);
    }

    @Test
    void anExternalRuleCannotBeChosenWhereTheDeploymentHasNoEndpoint() {
        Long universeId = operatorsUniverse();

        refusedWith(() -> service.upsert(universeId, "MASKING_RELEASE", "EXTERNAL", "UNIVERSE_ADMIN", null, 7),
                ApprovalRefusal.EXTERNAL_UNAVAILABLE);

        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).isEmpty();
    }

    @Test
    void aCustomRoleRuleNeedsARealCustomRole() {
        Long universeId = operatorsUniverse();
        CustomRole role = customRole("deciders");

        assertThatThrownBy(() -> service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "CUSTOM_ROLE", null, 7))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "CUSTOM_ROLE", 987_654L, 7))
                .isInstanceOf(BusinessException.class);

        ApprovalRulesView saved = service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "CUSTOM_ROLE",
                role.getCustomRoleId(), 7);
        assertThat(saved.rules()).singleElement().satisfies(rule -> {
            assertThat(rule.customRoleId()).isEqualTo(role.getCustomRoleId());
            assertThat(rule.customRoleName()).isEqualTo(role.getRoleNm());
        });
    }

    @Test
    void theCapIsBetweenOneAndNinetyDays() {
        Long universeId = operatorsUniverse();

        for (Integer days : new Integer[] {null, 0, -1, 91}) {
            refusedWith(() -> service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, days),
                    ApprovalRefusal.DAYS_OUT_OF_RANGE);
        }
        assertThat(service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 1).rules()).hasSize(1);
        assertThat(service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 90).rules()).hasSize(1);
    }

    @Test
    void anUnknownActionOrSourceIsRefused() {
        Long universeId = operatorsUniverse();

        assertThatThrownBy(() -> service.upsert(universeId, "EXPORT_ALL", "BUILT_IN", "UNIVERSE_ADMIN", null, 7))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.upsert(universeId, "MASKING_RELEASE", "SOMEWHERE", "UNIVERSE_ADMIN", null, 7))
                .isInstanceOf(BusinessException.class);
        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).isEmpty();
    }

    @Test
    void deletingTheRuleStopsNewRequestsAndLeavesWhatWasAlreadyGranted() {
        Long universeId = operatorsUniverse();
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 7);
        ApprovalRequestService requestService = requestService();
        Long granted = requestService.request(requester, WORKFLOW, ITEM, "why", 3).id();
        requestService.approve(granted, decider, null, null);

        assertThat(service.delete(universeId, "MASKING_RELEASE").rules()).isEmpty();

        refusedWith(() -> requestService.request(requester, WORKFLOW, ITEM + 1, "why", 3), ApprovalRefusal.NO_APPROVAL_RULE);
        assertThat(permitService().holdsMaskingRelease(requester, WORKFLOW, ITEM)).isTrue();
    }

    @Test
    void anotherUniversesRulesAreNeitherReadNorWritten() {
        Long mine = operatorsUniverse();
        Long theirs = universe();

        assertThatThrownBy(() -> service.rulesOf(theirs)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.upsert(theirs, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 7))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.delete(theirs, "MASKING_RELEASE")).isInstanceOf(BusinessException.class);
        assertThat(service.rulesOf(mine).rules()).isEmpty();
    }

    @Test
    void anAuditorReadsButDoesNotWriteAndOtherRolesDoNeither() {
        Long universeId = universe();
        actAs(person(universeId, QuviRole.UNIVERSE_ADMIN), QuviRole.UNIVERSE_ADMIN);
        service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 7);

        actAs(person(universeId, QuviRole.AUDITOR), QuviRole.AUDITOR);
        assertThat(service.rulesOf(universeId).rules()).hasSize(1);
        assertThatThrownBy(() -> service.upsert(universeId, "MASKING_RELEASE", "BUILT_IN", "UNIVERSE_ADMIN", null, 9))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.delete(universeId, "MASKING_RELEASE")).isInstanceOf(BusinessException.class);

        for (QuviRole other : new QuviRole[] {QuviRole.ACCESS_ADMIN, QuviRole.SL_EDITOR}) {
            actAs(person(universeId, other), other);
            assertThatThrownBy(() -> service.rulesOf(universeId)).isInstanceOf(BusinessException.class);
        }
    }
}
