package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.branchcontext.QuviBotBranchPointerStore;

/**
 * Purpose: invariant — 콘솔 대화 채널의 Branch 포인터가 text_store 두 칸에서 사람·Universe 마다의 행으로 옮겨질 때, 업그레이드 전의
 * 포인터는 같은 Branch 와 같은 마지막 활동 시각으로 이어진다. 새 코드가 이미 쓴 행은 덮이지 않고, 시각이 없던 포인터(옛 코드도 만료로
 * 읽던 것)는 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다. MCP 채널의 포인터는 그대로다.
 *
 * Rule: DL-A2
 */
class QuviBotBranchPointerTableMigrationTest extends BaseIntegrationTest {

    @Autowired private QuviBotBranchPointerTableMigration migration;
    @Autowired private QuviBotBranchPointerStore pointerStore;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(QuviBotBranchPointerTableMigration.MARKER_ID);
    }

    @Test
    void aStoredPointerKeepsItsBranchAndTime() {
        long touchedAt = Instant.parse("2026-11-26T01:30:00Z").toEpochMilli();
        legacy("quvibot:bpm_user1:7", "501", Long.toString(touchedAt));
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "mcp:bpm_user1:7", "activeBranch", "777");

        assertThat(migration.migrate()).isEqualTo(1);

        QuviBotBranchPointer pointer = pointerStore.load("bpm_user1", 7L).orElseThrow();
        assertThat(pointer.getVersionId()).isEqualTo(501L);
        assertThat(pointer.getTouchedAt())
                .isEqualTo(LocalDateTime.ofInstant(Instant.ofEpochMilli(touchedAt), ZoneId.systemDefault()));
        assertLegacyGone("quvibot:bpm_user1:7");
        assertThat(textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, "mcp:bpm_user1:7", "activeBranch"))
                .as("MCP 채널의 포인터는 text_store 에 남는다").isEqualTo("777");
        assertThat(startupCorrections.existsById(QuviBotBranchPointerTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aPointerNewCodeAlreadyWroteIsNotOverwritten() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 26, 10, 0);
        pointerStore.point("bpm_user2", 7L, 900L, now);
        legacy("quvibot:bpm_user2:7", "501", "1000");

        assertThat(migration.migrate()).isZero();

        QuviBotBranchPointer pointer = pointerStore.load("bpm_user2", 7L).orElseThrow();
        assertThat(pointer.getVersionId()).isEqualTo(900L);
        assertThat(pointer.getTouchedAt()).isEqualTo(now);
        assertLegacyGone("quvibot:bpm_user2:7");
    }

    @Test
    void aPointerWithoutATimeIsDroppedNotMoved() {
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "quvibot:bpm_user3:7", "activeBranch", "501");

        assertThat(migration.migrate()).isZero();

        assertThat(pointerStore.load("bpm_user3", 7L)).isEmpty();
        assertLegacyGone("quvibot:bpm_user3:7");
    }

    private void legacy(String key, String versionId, String touchedAtMillis) {
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, key,
                QuviBotBranchPointerTableMigration.LEGACY_BRANCH_FIELD, versionId);
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, key,
                QuviBotBranchPointerTableMigration.LEGACY_TOUCHED_AT_FIELD, touchedAtMillis);
    }

    private void assertLegacyGone(String key) {
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, key,
                QuviBotBranchPointerTableMigration.LEGACY_BRANCH_FIELD)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, key,
                QuviBotBranchPointerTableMigration.LEGACY_TOUCHED_AT_FIELD)).isFalse();
    }
}
