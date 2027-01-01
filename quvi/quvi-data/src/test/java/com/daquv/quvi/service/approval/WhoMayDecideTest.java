package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.entity.CustomRoleMember;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 결정(승인·거절·거둠)은 신청자 본인이 아니고, 신청이 선 Universe 의 사람이며, Approval Rule 이 가리킨 Custom Role 을
 * 쥐었거나 규칙이 Universe Admin 을 가리켰을 때 그 역할을 쥔 사람만 한다. 신청자는 무엇을 쥐었든 자기 신청을 결정하지 못하고, 거둔 Custom Role 과
 * 역할은 다음 결정부터 서지 못한다.
 *
 * Rule: AP-I4
 */
class WhoMayDecideTest extends ApprovalIntegrationTest {

    private record Setup(Long universeId, ApprovalRule rule, ApprovalRequestService service, String requester,
                         ApprovalRequestView request) {
    }

    private Setup withRule(ApproverKind kind, Long customRoleId, String requesterWho, Long universeId) {
        ApprovalRule rule = rule(universeId, ApprovalSource.BUILT_IN, kind, customRoleId, 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView request = service.request(requesterWho, WORKFLOW, ITEM, "why", 10);
        return new Setup(universeId, rule, service, requesterWho, request);
    }

    private static void refusedWith(Runnable call, ApprovalRefusal expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApprovalRefusalException.class,
                e -> assertThat(e.getRefusal()).isEqualTo(expected));
    }

    @Test
    void theRequesterNeverDecidesOwnRequestWhateverTheyHold() {
        Long universeId = universe();
        CustomRole role = customRole("deciders");
        String requester = person(universeId, QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN);
        customRoleMembers.save(CustomRoleMember.builder().customRoleId(role.getCustomRoleId())
                .userId(requester).grantedBy("test").build());
        for (ApproverKind kind : ApproverKind.values()) {
            rules.deleteAll(rules.findByUniverseIdOrderByActionAsc(universeId));
            rules.flush();
            requests.deleteAll(requests.findByRequesterUserId(requester));
            Setup s = withRule(kind, kind == ApproverKind.CUSTOM_ROLE ? role.getCustomRoleId() : null, requester, universeId);

            refusedWith(() -> s.service().approve(s.request().id(), requester, null, null), ApprovalRefusal.SELF_DECISION);
            refusedWith(() -> s.service().reject(s.request().id(), requester, null), ApprovalRefusal.SELF_DECISION);
            refusedWith(() -> s.service().revoke(s.request().id(), requester, null), ApprovalRefusal.SELF_DECISION);
            assertThat(requests.findById(s.request().id()).orElseThrow().getState()).isEqualTo(ApprovalState.PENDING);
        }
    }

    @Test
    void aPersonOfAnotherUniverseDoesNotDecideEvenWithTheNamedRole() {
        Long universeId = universe();
        Long elsewhere = universe();
        String requester = person(universeId);
        String outsider = person(elsewhere, QuviRole.UNIVERSE_ADMIN);
        CustomRole role = customRole("deciders", outsider);
        Setup s = withRule(ApproverKind.CUSTOM_ROLE, role.getCustomRoleId(), requester, universeId);

        refusedWith(() -> s.service().approve(s.request().id(), outsider, null, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> s.service().reject(s.request().id(), outsider, null), ApprovalRefusal.NOT_DECIDER);
    }

    @Test
    void aRuleNamingACustomRoleIsDecidedByItsHoldersNotByUniverseAdmins() {
        Long universeId = universe();
        String requester = person(universeId);
        String holder = person(universeId);
        String universeAdmin = person(universeId, QuviRole.UNIVERSE_ADMIN);
        CustomRole role = customRole("deciders", holder);
        Setup s = withRule(ApproverKind.CUSTOM_ROLE, role.getCustomRoleId(), requester, universeId);

        refusedWith(() -> s.service().approve(s.request().id(), universeAdmin, null, null), ApprovalRefusal.NOT_DECIDER);
        assertThat(s.service().approve(s.request().id(), holder, null, null).state()).isEqualTo("APPROVED");
    }

    @Test
    void aRuleNamingUniverseAdminIsDecidedByItsHoldersNotByCustomRoleHoldersOrSystemAdmins() {
        Long universeId = universe();
        String requester = person(universeId);
        String holder = person(universeId);
        String systemAdmin = person(universeId, QuviRole.SYSTEM_ADMIN);
        String universeAdmin = person(universeId, QuviRole.UNIVERSE_ADMIN);
        customRole("unrelated", holder);
        Setup s = withRule(ApproverKind.UNIVERSE_ADMIN, null, requester, universeId);

        refusedWith(() -> s.service().approve(s.request().id(), holder, null, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> s.service().approve(s.request().id(), systemAdmin, null, null), ApprovalRefusal.NOT_DECIDER);
        assertThat(s.service().approve(s.request().id(), universeAdmin, null, null).decidedBy()).isEqualTo(universeAdmin);
    }

    @Test
    void standingIsReadFromTheStoreAtEachDecision() {
        Long universeId = universe();
        String requester = person(universeId);
        String holder = person(universeId);
        CustomRole role = customRole("deciders", holder);
        ApprovalRule rule = rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.CUSTOM_ROLE, role.getCustomRoleId(), 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView first = service.request(requester, WORKFLOW, ITEM, "why", 5);
        ApprovalRequestView second = service.request(requester, WORKFLOW, ITEM + 1, "why", 5);

        assertThat(service.approve(first.id(), holder, null, null).state()).isEqualTo("APPROVED");

        customRoleMembers.deleteAll(customRoleMembers.findByCustomRoleIdOrderByUserIdAsc(role.getCustomRoleId()));
        customRoleMembers.flush();
        refusedWith(() -> service.approve(second.id(), holder, null, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> service.revoke(first.id(), holder, null), ApprovalRefusal.NOT_DECIDER);

        rule.setApproverKind(ApproverKind.UNIVERSE_ADMIN);
        rule.setCustomRoleId(null);
        rules.saveAndFlush(rule);
        String universeAdmin = person(universeId, QuviRole.UNIVERSE_ADMIN);
        withdraw(universeAdmin, QuviRole.UNIVERSE_ADMIN);
        refusedWith(() -> service.approve(second.id(), universeAdmin, null, null), ApprovalRefusal.NOT_DECIDER);
    }

    @Test
    void aRevokeFollowsTheSameRowsAndEndsTheApprovedRequest() {
        Long universeId = universe();
        String requester = person(universeId);
        String universeAdmin = person(universeId, QuviRole.UNIVERSE_ADMIN);
        String bystander = person(universeId);
        Setup s = withRule(ApproverKind.UNIVERSE_ADMIN, null, requester, universeId);
        s.service().approve(s.request().id(), universeAdmin, null, null);

        refusedWith(() -> s.service().revoke(s.request().id(), bystander, null), ApprovalRefusal.NOT_DECIDER);
        refusedWith(() -> s.service().revoke(s.request().id(), requester, null), ApprovalRefusal.SELF_DECISION);
        assertThat(s.service().revoke(s.request().id(), universeAdmin, "mistake").state()).isEqualTo("REVOKED");
    }

    @Test
    void theDecidableListAlsoHoldsApprovedRequestsWhosePermitCanStillBeRevokedUnderTheSameRows() {
        Long universeId = universe();
        Long elsewhere = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        rule(elsewhere, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        String otherDecider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        String bystander = person(universeId);
        String outsider = person(elsewhere, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        Long live = service.request(requester, WORKFLOW, ITEM, "live", 5).id();
        Long waiting = service.request(requester, WORKFLOW, ITEM + 1, "waiting", 5).id();
        Long revoked = service.request(requester, WORKFLOW, ITEM + 2, "revoked", 5).id();
        Long ended = service.request(requester, WORKFLOW, ITEM + 3, "ended", 1).id();
        Long deciders = service.request(decider, WORKFLOW + "-d", ITEM, "own", 5).id();
        service.approve(live, decider, null, null);
        service.approve(revoked, decider, null, null);
        service.revoke(revoked, decider, null);
        service.approve(ended, decider, null, null);
        service.approve(deciders, otherDecider, null, null);
        clock.advance(Duration.ofDays(2));

        Function<String, List<ApprovalRequestView>> listFor = who -> service.decidable(who, 0, 20).content();
        assertThat(listFor.apply(decider)).extracting(ApprovalRequestView::id).containsExactly(waiting, live);
        assertThat(listFor.apply(decider)).extracting(ApprovalRequestView::state).containsExactly("PENDING", "APPROVED");
        assertThat(listFor.apply(otherDecider)).extracting(ApprovalRequestView::id)
                .containsExactly(deciders, waiting, live);
        assertThat(listFor.apply(bystander)).isEmpty();
        assertThat(listFor.apply(outsider)).isEmpty();
        assertThat(service.decidableCount(decider)).as("only what waits for a decision").isEqualTo(1);
        assertThat(service.decidableCount(otherDecider)).isEqualTo(1);

        service.revoke(live, decider, null);
        assertThat(listFor.apply(decider)).extracting(ApprovalRequestView::id).containsExactly(waiting);
    }

    @Test
    void theDecidableListHoldsOnlyWhatThePersonMayDecideAndNeverTheirOwn() {
        Long universeId = universe();
        Long elsewhere = universe();
        String requester = person(universeId);
        String universeAdmin = person(universeId, QuviRole.UNIVERSE_ADMIN);
        String bystander = person(universeId);
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        rule(elsewhere, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        ApprovalRequestService service = requestService();
        ApprovalRequestView mine = service.request(requester, WORKFLOW, ITEM, "why", 5);
        service.request(person(elsewhere), WORKFLOW, ITEM, "elsewhere", 5);
        ApprovalRequestView adminsOwn = service.request(universeAdmin, WORKFLOW, ITEM + 1, "own", 5);

        Function<String, List<Long>> idsFor = who ->
                service.decidable(who, 0, 20).content().stream().map(ApprovalRequestView::id).toList();
        assertThat(idsFor.apply(universeAdmin)).containsExactly(mine.id()).doesNotContain(adminsOwn.id());
        assertThat(idsFor.apply(bystander)).isEmpty();
        assertThat(service.decidableCount(universeAdmin)).isEqualTo(1);
        assertThat(capability.canDecide(universeAdmin)).isTrue();
        assertThat(capability.canDecide(bystander)).isFalse();
    }
}
