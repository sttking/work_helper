package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;

/**
 * Purpose: invariant — Notification 장부가 text_store 칸에서 제 표로 옮겨질 때, 업그레이드 전에 보낸 근거는 중복 억제 시간 안이면
 * 여전히 보류되고, 오늘 보낸 수는 하루 상한에 그대로 세이며, 아직 보고하지 않은 보류 건수는 다음 알림이 싣는다. 새 코드가 먼저 센
 * 수에는 더해지고, 옛 칸은 지워지며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class NotificationLedgerTableMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_041L;
    private static final String RECIPIENT = "r-finance";
    private static final Duration WINDOW = Duration.ofMinutes(60);
    private static final Instant NOW = Instant.parse("2026-11-24T01:00:00Z");
    private static final String TODAY = "2026-11-24";

    @Autowired private NotificationLedgerTableMigration migration;
    @Autowired private NotificationLedger ledger;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(NotificationLedgerTableMigration.MARKER_ID);
    }

    @Test
    void aStoredLedgerKeepsHoldingCountingAndReportingAfterTheMove() {
        Instant sentAt = NOW.minus(Duration.ofMinutes(10));
        legacy(UNIVERSE, "{\"recipients\":{\"" + RECIPIENT + "\":{\"day\":\"" + TODAY + "\",\"count\":2,"
                + "\"sent\":{\"fp-a\":" + sentAt.toEpochMilli() + "},"
                + "\"held\":{\"CONDITION_NOT_MET\":3,\"RETIRED_REASON\":1}}}}");

        assertThat(migration.migrate(NOW)).isEqualTo(1);

        NotificationLedger.Admission duplicate = admit("fp-a", 0, NOW);
        assertThat(duplicate.held()).isEqualTo(Reason.DUPLICATE);
        assertThat(duplicate.lastSentAt()).isEqualTo(sentAt);

        NotificationLedger.Admission third = admit("fp-b", 3, NOW.plusSeconds(1));
        assertThat(third.admitted()).isTrue();
        assertThat(third.heldCounts()).containsEntry(Reason.CONDITION_NOT_MET, 3);
        assertThat(admit("fp-c", 3, NOW.plusSeconds(2)).held()).isEqualTo(Reason.DAILY_CAP);

        assertThat(textStoreService.exists(TextStoreEntityType.NOTIFICATION, String.valueOf(UNIVERSE),
                NotificationLedgerTableMigration.LEDGER_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(NotificationLedgerTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anEarlierDaysCountIsNotCarried() {
        legacy(UNIVERSE, "{\"recipients\":{\"" + RECIPIENT + "\":{\"day\":\"2026-11-23\",\"count\":5}}}");

        migration.migrate(NOW);

        assertThat(admit("fp-a", 1, NOW).admitted()).isTrue();
    }

    @Test
    void aCountNewCodeAlreadyKeptIsAddedTo() {
        assertThat(admit("fp-new", 2, NOW.minusSeconds(5)).admitted()).isTrue();
        legacy(UNIVERSE, "{\"recipients\":{\"" + RECIPIENT + "\":{\"day\":\"" + TODAY + "\",\"count\":1}}}");

        migration.migrate(NOW);

        assertThat(admit("fp-b", 2, NOW).held()).isEqualTo(Reason.DAILY_CAP);
    }

    @Test
    void anUnreadableCellIsDroppedAndNothingIsReadAfterTheMarker() {
        legacy(UNIVERSE, "{not json");
        migration.migrate(NOW);
        assertThat(textStoreService.exists(TextStoreEntityType.NOTIFICATION, String.valueOf(UNIVERSE),
                NotificationLedgerTableMigration.LEDGER_FIELD)).isFalse();

        legacy(UNIVERSE, "{\"recipients\":{\"" + RECIPIENT + "\":{\"day\":\"" + TODAY + "\",\"count\":9}}}");
        assertThat(migration.migrate(NOW)).isZero();
        assertThat(admit("fp-a", 1, NOW).admitted()).isTrue();
    }

    private void legacy(Long universeId, String json) {
        textStoreService.write(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId),
                NotificationLedgerTableMigration.LEDGER_FIELD, json);
    }

    private NotificationLedger.Admission admit(String fingerprint, int dailyCap, Instant at) {
        return ledger.admit(UNIVERSE, RECIPIENT, fingerprint, WINDOW, dailyCap,
                new NotificationLedger.Attempt("test", "u1", "재무팀", null, at));
    }
}
