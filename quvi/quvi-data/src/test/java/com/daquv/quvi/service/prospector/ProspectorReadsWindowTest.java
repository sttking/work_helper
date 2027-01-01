package com.daquv.quvi.service.prospector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.prospector.ProspectorReads.Item;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.suggestion.SuggestionStore;

/** Purpose: property — Reads 목록의 기간은 지금으로부터 days 일 전을 경계로 하고, 경계 시각 이전의 읽기는 목록에 들지 않고 그 뒤의 읽기는 든다. */
class ProspectorReadsWindowTest {

    private static final Long UNIVERSE = 990_620L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 24, 12, 0);

    @Test
    void aReadAfterTheDaysEdgeIsListedAndOneAtOrBeforeItIsNot() {
        List<Workflow> stored = List.of(
                run("wf-inside", NOW.minusDays(3).plusSeconds(1)),
                run("wf-edge", NOW.minusDays(3)),
                run("wf-outside", NOW.minusDays(3).minusSeconds(1)));
        WorkflowRepository repository = mock(WorkflowRepository.class);
        // 저장소의 "WorkflowStartAfter" 조건을 그대로 흉내 낸다 — since 와 같은 시각은 빠진다.
        when(repository.findByUniverseIdAndWorkflowTypeAndWorkflowIdNotLikeAndWorkflowStartAfterOrderByWorkflowStartDesc(
                eq(UNIVERSE), eq(WorkflowType.PROSPECTOR), any(), any(), any())).thenAnswer(i -> {
                    LocalDateTime since = i.getArgument(3);
                    return stored.stream().filter(w -> w.getWorkflowStart().isAfter(since)).toList();
                });
        SuggestionStore suggestionStore = mock(SuggestionStore.class);
        when(suggestionStore.listPending(anyLong())).thenReturn(List.of());
        ProspectorReadsService reads = new ProspectorReadsService(repository, mock(TextStoreService.class),
                suggestionStore, 
                Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));

        List<String> listed = reads.list(UNIVERSE, null, 3, null, 0, 50).items().stream()
                .map(Item::sourceWorkflowId).toList();

        assertThat(listed).containsExactly("wf-inside");
    }

    private static Workflow run(String sourceId, LocalDateTime start) {
        return Workflow.builder().workflowId(ProspectorReadRecords.runId(sourceId)).universeId(UNIVERSE).userId("asker")
                .workflowType(WorkflowType.PROSPECTOR).workflowStart(start).workflowStatus(WorkflowStatus.completed)
                .build();
    }
}
