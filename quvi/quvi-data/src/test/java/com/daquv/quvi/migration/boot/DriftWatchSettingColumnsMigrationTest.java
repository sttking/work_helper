package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.drift.DriftWatchSettings;
import com.daquv.quvi.service.sl.drift.DriftWatchStore;

/**
 * Purpose: invariant — Universe 의 Drift Watch 설정이 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질 때, 업그레이드 전에 켜 둔 Universe 는 뺀
 * DB Source·켠 시각 그대로 켜진 채 디스패처에 잡힌다. 새 코드가 이미 쓴 값은 덮이지 않고, 읽을 수 없던 값(옛 코드도 꺼짐으로 읽던
 * 것)은 옮겨지지 않으며, 옛 칸은 지워지고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 감지 결과 칸은 그대로다.
 *
 * Rule: DL-A2
 */
class DriftWatchSettingColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private DriftWatchSettingColumnsMigration migration;
    @Autowired private DriftWatchStore store;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseRepository universeRepository;

    private Long universeId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DriftWatchSettingColumnsMigration.MARKER_ID);
        universeId = universeRepository.save(Universe.builder().name("drift-watch-setting-columns").build()).getUniverseId();
    }

    @Test
    void aUniverseTurnedOnBeforeTheUpgradeStaysOnWithItsExclusions() {
        legacy("{\"enabled\":true,\"disabledSources\":[7,9],\"turnedOnAt\":\"2026-11-20T09:15:30\"}");
        textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), "state", "{}");

        assertThat(migration.migrate()).isEqualTo(1);

        DriftWatchSettings read = store.settings(universeId);
        assertThat(read.enabled()).isTrue();
        assertThat(read.disabledSources()).containsExactly(7L, 9L);
        assertThat(read.turnedOnAt()).isEqualTo(LocalDateTime.of(2026, 11, 20, 9, 15, 30));
        assertThat(store.enabledUniverses()).containsKey(universeId);
        assertLegacyGone();
        assertThat(textStoreService.exists(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), "state"))
                .isTrue();
        assertThat(startupCorrections.existsById(DriftWatchSettingColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void settingsNewCodeAlreadyWroteAreNotOverwrittenAndAFinishedRunReadsNothing() {
        Long late = universeRepository.save(Universe.builder().name("drift-watch-setting-late").build()).getUniverseId();
        universeConfigRepository.save(UniverseConfig.builder().universeId(universeId).driftWatchEnabled(false).build());
        legacy("{\"enabled\":true}");

        migration.run(null);
        assertLegacyGone();
        textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(late), "settings", "{\"enabled\":true}");
        migration.run(null);

        assertThat(store.settings(universeId).enabled()).isFalse();
        assertThat(store.enabledUniverses()).doesNotContainKey(late);
        assertThat(textStoreService.exists(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(late), "settings")).isTrue();
    }

    @Test
    void unreadableSettingsAreDroppedNotMoved() {
        legacy("not-json");

        assertThat(migration.migrate()).isZero();

        assertThat(store.enabledUniverses()).doesNotContainKey(universeId);
        assertLegacyGone();
    }

    private void legacy(String json) {
        textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), "settings", json);
    }

    private void assertLegacyGone() {
        assertThat(textStoreService.exists(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(universeId), "settings"))
                .isFalse();
    }
}
