package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 계정 행 없이 id 만 남아 있던 옛 묘비도 새 버전에서 그 id 를 계속 막는다. 기동 변환이 지운 계정의 행을
 * 세우고, 그 행은 사용자 목록에 섞이지 않으며, 그 id 로 다시 선 계정은 덮지 않는다.
 *
 * Rule: AR-I16
 */
class DeletedUserIdConversionTest extends BaseIntegrationTest {

    @Autowired private DeletedUserIdConversion conversion;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UserRepository userRepository;
    @Autowired private DeletedUserIdService deletedUserIds;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(DeletedUserIdConversion.MARKER_ID);
    }

    private void legacyTombstone(String userId, String deletedAt) {
        textStoreService.write(TextStoreEntityType.DELETED_USER_ID, userId, DeletedUserIdConversion.LEGACY_FIELD,
                deletedAt);
    }

    @Test
    void anOldTombstoneBecomesADeletedRowThatStaysOutOfLists() {
        legacyTombstone("conv-gone", "2026-01-02T03:04:05Z");
        legacyTombstone("conv-garbled", "not a time");

        conversion.run(null);

        User row = userRepository.findById("conv-gone").orElseThrow();
        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getUserPwd()).isEmpty();
        assertThat(row.getUniverseId()).isNull();
        assertThat(userRepository.findById("conv-garbled").orElseThrow().isDeleted())
                .as("읽지 못하는 시각이어도 막는 것이 요점이다").isTrue();
        assertThat(deletedUserIds.isBlocked("conv-gone")).isTrue();
        assertThat(userRepository.findLive("conv-gone")).isEmpty();
        assertThat(userRepository.findAllLive()).extracting(User::getUserId).doesNotContain("conv-gone", "conv-garbled");
        assertThat(userRepository.findLiveUnassigned()).extracting(User::getUserId)
                .doesNotContain("conv-gone", "conv-garbled");
        assertThat(startupCorrections.existsById(DeletedUserIdConversion.MARKER_ID)).isTrue();
    }

    @Test
    void anAccountStandingOnTheIdAgainIsLeftAlone() {
        userRepository.saveAndFlush(User.builder().userId("conv-back").userPwd("pw").userNm("다시 선 사람").build());
        legacyTombstone("conv-back", "2026-01-02T03:04:05Z");

        conversion.run(null);

        User row = userRepository.findLive("conv-back").orElseThrow();
        assertThat(row.getUserNm()).isEqualTo("다시 선 사람");
        assertThat(row.getUserPwd()).isEqualTo("pw");
    }

    @Test
    void afterTheMarkerNothingIsReadAgain() {
        conversion.run(null);
        legacyTombstone("conv-late", "2026-01-02T03:04:05Z");

        conversion.run(null);

        assertThat(userRepository.findById("conv-late")).isEmpty();
    }
}
