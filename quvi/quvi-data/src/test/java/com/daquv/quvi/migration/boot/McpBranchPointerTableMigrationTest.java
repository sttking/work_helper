package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.branchcontext.McpBranchPointerStore;

/**
 * Purpose: invariant — MCP 채널의 Branch 포인터가 text_store 칸에서 사람·Universe 마다의 행으로 옮겨질 때, 업그레이드 전의 포인터는
 * 같은 Branch 로 이어진다. 새 코드가 이미 쓴 행은 덮이지 않고, 읽을 수 없던 칸은 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다.
 * session 과 콘솔 대화 채널의 칸은 그대로다.
 *
 * Rule: DL-A2
 */
class McpBranchPointerTableMigrationTest extends BaseIntegrationTest {

    @Autowired private McpBranchPointerTableMigration migration;
    @Autowired private McpBranchPointerStore pointerStore;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(McpBranchPointerTableMigration.MARKER_ID);
    }

    @Test
    void aStoredPointerKeepsItsBranch() {
        legacy("mcp:mbpm_user1:7", "501");
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "quvibot:mbpm_user1:7", "activeBranch", "777");
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "mcp:mbpm_odd", "activeBranch", "888");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(pointerStore.load("mbpm_user1", 7L)).isEqualTo(501L);
        assertLegacyGone("mcp:mbpm_user1:7");
        assertThat(textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, "quvibot:mbpm_user1:7", "activeBranch"))
                .as("콘솔 대화 채널의 칸은 이 변환의 것이 아니다").isEqualTo("777");
        assertThat(textStoreService.read(TextStoreEntityType.QUVIBOT_SESSION, "mcp:mbpm_odd", "activeBranch"))
                .as("포인터 키 모양이 아닌 session 은 그대로다").isEqualTo("888");
        assertThat(startupCorrections.existsById(McpBranchPointerTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aPointerNewCodeAlreadyWroteIsNotOverwritten() {
        pointerStore.point("mbpm_user2", 7L, 900L);
        legacy("mcp:mbpm_user2:7", "501");

        assertThat(migration.migrate()).isZero();

        assertThat(pointerStore.load("mbpm_user2", 7L)).isEqualTo(900L);
        assertLegacyGone("mcp:mbpm_user2:7");
    }

    @Test
    void anUnreadablePointerIsDroppedNotMoved() {
        legacy("mcp:mbpm_user3:7", "not-a-number");

        assertThat(migration.migrate()).isZero();

        assertThat(pointerStore.load("mbpm_user3", 7L)).isNull();
        assertLegacyGone("mcp:mbpm_user3:7");
    }

    private void legacy(String key, String versionId) {
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, key,
                McpBranchPointerTableMigration.LEGACY_BRANCH_FIELD, versionId);
    }

    private void assertLegacyGone(String key) {
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, key,
                McpBranchPointerTableMigration.LEGACY_BRANCH_FIELD)).isFalse();
    }
}
