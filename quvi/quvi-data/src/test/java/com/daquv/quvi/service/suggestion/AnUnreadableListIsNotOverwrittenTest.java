package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — <b>읽지 못한 Suggestion 목록 위에는 덧붙이지도 판정을 쓰지도 않는다 — 그 목록의 후보와 판정은 그대로
 * 남는다.</b>
 *
 * Rule: SG-A4
 */
class AnUnreadableListIsNotOverwrittenTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9103L;
    private static final String WORKFLOW = "wf-broken";

    @Autowired private SuggestionStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;

    private String stored;

    private static Suggestion suggestion(Status status) {
        return new Suggestion(Source.SQL_AGENT, 0, UNIVERSE, WORKFLOW, "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), status,
                null, null, null, null, LocalDateTime.now());
    }

    @BeforeEach
    void storeAListThatCannotBeRead() throws Exception {
        String whole = objectMapper.writeValueAsString(
                List.of(suggestion(Status.DISMISSED), suggestion(Status.PENDING)));
        stored = whole.substring(0, whole.length() - 5);
        textStoreService.write(TextStoreEntityType.SUGGESTION, SuggestionStore.entityId(UNIVERSE, WORKFLOW),
                Source.SQL_AGENT.name(), stored);
    }

    @Test
    void appendingRefusesAndLeavesTheListAsItWas() {
        assertThatThrownBy(() -> store.append(suggestion(Status.PENDING))).isInstanceOf(IllegalStateException.class);

        assertThat(storedList()).isEqualTo(stored);
    }

    @Test
    void judgingRefusesAndLeavesTheListAsItWas() {
        Suggestion judged = suggestion(Status.PENDING)
                .resolved(Status.DISMISSED, "op", LocalDateTime.now(), "사유", null);

        assertThatThrownBy(() -> store.replace(judged)).isInstanceOf(IllegalStateException.class);

        assertThat(storedList()).isEqualTo(stored);
    }

    @Test
    void anotherSourceOfTheSameTurnIsStillWritten() {
        store.append(new Suggestion(Source.PROSPECTOR, 0, UNIVERSE, WORKFLOW, "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
                null, null, null, null, LocalDateTime.now()));

        assertThat(store.listTurn(UNIVERSE, WORKFLOW)).extracting(Suggestion::source)
                .containsExactly(Source.PROSPECTOR);
        assertThat(storedList()).isEqualTo(stored);
    }

    private String storedList() {
        return textStoreService.read(TextStoreEntityType.SUGGESTION, SuggestionStore.entityId(UNIVERSE, WORKFLOW),
                Source.SQL_AGENT.name());
    }
}
