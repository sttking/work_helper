package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.suggestion.SuggestionStore;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Universe 의 Suggestion 큐가 text_store 를 Universe 접두로 훑지 않고 자기 표로 turn 을 찾게 바뀔 때, 배포에 남아
 * 있던 목록은 기동 한 번으로 그 Universe 의 큐에 그대로 보이고, 옛 큐 도장 칸은 남지 않는다. 표에 없는 목록(옮기지 못했거나 옮기기
 * 전)도 Universe 를 지우면 함께 지워진다.
 *
 * Rule: DL-I20
 */
class SuggestionTurnTableMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9_103L;

    @Autowired private SuggestionTurnTableMigration migration;
    @Autowired private SuggestionStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SuggestionTurnTableMigration.MARKER_ID);
    }

    @Test
    void aListTheTurnTableDoesNotKnowLeavesWithItsUniverse() {
        textStoreService.write(TextStoreEntityType.SUGGESTION, UNIVERSE + ":wf-unlisted", Source.PROSPECTOR.name(), "[]");

        store.deleteUniverse(UNIVERSE);

        assertThat(textStoreService.exists(TextStoreEntityType.SUGGESTION, UNIVERSE + ":wf-unlisted",
                Source.PROSPECTOR.name())).isFalse();
    }

    @Test
    void aStoredListShowsInItsUniversesQueue_andTheOldStampIsGone() throws Exception {
        Suggestion stored = new Suggestion(Source.PROSPECTOR, 0, UNIVERSE, "wf-old", "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
                null, null, null, null, LocalDateTime.now());
        textStoreService.write(TextStoreEntityType.SUGGESTION, UNIVERSE + ":wf-old", Source.PROSPECTOR.name(),
                objectMapper.writeValueAsString(List.of(stored)));
        textStoreService.write(TextStoreEntityType.SUGGESTION, String.valueOf(UNIVERSE),
                SuggestionTurnTableMigration.LEGACY_STAMP_FIELD, "stamp-1");
        assertThat(store.listUniverse(UNIVERSE)).isEmpty();

        migration.run(null);

        assertThat(store.listUniverse(UNIVERSE)).extracting(Suggestion::workflowId).containsExactly("wf-old");
        assertThat(store.listPending(UNIVERSE)).extracting(Suggestion::workflowId).containsExactly("wf-old");
        assertThat(textStoreService.exists(TextStoreEntityType.SUGGESTION, String.valueOf(UNIVERSE),
                SuggestionTurnTableMigration.LEGACY_STAMP_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(SuggestionTurnTableMigration.MARKER_ID)).isTrue();
    }
}
