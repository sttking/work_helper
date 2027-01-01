package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;

/**
 * Purpose: invariant — Prospector 의 Universe 기본값이 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질 때, 업그레이드 전에 켜 둔 Universe 는 같은
 * 설정·켠 시각으로 켜진 채 디스패처에 잡히고, 켬은 켬 컬럼 하나에만 선다. 새 코드가 이미 쓴 값은 덮이지 않고, 읽을 수 없던
 * 값(옛 코드도 꺼짐으로 읽던 것)은 옮겨지지 않으며, 옛 칸은 지워지고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 사람의 항목 칸은
 * 그대로다.
 *
 * Rule: DL-A2
 */
class ProspectorSettingColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private ProspectorSettingColumnsMigration migration;
    @Autowired private ProspectorSettingsService settings;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseRepository universeRepository;

    private Long universeId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ProspectorSettingColumnsMigration.MARKER_ID);
        universeId = universeRepository.save(Universe.builder().name("prospector-setting-columns").build()).getUniverseId();
    }

    @Test
    void aUniverseTurnedOnBeforeTheUpgradeStaysOnWithItsMoment() {
        legacy(universeId, "{\"enabled\":true,\"scope\":[\"ALL\"],\"schedule\":{\"mode\":\"AT_TIME\",\"at\":\"02:00\"},"
                + "\"modelChoices\":[\"model-a\"],\"enabledAt\":\"2026-11-20T09:15:30\"}");
        textStoreService.write(TextStoreEntityType.PROSPECTOR, "u:pst_user1", "overlay", "{}");

        assertThat(migration.migrate()).isEqualTo(1);

        UniverseDefault read = settings.readDefault(universeId);
        assertThat(read.enabled()).isTrue();
        assertThat(read.scope()).containsExactly(ReadScope.ALL);
        assertThat(read.modelChoices()).containsExactly("model-a");
        assertThat(read.enabledAt()).isEqualTo(LocalDateTime.of(2026, 11, 20, 9, 15, 30));
        assertThat(settings.enabledUniverses()).containsKey(universeId);
        assertThat(universeConfigRepository.findById(universeId).orElseThrow().getProspectorSettings())
                .doesNotContain("enabled\"");
        assertLegacyGone(universeId);
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, "u:pst_user1", "overlay")).isTrue();
        assertThat(startupCorrections.existsById(ProspectorSettingColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aDefaultNewCodeAlreadyWroteIsNotOverwrittenAndAFinishedRunReadsNothing() {
        Long late = universeRepository.save(Universe.builder().name("prospector-setting-late").build()).getUniverseId();
        universeConfigRepository.save(UniverseConfig.builder().universeId(universeId).prospectorEnabled(false)
                .prospectorSettings(ProspectorSettingsService.settingsJson(UniverseDefault.OFF)).build());
        legacy(universeId, "{\"enabled\":true}");

        migration.run(null);
        assertLegacyGone(universeId);
        legacy(late, "{\"enabled\":true}");
        migration.run(null);

        assertThat(settings.readDefault(universeId).enabled()).isFalse();
        assertThat(settings.hasUniverseEntry(late)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, String.valueOf(late), "default")).isTrue();
    }

    @Test
    void anUnreadableDefaultIsDroppedNotMoved() {
        legacy(universeId, "not-json");

        assertThat(migration.migrate()).isZero();

        assertThat(settings.hasUniverseEntry(universeId)).isFalse();
        assertLegacyGone(universeId);
    }

    private void legacy(Long id, String json) {
        textStoreService.write(TextStoreEntityType.PROSPECTOR, String.valueOf(id), "default", json);
    }

    private void assertLegacyGone(Long id) {
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, String.valueOf(id), "default")).isFalse();
    }
}
