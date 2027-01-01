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
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 승인이 주는 Permit 의 범위는 신청한 결과 그대로이고, 길이는 신청한 일수·결정이 정한 일수·Approval Rule 의 상한 가운데
 * 가장 짧은 것이다. 결정은 신청보다 넓힐 수 없다. 결정이 정한 일수가 1 미만이면 "정하지 않음" 으로 읽히지 않고 거절된다.
 *
 * Rule: AP-I5
 */
class ApprovalNeverGivesMoreThanAskedTest extends ApprovalIntegrationTest {

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private ApprovalRequestView requested(ApprovalRequestService service, String requester, int asked) {
        return service.request(requester, WORKFLOW, ITEM, "why", asked);
    }

    @Test
    void theLengthIsNeverMoreThanAnyOfTheThreeBounds() {
        for (int asked = 1; asked <= 90; asked += 7) {
            for (int cap = 1; cap <= 90; cap += 11) {
                for (Integer decided : new Integer[] {null, 1, 5, 30, 90}) {
                    int granted = ApprovalRequestService.clampDays(asked, decided, cap);

                    assertThat(granted).isLessThanOrEqualTo(asked).isLessThanOrEqualTo(cap).isGreaterThanOrEqualTo(1);
                    if (decided != null) {
                        assertThat(granted).isLessThanOrEqualTo(decided);
                    }
                    assertThat(granted).isIn(asked, cap, decided == null ? cap : decided);
                }
            }
        }
    }

    @Test
    void theRulesCapShortensWhatWasAsked() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 7);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView view = requested(service, requester, 30);
        ApprovalRequestView approved = service.approve(view.id(), decider, null, null);

        assertThat(approved.permitUntil()).isEqualTo(now().plusDays(7));
    }

    @Test
    void aDecisionNamingMoreDaysThanAskedDoesNotWidenIt() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 90);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView view = requested(service, requester, 3);
        ApprovalRequestView approved = service.approve(view.id(), decider, 60, "ok");

        assertThat(approved.permitUntil()).isEqualTo(now().plusDays(3));
        assertThat(approved.decisionNote()).isEqualTo("ok");
    }

    @Test
    void aDecisionNamingFewerDaysShortensIt() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 90);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();

        ApprovalRequestView view = requested(service, requester, 30);
        ApprovalRequestView approved = service.approve(view.id(), decider, 2, null);

        assertThat(approved.permitUntil()).isEqualTo(now().plusDays(2));
    }

    @Test
    void aDecisionNamingZeroOrNegativeDaysIsRefusedAndApprovesNothing() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 90);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = requested(service, requester, 30);

        for (int days : new int[] {0, -5}) {
            assertThatThrownBy(() -> service.approve(view.id(), decider, days, null))
                    .isInstanceOfSatisfying(ApprovalRefusalException.class,
                            e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.DAYS_OUT_OF_RANGE));
        }

        ApprovalRequest stored = requests.findById(view.id()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(stored.getPermitUntil()).isNull();
    }

    @Test
    void theRulesCapAtTheTimeOfTheDecisionHolds() {
        Long universeId = universe();
        var rule = rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = requested(service, requester, 20);

        rule.setMaxDays(4);
        rules.saveAndFlush(rule);
        clock.advance(Duration.ofHours(1));

        assertThat(service.approve(view.id(), decider, null, null).permitUntil()).isEqualTo(now().plusDays(4));
    }

    @Test
    void thePermitCoversOnlyTheRequestedResult() {
        Long universeId = universe();
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        String requester = person(universeId);
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        ApprovalRequestView view = requested(service, requester, 5);
        service.approve(view.id(), decider, null, null);

        PermitService permits = permitService();
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW, ITEM)).isTrue();
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW, ITEM + 1)).isFalse();
        assertThat(permits.holdsMaskingRelease(requester, WORKFLOW + "-other", ITEM)).isFalse();
    }
}
