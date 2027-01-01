package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Universe Admin 이 자기 turn 에 채운 Prospector 항목이 text_store 칸에서 계정 행의 컬럼으로 옮겨질 때, 업그레이드
 * 전에 채운 항목이 같은 값으로 그 사람의 turn 에 걸리고 옛 칸은 지워지며 끝 표시가 선다. 새 코드가 이미 쓴 항목은 덮이지 않고, 읽을 수
 * 없던 값과 계정이 없는 칸은 옮겨지지 않으며, 칸보다 긴 값은 옛 칸에 남고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ProspectorOverlayColumnMigrationTest extends BaseIntegrationTest {

    private static final String USER = "poc_user1";

    @Autowired private ProspectorOverlayColumnMigration migration;
    @Autowired private ProspectorSettingsService settings;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ProspectorOverlayColumnMigration.MARKER_ID);
        userRepository.saveAndFlush(User.builder().userId(USER).userPwd("pw").userNm(USER).build());
    }

    @Test
    void anOverlayFilledBeforeTheUpgradeStillAppliesToThatPerson() {
        legacy(USER, "{\"off\":true,\"scope\":[\"ALL\"],\"modelName\":\"model-a\"}");

        assertThat(migration.migrate()).isEqualTo(1);
        entityManager.flush();
        entityManager.clear();

        Overlay read = settings.readOverlay(USER);
        assertThat(read.off()).isTrue();
        assertThat(read.scope()).containsExactly(ReadScope.ALL);
        assertThat(read.modelName()).isEqualTo("model-a");
        assertThat(legacyExists(USER)).isFalse();
        assertThat(startupCorrections.existsById(ProspectorOverlayColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anOverlayTheNewCodeAlreadyWroteIsNotOverwrittenAndAFinishedRunReadsNothing() {
        settings.saveOverlay(USER, null, new Overlay(null, EnumSet.of(ReadScope.VOC), null, null, null));
        legacy(USER, "{\"off\":true}");

        migration.run(null);
        assertThat(legacyExists(USER)).isFalse();
        settings.saveOverlay(USER, null, Overlay.EMPTY);
        legacy(USER, "{\"off\":true}");
        migration.run(null);

        assertThat(settings.readOverlay(USER)).isEqualTo(Overlay.EMPTY);
        assertThat(legacyExists(USER)).isTrue();
    }

    @Test
    void anUnreadableOverlayAndOneWithoutAnAccountAreDroppedNotMoved() {
        legacy(USER, "not-json");
        legacy("poc_gone", "{\"off\":true}");

        assertThat(migration.migrate()).isZero();

        assertThat(userRepository.findById(USER).orElseThrow().getProspectorOverlay()).isNull();
        assertThat(legacyExists(USER)).isFalse();
        assertThat(legacyExists("poc_gone")).isFalse();
    }

    @Test
    void anOverlayLongerThanTheColumnStaysInItsOldCell() {
        legacy(USER, "{\"modelName\":\"" + "가".repeat(ProspectorSettingsService.MAX_OVERLAY_JSON_BYTES / 3) + "\"}");

        assertThat(migration.migrate()).isZero();

        assertThat(userRepository.findById(USER).orElseThrow().getProspectorOverlay()).isNull();
        assertThat(legacyExists(USER)).isTrue();
        assertThat(startupCorrections.existsById(ProspectorOverlayColumnMigration.MARKER_ID)).isTrue();
    }

    private void legacy(String userId, String json) {
        textStoreService.write(TextStoreEntityType.PROSPECTOR, "u:" + userId, "overlay", json);
    }

    private boolean legacyExists(String userId) {
        return textStoreService.exists(TextStoreEntityType.PROSPECTOR, "u:" + userId, "overlay");
    }
}
