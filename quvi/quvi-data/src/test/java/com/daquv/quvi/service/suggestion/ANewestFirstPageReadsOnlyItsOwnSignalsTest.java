package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.signal.SignalPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — <b>최신순 한 쪽은 그 쪽에 든 새 Eval Case 의 신호만 읽는다.</b> 걸러진 전 건의 신호를 읽는 것은
 * 신호 무게로 동점을 가르는 같은 자리 순뿐이다. 판정 끝난 Suggestion 이 쌓여도 최신순 한 쪽의 조회는 쪽 크기를 넘지 않는다.
 */
class ANewestFirstPageReadsOnlyItsOwnSignalsTest {

    private static final Long UNIVERSE = 1L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 23, 10, 0);

    private final Set<String> asked = new HashSet<>();
    private SuggestionReviewService service;

    @BeforeEach
    void setUp() {
        SuggestionStore store = mock(SuggestionStore.class);
        List<Suggestion> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) all.add(evalCase("wf-" + i, NOW.minusHours(i)));
        when(store.listUniverse(UNIVERSE)).thenReturn(all);
        SignalEventRepository ledger = mock(SignalEventRepository.class);
        when(ledger.findByWorkflowIdIn(any())).thenAnswer(inv -> {
            Collection<String> ids = inv.getArgument(0);
            asked.addAll(ids);
            return ids.stream().map(id -> new SignalEvent(SignalKind.SAVED_SQL, id, UNIVERSE, "someone")).toList();
        });
        service = new SuggestionReviewService(store, ledger, new SignalPolicy());
    }

    @Test
    void newestFirstReadsTheSignalsOfThePageOnly() {
        Page<SuggestionItemDto> page = list(SuggestionReviewService.Sort.RECENT, 1);

        assertThat(page.getContent()).extracting(SuggestionItemDto::workflowId).containsExactly("wf-2", "wf-3");
        assertThat(page.getTotalElements()).isEqualTo(6);
        assertThat(asked).containsExactlyInAnyOrder("wf-2", "wf-3");
        assertThat(page.getContent()).allSatisfy(row -> assertThat(row.signals())
                .containsExactly(new SuggestionItemDto.SignalCount(SignalKind.SAVED_SQL, 1)));
    }

    @Test
    void sameTargetReadsEveryShownEvalCase_becauseSignalsBreakItsTies() {
        Page<SuggestionItemDto> page = list(SuggestionReviewService.Sort.SAME_TARGET, 1);

        assertThat(page.getContent()).hasSize(2);
        assertThat(asked).hasSize(6);
    }

    private Page<SuggestionItemDto> list(SuggestionReviewService.Sort sort, int page) {
        return service.list(UNIVERSE,
                new SuggestionReviewService.Filter(Suggestion.Status.PENDING, null, null, null, null),
                SuggestionReviewService.Grouping.ANY, sort, page, 2);
    }

    private static Suggestion evalCase(String workflowId, LocalDateTime at) {
        return new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, workflowId, "u-" + workflowId,
                "SuggestAddEvalCase", Map.of("question", "Q " + workflowId, "goldSql", "SELECT 1"), "Q " + workflowId,
                "조건이 정해졌다", null, List.of(), Suggestion.Status.PENDING, null, null, null, null, at);
    }
}
