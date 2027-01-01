package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Purpose: property — <b>그 사이 쓰기가 없으면 Suggestion 화면을 몇 번 열어도 Universe 의 큐는 한 번만 읽고 푼다.</b> 큐가
 * 쌓일수록 화면 한 번의 값이 커지지 않게 하는 상한이다.
 */
class TheSuggestionQueueIsReadOnceUntilItChangesTest {

    private static final Long UNIVERSE = 7L;

    private TextStoreService textStore;
    private UniverseConfigRepository universeConfigs;
    private SuggestionStore store;

    @BeforeEach
    void setUp() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        textStore = mock(TextStoreService.class);
        universeConfigs = mock(UniverseConfigRepository.class);
        SuggestionTurnRepository turns = mock(SuggestionTurnRepository.class);
        store = new SuggestionStore(textStore, turns, universeConfigs, objectMapper, mock(NamedLock.class),
                mock(LeaseService.class));
        Suggestion one = new Suggestion(Source.PROSPECTOR, 0, UNIVERSE, "wf-1", "u1", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
                null, null, null, null, LocalDateTime.of(2026, 11, 14, 9, 0));
        when(turns.workflowIdsOf(UNIVERSE)).thenReturn(List.of("wf-1"));
        when(textStore.readBatchMultiField(eq(TextStoreEntityType.SUGGESTION), anyList(), anyList()))
                .thenReturn(Map.of("7:wf-1", Map.of(Source.PROSPECTOR.name(),
                        objectMapper.writeValueAsString(List.of(one)))));
    }

    @Test
    void repeatedLoadsWithoutAWriteReadTheQueueOnce() {
        stamp("s1");
        for (int i = 0; i < 5; i++) {
            assertThat(store.listUniverse(UNIVERSE)).hasSize(1);
        }
        verify(textStore, times(1)).readBatchMultiField(eq(TextStoreEntityType.SUGGESTION), anyList(), anyList());

        stamp("s2");
        store.listUniverse(UNIVERSE);
        store.listUniverse(UNIVERSE);
        verify(textStore, times(2)).readBatchMultiField(eq(TextStoreEntityType.SUGGESTION), anyList(), anyList());
    }

    @Test
    void aQueueWithoutAStampIsReadEveryTime() {
        stamp(null);
        store.listUniverse(UNIVERSE);
        store.listUniverse(UNIVERSE);
        verify(textStore, times(2)).readBatchMultiField(eq(TextStoreEntityType.SUGGESTION), anyList(), anyList());
    }

    private void stamp(String value) {
        when(universeConfigs.findById(UNIVERSE)).thenReturn(
                Optional.of(UniverseConfig.builder().universeId(UNIVERSE).suggestionQueueStamp(value).build()));
    }
}
