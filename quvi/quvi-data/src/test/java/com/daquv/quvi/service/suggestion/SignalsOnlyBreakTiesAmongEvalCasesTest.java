package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.signal.SignalPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>원 turn 의 신호는 새 Eval Case Suggestion 사이에서만, 같은 대상 수가 같을 때만 순서를 가른다.</b> 같은
 * 대상을 가리킨 수를 넘어서지 못하고, 편집 Suggestion 에는 붙지 않으며(그 turn 의 답에 붙은 신호라 고칠 정의의 근거가 아니다),
 * 최신순에는 쓰이지 않는다. 종류로 거르는 것은 집합만 줄이고 순서를 바꾸지 않는다.
 *
 * Rule: SG-C2, SG-I17
 */
class SignalsOnlyBreakTiesAmongEvalCasesTest {

    private static final Long UNIVERSE = 1L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 26, 10, 0);

    private SuggestionReviewService service;

    @BeforeEach
    void setUp() {
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.listUniverse(UNIVERSE)).thenReturn(List.of(
                edit("wf-y1", "EditColumn", "Y", NOW.minusHours(5)),
                edit("wf-y2", "EditColumn", "Y", NOW.minusHours(6)),
                edit("wf-x", "EditExpression", "X", NOW.minusHours(2)),
                evalCase("wf-quiet", "Q1", NOW.minusHours(1)),
                evalCase("wf-saved", "Q2", NOW.minusHours(9))));
        SignalEventRepository ledger = mock(SignalEventRepository.class);
        when(ledger.findByWorkflowIdIn(any())).thenReturn(List.of(
                event(SignalKind.SAVED_SQL, "wf-saved"), event(SignalKind.SAVED_SQL, "wf-saved"),
                event(SignalKind.REPORT_DATASET_EDITED, "wf-x")));
        service = new SuggestionReviewService(store, ledger, new SignalPolicy());
    }

    @Test
    void aSignalLiftsAnEvalCaseOnlyWithinTheSameTargetCount() {
        List<SuggestionItemDto> rows = list(null, SuggestionReviewService.Sort.SAME_TARGET);

        assertThat(rows).extracting(SuggestionItemDto::workflowId)
                .containsExactly("wf-y1", "wf-y2", "wf-saved", "wf-quiet", "wf-x");
        assertThat(rows.get(2).signals()).containsExactly(new SuggestionItemDto.SignalCount(SignalKind.SAVED_SQL, 2));
    }

    @Test
    void anEditSuggestionCarriesNoSignal_evenWhenItsTurnHasOne() {
        SuggestionItemDto x = list(null, SuggestionReviewService.Sort.SAME_TARGET).stream()
                .filter(r -> r.workflowId().equals("wf-x")).findFirst().orElseThrow();

        assertThat(x.signals()).isEmpty();
        assertThat(x.kind()).isEqualTo(Suggestion.Kind.SEMANTIC_LAYER);
    }

    @Test
    void newestFirstIgnoresSignals() {
        assertThat(list(null, SuggestionReviewService.Sort.RECENT)).extracting(SuggestionItemDto::workflowId)
                .containsExactly("wf-quiet", "wf-x", "wf-y1", "wf-y2", "wf-saved");
    }

    @Test
    void filteringByKindNarrowsTheSetWithoutReordering() {
        assertThat(list(Suggestion.Kind.EVAL_CASE, SuggestionReviewService.Sort.SAME_TARGET))
                .extracting(SuggestionItemDto::workflowId)
                .containsExactly("wf-saved", "wf-quiet");
    }

    private List<SuggestionItemDto> list(Suggestion.Kind kind, SuggestionReviewService.Sort sort) {
        return service.list(UNIVERSE,
                new SuggestionReviewService.Filter(Suggestion.Status.PENDING, kind, null, null, null),
                SuggestionReviewService.Grouping.ANY, sort, 0, 20).getContent();
    }

    private static Suggestion edit(String workflowId, String tool, String place, LocalDateTime at) {
        return new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, workflowId, "u-" + workflowId, tool,
                Map.of(), place, "사용자가 정했다", null, List.of(), Suggestion.Status.PENDING, null, null, null, null, at);
    }

    private static Suggestion evalCase(String workflowId, String question, LocalDateTime at) {
        return new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, workflowId, "u-" + workflowId,
                "SuggestAddEvalCase", Map.of("question", question, "goldSql", "SELECT 1"), question, "조건이 정해졌다",
                null, List.of(), Suggestion.Status.PENDING, null, null, null, null, at);
    }

    private static SignalEvent event(SignalKind kind, String workflowId) {
        return new SignalEvent(kind, workflowId, UNIVERSE, "someone");
    }
}
