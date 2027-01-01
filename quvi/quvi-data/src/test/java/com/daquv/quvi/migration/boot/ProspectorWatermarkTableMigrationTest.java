package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;

/**
 * Purpose: invariant — Prospector 가 사람마다 읽은 자리가 text_store 칸에서 Universe·사람마다의 행으로 옮겨질 때, 업그레이드
 * 전의 자리는 같은 시각으로 이어진다. 새 코드가 이미 쓴 행은 덮이지 않고, 읽을 수 없던 자리(옛 코드도 없는 것으로 읽던 것)는
 * 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다. 같은 PROSPECTOR 의 기본값·사람의 항목 칸은 그대로다.
 *
 * Rule: DL-A2
 */
class ProspectorWatermarkTableMigrationTest extends BaseIntegrationTest {

    @Autowired private ProspectorWatermarkTableMigration migration;
    @Autowired private ProspectorSettingsService settings;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ProspectorWatermarkTableMigration.MARKER_ID);
    }

    @Test
    void aStoredReadPositionKeepsItsTime() {
        legacy("71:pwm_user1", "2026-11-20T09:15:30");
        textStoreService.write(TextStoreEntityType.PROSPECTOR, "71", "default", "{\"enabled\":false}");
        textStoreService.write(TextStoreEntityType.PROSPECTOR, "u:pwm_user1", "overlay", "{}");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(settings.watermark(71L, "pwm_user1")).isEqualTo(LocalDateTime.of(2026, 11, 20, 9, 15, 30));
        assertLegacyGone("71:pwm_user1");
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, "71", "default")).isTrue();
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, "u:pwm_user1", "overlay")).isTrue();
        assertThat(startupCorrections.existsById(ProspectorWatermarkTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aReadPositionNewCodeAlreadyWroteIsNotOverwritten() {
        LocalDateTime written = LocalDateTime.of(2026, 11, 26, 10, 0);
        settings.writeWatermark(71L, "pwm_user2", written);
        legacy("71:pwm_user2", "2026-11-20T09:00:00");

        assertThat(migration.migrate()).isZero();

        assertThat(settings.watermark(71L, "pwm_user2")).isEqualTo(written);
        assertLegacyGone("71:pwm_user2");
    }

    @Test
    void anUnreadablePositionIsDroppedNotMoved() {
        legacy("71:pwm_user3", "not-a-time");

        assertThat(migration.migrate()).isZero();

        assertThat(settings.watermark(71L, "pwm_user3")).isNull();
        assertThat(settings.watermarkCount(71L)).isZero();
        assertLegacyGone("71:pwm_user3");
    }

    @Test
    void aUserIdWithAColonKeepsAllOfIt() {
        legacy("72:pwm:user4", "2026-11-20T09:00:00");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(settings.watermark(72L, "pwm:user4")).isEqualTo(LocalDateTime.of(2026, 11, 20, 9, 0));
    }

    private void legacy(String key, String value) {
        textStoreService.write(TextStoreEntityType.PROSPECTOR, key, ProspectorWatermarkTableMigration.LEGACY_FIELD, value);
    }

    private void assertLegacyGone(String key) {
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, key,
                ProspectorWatermarkTableMigration.LEGACY_FIELD)).isFalse();
    }
}
