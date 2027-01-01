package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionSettingService;

/**
 * Purpose: invariant — Semantic Layer Version 의 설정이 text_store 칸에서 Version 행의 컬럼으로 옮겨질 때, 기동 한 번으로 저장된 글자
 * 그대로(읽을 수 없는 칸도) 그 Version 에 서고 옛 칸은 남지 않는다. 옛 키를 고치는 앞 보정이 아직 못 고친 옛 키는 옮기면서 새 키로
 * 선다. 새 코드가 먼저 쓴 설정은 덮이지 않고, 컬럼보다 긴 설정은 옮겨지지 않은 채 옛 칸에 남아 그 Version 은 제품 기본값으로 읽히며,
 * 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class VersionSettingColumnMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private VersionSettingColumnMigration migration;
    @Autowired private VersionSettingService versionSettingService;
    @Autowired private SlVersionService versionService;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(VersionSettingColumnMigration.MARKER_ID);
    }

    @Test
    void storedSettingsLandOnTheirVersion_oldKeysUnderTheirNewName_andTooLongOnesStayBehind() {
        Long universeId = universeIdFor(1);
        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        Long broken = branch(universeId);
        Long oldKey = branch(universeId);
        Long tooLong = branch(universeId);
        String unreadable = "{\"effortPresetDefault\":\"low\",\"expressionTopK\":";
        String oversized = "{\"effortPresetDefault\":\"" + "m".repeat(VersionSettingService.MAX_JSON_BYTES) + "\"}";
        old(main, "{\"expressionTopK\":7}");
        old(broken, unreadable);
        old(oldKey, "{\"modelTopK\":4}");
        old(tooLong, oversized);

        migration.run(null);

        assertThat(versionSettingService.snapshot(main)).containsEntry("expressionTopK", "7");
        assertThat(layerVersionRepository.settingsOf(broken)).isEqualTo(unreadable);
        assertThat(versionSettingService.snapshot(oldKey)).containsEntry("tableTopK", "4");
        assertThat(layerVersionRepository.settingsOf(oldKey)).doesNotContain("modelTopK");
        assertThat(versionSettingService.read(tooLong)).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.VERSION_SETTING, String.valueOf(tooLong),
                VersionSettingService.LEGACY_FIELD)).isEqualTo(oversized);
        for (Long moved : new Long[] {main, broken, oldKey}) {
            assertThat(textStoreService.exists(TextStoreEntityType.VERSION_SETTING, String.valueOf(moved),
                    VersionSettingService.LEGACY_FIELD)).isFalse();
        }
        assertThat(startupCorrections.existsById(VersionSettingColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void settingsTheNewCodeAlreadyWroteAreKeptAndAFinishedRunReadsNothing() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        Long written = branch(universeId);
        Long late = branch(universeId);
        layerVersionRepository.writeSettings(written, "{\"tableTopK\":3}");
        old(written, "{\"tableTopK\":9}");

        migration.run(null);
        old(late, "{\"tableTopK\":5}");
        migration.run(null);

        assertThat(versionSettingService.snapshot(written)).containsEntry("tableTopK", "3");
        assertThat(layerVersionRepository.settingsOf(late)).isNull();
        assertThat(textStoreService.exists(TextStoreEntityType.VERSION_SETTING, String.valueOf(late),
                VersionSettingService.LEGACY_FIELD)).isTrue();
    }

    private Long branch(Long universeId) {
        return versionService.createBranchForUniverse(universeId, "vs-" + UUID.randomUUID().toString().substring(0, 8),
                "v", "tester").getVersionId();
    }

    private void old(Long versionId, String json) {
        textStoreService.write(TextStoreEntityType.VERSION_SETTING, String.valueOf(versionId),
                VersionSettingService.LEGACY_FIELD, json);
    }
}
