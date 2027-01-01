package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — <b>미판정 Suggestion 만 묻는 조회는 판정 끝난 것을 돌려주지 않고, 짝 필드가 생기기 전에 쓴 목록에서도
 * 같은 값을 돌려준다.</b>
 */
class SuggestionStorePendingIndexTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9101L;

    @Autowired private SuggestionStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SuggestionTurnRepository turnRepository;

    private static Suggestion suggestion(Source source, String workflowId, Status status) {
        return new Suggestion(source, 0, UNIVERSE, workflowId, "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), status,
                null, null, null, null, LocalDateTime.now());
    }

    @Test
    void aJudgedSuggestionLeavesThePendingList() {
        Suggestion kept = store.append(suggestion(Source.SQL_AGENT, "wf-1", Status.PENDING));
        Suggestion judged = store.append(suggestion(Source.SQL_AGENT, "wf-1", Status.PENDING));
        store.replace(new Suggestion(judged.source(), judged.index(), judged.universeId(), judged.workflowId(),
                judged.userId(), judged.tool(), judged.arguments(), judged.place(), judged.reason(), judged.said(),
                judged.context(), Status.DISMISSED, "사유", "op", LocalDateTime.now(), null, judged.createdAt()));

        assertThat(store.listPending(UNIVERSE)).extracting(Suggestion::id).containsExactly(kept.id());
        assertThat(store.listUniverse(UNIVERSE)).hasSize(2);
    }

    @Test
    void aListWrittenBeforeThePendingFieldIsStillFound() throws Exception {
        List<Suggestion> legacy = List.of(
                suggestion(Source.SQL_AGENT, "wf-old", Status.PENDING),
                suggestion(Source.SQL_AGENT, "wf-old", Status.APPLIED));
        textStoreService.write(TextStoreEntityType.SUGGESTION, SuggestionStore.entityId(UNIVERSE, "wf-old"),
                Source.SQL_AGENT.name(), objectMapper.writeValueAsString(legacy));
        turnRepository.insert(UNIVERSE, "wf-old");

        assertThat(store.listPending(UNIVERSE)).extracting(Suggestion::status).containsExactly(Status.PENDING);

        // 같은 turn 에 다른 출처가 새로 쓰여도, 짝 없던 옛 목록의 미판정은 사라지지 않는다.
        store.append(suggestion(Source.PROSPECTOR, "wf-old", Status.PENDING));

        assertThat(store.listPending(UNIVERSE)).extracting(Suggestion::source)
                .containsExactlyInAnyOrder(Source.SQL_AGENT, Source.PROSPECTOR);
    }
}
