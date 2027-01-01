package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.issue.AnswerBranchService;

/**
 * Purpose: invariant — 사람의 답을 agent 가 고쳐 온 Branch 가 text_store 칸에서 Universe·사람마다의 행으로 옮겨질 때,
 * 업그레이드 전의 기억은 같은 Branch 로 이어진다. 새 코드가 이미 쓴 행은 덮이지 않고, 읽을 수 없던 칸(옛 코드도 없는 것으로
 * 읽던 것)은 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다. 같은 SURVEY 의 옛 Universe 칸은 건드리지 않는다.
 *
 * Rule: DL-A2
 */
class AnswerBranchPointerTableMigrationTest extends BaseIntegrationTest {

    @Autowired private AnswerBranchPointerTableMigration migration;
    @Autowired private AnswerBranchService answerBranches;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(AnswerBranchPointerTableMigration.MARKER_ID);
    }

    @Test
    void aStoredBranchKeepsItsVersion() {
        legacy("81:abm_user1", "501");
        textStoreService.write(TextStoreEntityType.SURVEY, "81", "settings", "{}");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(answerBranches.remembered(81L, "abm_user1")).isEqualTo(501L);
        assertLegacyGone("81:abm_user1");
        assertThat(textStoreService.exists(TextStoreEntityType.SURVEY, "81", "settings")).isTrue();
        assertThat(startupCorrections.existsById(AnswerBranchPointerTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aBranchNewCodeAlreadyWroteIsNotOverwritten() {
        answerBranches.remember(81L, "abm_user2", 900L);
        legacy("81:abm_user2", "501");

        assertThat(migration.migrate()).isZero();

        assertThat(answerBranches.remembered(81L, "abm_user2")).isEqualTo(900L);
        assertLegacyGone("81:abm_user2");
    }

    @Test
    void anUnreadableValueIsDroppedNotMoved() {
        legacy("81:abm_user3", "not-a-number");

        assertThat(migration.migrate()).isZero();

        assertThat(answerBranches.remembered(81L, "abm_user3")).isNull();
        assertThat(answerBranches.rememberedCount(81L)).isZero();
        assertLegacyGone("81:abm_user3");
    }

    @Test
    void aUserIdWithAColonKeepsAllOfIt() {
        legacy("82:abm:user4", "502");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(answerBranches.remembered(82L, "abm:user4")).isEqualTo(502L);
    }

    private void legacy(String key, String value) {
        textStoreService.write(TextStoreEntityType.SURVEY, key, AnswerBranchPointerTableMigration.LEGACY_FIELD, value);
    }

    private void assertLegacyGone(String key) {
        assertThat(textStoreService.exists(TextStoreEntityType.SURVEY, key,
                AnswerBranchPointerTableMigration.LEGACY_FIELD)).isFalse();
    }
}
