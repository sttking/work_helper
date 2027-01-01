package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.anomaly.AnomalyFloor;
import com.daquv.quvi.service.anomaly.AnomalyFloorStore;
import com.daquv.quvi.service.notification.NotificationMailSettings;

/**
 * Purpose: invariant — 배포에 한 벌인 SMTP 설정과 Anomaly Watch 배포 하한이 text_store 칸에서 배포 행의 컬럼으로 옮겨질 때, 업그레이드
 * 전에 저장한 값이 그대로 서고(못 읽던 값도 옛 코드와 같게 읽힌다 — SMTP 설정은 env 로 내려가지 않는다), 새 코드가 먼저 쓴 값은
 * 덮이지 않으며, 옛 칸은 지워지고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 칸보다 긴 SMTP 설정은 옛 칸에 남고 env 로 내려가지 않는다.
 * 옮기기가 끝나기 전(변환이 실패한 기동)에 옛 칸에만 있는 SMTP 설정도 env 로 내려가지 않는다.
 *
 * Rule: DL-A2
 */
class DeploymentSettingsColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private DeploymentSettingsColumnsMigration migration;
    @Autowired private NotificationMailSettings mailSettings;
    @Autowired private AnomalyFloorStore floorStore;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DeploymentSettingsColumnsMigration.MARKER_ID);
        ReflectionTestUtils.setField(migration, "markerSeen", false);
        universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).ifPresent(row -> {
            row.setNotificationMailRelay(null);
            row.setAnomalyFloor(null);
            universeConfigRepository.save(row);
        });
    }

    @Test
    void savedSettingsStandAsTheyWere() {
        relay("{\"enabled\":true,\"host\":\"smtp.example.com\",\"port\":587,\"starttls\":true,\"from\":\"q@example.com\"}");
        floor("{\"reviewRequired\":false,\"requiredRules\":[],\"maxDailyLimit\":300,\"allowExclusions\":false}");

        assertThat(migration.migrate()).isEqualTo(2);

        assertThat(mailSettings.current().host()).isEqualTo("smtp.example.com");
        assertThat(mailSettings.current().port()).isEqualTo(587);
        AnomalyFloor read = floorStore.load();
        assertThat(read.isReviewRequired()).isFalse();
        assertThat(read.getMaxDailyLimit()).isEqualTo(300);
        assertThat(read.isAllowExclusions()).isFalse();
        assertLegacyGone();
        assertThat(startupCorrections.existsById(DeploymentSettingsColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void beforeTheMoveFinishesARelayLeftInTheOldPlaceDoesNotFallBackToEnv() {
        relay("{\"enabled\":true,\"host\":\"smtp.example.com\",\"port\":587,\"starttls\":true,\"from\":\"q@example.com\"}");

        // 끝 표시가 없고 컬럼은 비었다 — 변환이 실패한 기동이다.
        assertThatThrownBy(() -> mailSettings.current()).isInstanceOf(IllegalStateException.class);

        migration.migrate();

        assertThat(mailSettings.current().host()).isEqualTo("smtp.example.com");
    }

    @Test
    void anUnreadableRelayStillRefusesToFallBackToEnv() {
        relay("not-json");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThatThrownBy(() -> mailSettings.current()).isInstanceOf(IllegalStateException.class);
        assertLegacyGone();
    }

    @Test
    void aFloorNewCodeAlreadyWroteIsNotOverwrittenAndAFinishedRunReadsNothing() {
        AnomalyFloor written = new AnomalyFloor();
        written.setMaxDailyLimit(50);
        floorStore.save(written);
        floor("{\"maxDailyLimit\":900}");

        migration.run(null);
        assertLegacyGone();
        relay("{\"enabled\":true,\"host\":\"smtp.late.example.com\",\"port\":25}");
        migration.run(null);

        assertThat(floorStore.load().getMaxDailyLimit()).isEqualTo(50);
        assertThat(universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).orElseThrow()
                .getNotificationMailRelay()).isNull();
        assertThat(textStoreService.exists(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "relay")).isTrue();
    }

    @Test
    void aRelayLongerThanItsColumnStaysInItsOldCellAndDoesNotFallBackToEnv() {
        String overlong = "{\"enabled\":true,\"host\":\"" + "h".repeat(DeploymentSettingsColumnsMigration.MAX_JSON_BYTES) + "\",\"port\":25}";
        relay(overlong);

        assertThat(migration.migrate()).isZero();

        assertThatThrownBy(() -> mailSettings.current()).isInstanceOf(IllegalStateException.class);
        assertThat(textStoreService.read(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "relay")).isEqualTo(overlong);
    }

    private void relay(String json) {
        textStoreService.write(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "relay", json);
    }

    private void floor(String json) {
        textStoreService.write(TextStoreEntityType.ANOMALY_WATCH, "floor", "floor", json);
    }

    private void assertLegacyGone() {
        assertThat(textStoreService.exists(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "relay")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.ANOMALY_WATCH, "floor", "floor")).isFalse();
    }
}
