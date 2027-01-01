package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.util.JsonMappers;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 채팅 화면 문구가 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질 때, 기동 한 번으로 같은 자리에 같은 문구가
 * 서고 옛 칸은 남지 않는다. 새 코드가 먼저 쓴 문구는 덮이지 않고, 컬럼보다 긴 문구는 옮겨지지 않은 채 옛 칸에 남으며, 끝 표시가 선
 * 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ChatScreenTextColumnsMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private ChatScreenTextColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseConfigService universeConfigService;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ChatScreenTextColumnsMigration.MARKER_ID);
    }

    @Test
    void storedTextsLandOnTheUniverseRow_newerTextsStay_andTooLongTextsStayBehind() throws Exception {
        Long universeId = universeIdFor(1);
        String key = String.valueOf(universeId);
        universeConfigService.writeScreenTexts(universeId,
                JsonMappers.DEFAULT.readTree("{\"chatInputPlaceholderKo\":\"예: 이번 달 수주\"}"));
        String tooLong = "가".repeat(200);
        textStoreService.write(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "emptyHeading.ko", "영업 데이터에 물어보세요");
        textStoreService.write(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "inputPlaceholder.ko", "옛 안내");
        textStoreService.write(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "footnote.en", tooLong);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigService.screenTexts(universeId)).containsOnly(
                entry("emptyHeading.ko", "영업 데이터에 물어보세요"),
                entry("inputPlaceholder.ko", "예: 이번 달 수주"));
        assertThat(textStoreService.exists(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "emptyHeading.ko")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "inputPlaceholder.ko")).isFalse();
        assertThat(textStoreService.read(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "footnote.en")).isEqualTo(tooLong);
        assertThat(startupCorrections.existsById(ChatScreenTextColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        Long universeId = universeIdFor(1);
        String key = String.valueOf(universeId);

        migration.run(null);
        textStoreService.write(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "footnote.ko", "늦은 안내");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigService.screenTexts(universeId)).doesNotContainKey("footnote.ko");
        assertThat(textStoreService.exists(TextStoreEntityType.CHAT_SCREEN_TEXT, key, "footnote.ko")).isTrue();
    }
}
