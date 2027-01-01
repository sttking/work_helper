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
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — <b>Universe 의 큐를 한 번 읽어 둔 뒤에도, 그 뒤의 추가·판정·삭제는 — 다른 instance 가 한 것까지 — 다음
 * 큐 읽기에 보인다.</b>
 */
class AQueueReadSeesEveryWriteTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9102L;

    @Autowired private SuggestionStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private NamedLock namedLock;
    @Autowired private LeaseService leaseService;
    @Autowired private SuggestionTurnRepository turnRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;

    private static Suggestion suggestion(String workflowId) {
        return new Suggestion(Source.SQL_AGENT, 0, UNIVERSE, workflowId, "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
                null, null, null, null, LocalDateTime.now());
    }

    @Test
    void writesAfterARead_onThisInstanceOrAnother_areSeen() {
        Suggestion first = store.append(suggestion("wf-1"));
        assertThat(store.listUniverse(UNIVERSE)).extracting(Suggestion::id).containsExactly(first.id());

        SuggestionStore otherInstance = new SuggestionStore(textStoreService, turnRepository, universeConfigRepository,
                objectMapper, namedLock, leaseService);
        Suggestion second = otherInstance.append(suggestion("wf-2"));
        assertThat(store.listUniverse(UNIVERSE)).extracting(Suggestion::id)
                .containsExactlyInAnyOrder(first.id(), second.id());

        otherInstance.replace(first.resolved(Status.DISMISSED, "op", LocalDateTime.now(), "사유", null));
        assertThat(store.listUniverse(UNIVERSE)).filteredOn(s -> s.id().equals(first.id()))
                .extracting(Suggestion::status).containsExactly(Status.DISMISSED);

        otherInstance.deleteUniverse(UNIVERSE);
        assertThat(store.listUniverse(UNIVERSE)).isEmpty();
    }
}
