package com.daquv.quvi.service.notification;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.repository.NotificationDailySentRepository;
import com.daquv.quvi.repository.NotificationHeldCountRepository;
import com.daquv.quvi.repository.NotificationSentMarkRepository;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 장부의 자리 잡기·보류·무르기가 제 표의 JPQL 로 DB 에서 그대로 선다: 중복 억제 시간 안의 같은 근거는 보류하고
 * 지나면 다시 나가며, 하루 상한은 그날의 행으로 세고 날이 바뀌면 지난 날의 행을 걷고, 발송 실패는 잡은 자리와 가져간 보류 건수를
 * 되돌리며, Universe 를 지우면 그 행이 함께 간다. 다른 테스트는 표를 map 으로 바꿔 끼운다.
 */
class NotificationLedgerTablesTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_031L;
    private static final String RECIPIENT = "r-finance";
    private static final Duration WINDOW = Duration.ofMinutes(60);
    private static final Instant T0 = Instant.parse("2026-11-24T01:00:00Z");

    @Autowired private NotificationLedger ledger;
    @Autowired private NotificationDailySentRepository dailySent;
    @Autowired private NotificationSentMarkRepository sentMarks;
    @Autowired private NotificationHeldCountRepository heldCounts;

    @Test
    void theSameEvidenceIsHeldWithinTheWindowAndGoesAgainAfterIt() {
        assertThat(admit("fp-a", 0, T0).admitted()).isTrue();

        NotificationLedger.Admission again = admit("fp-a", 0, T0.plus(Duration.ofMinutes(30)));
        assertThat(again.held()).isEqualTo(Reason.DUPLICATE);
        assertThat(again.lastSentAt()).isEqualTo(T0);

        assertThat(admit("fp-a", 0, T0.plus(Duration.ofMinutes(61))).admitted()).isTrue();
    }

    @Test
    void theDailyCapCountsTheDaysRowAndANewDayStartsOverAndSweepsTheOldRow() {
        assertThat(admit("fp-1", 1, T0).admitted()).isTrue();
        assertThat(admit("fp-2", 1, T0.plusSeconds(1)).held()).isEqualTo(Reason.DAILY_CAP);

        Instant nextDay = T0.plus(Duration.ofDays(1));
        assertThat(admit("fp-3", 1, nextDay).admitted()).isTrue();
        assertThat(dailySent.existsByUniverseIdAndRecipientIdAndSentDay(UNIVERSE, RECIPIENT, LocalDate.of(2026, 11, 24)))
                .isFalse();
    }

    @Test
    void aFailedDeliveryGivesBackTheSlotTheMarkAndTheHeldCountsItTook() {
        ledger.hold(UNIVERSE, RECIPIENT, Reason.CONDITION_NOT_MET, null, attempt(T0));
        assertThat(ledger.hold(UNIVERSE, RECIPIENT, Reason.CONDITION_NOT_MET, null, attempt(T0.plusSeconds(1))))
                .isEqualTo(Map.of(Reason.CONDITION_NOT_MET, 2));

        Instant sendAt = T0.plusSeconds(2);
        NotificationLedger.Admission admission = admit("fp-x", 1, sendAt);
        assertThat(admission.heldCounts()).isEqualTo(Map.of(Reason.CONDITION_NOT_MET, 2));
        assertThat(heldCounts.findByUniverseIdAndRecipientId(UNIVERSE, RECIPIENT)).isEmpty();

        ledger.undo(UNIVERSE, RECIPIENT, "fp-x", admission, "relay down", attempt(sendAt));

        NotificationLedger.Admission retry = admit("fp-x", 1, sendAt.plusSeconds(1));
        assertThat(retry.admitted()).as("the mark and today's slot were given back").isTrue();
        assertThat(retry.heldCounts()).isEqualTo(Map.of(Reason.CONDITION_NOT_MET, 2));
    }

    @Test
    void deletingTheUniverseTakesItsLedgerRows() {
        admit("fp-a", 1, T0);
        ledger.hold(UNIVERSE, RECIPIENT, Reason.CONDITION_NOT_MET, null, attempt(T0.plusSeconds(1)));

        ledger.deleteFor(UNIVERSE);

        assertThat(dailySent.existsByUniverseIdAndRecipientIdAndSentDay(UNIVERSE, RECIPIENT, LocalDate.of(2026, 11, 24)))
                .isFalse();
        assertThat(sentMarks.findSentAt(UNIVERSE, RECIPIENT, "fp-a")).isEmpty();
        assertThat(heldCounts.findByUniverseIdAndRecipientId(UNIVERSE, RECIPIENT)).isEmpty();
    }

    private NotificationLedger.Admission admit(String fingerprint, int dailyCap, Instant at) {
        return ledger.admit(UNIVERSE, RECIPIENT, fingerprint, WINDOW, dailyCap, attempt(at));
    }

    private static NotificationLedger.Attempt attempt(Instant at) {
        return new NotificationLedger.Attempt("test", "u1", "재무팀", null, at);
    }
}
