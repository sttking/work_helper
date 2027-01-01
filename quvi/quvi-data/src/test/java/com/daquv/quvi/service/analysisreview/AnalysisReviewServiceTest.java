package com.daquv.quvi.service.analysisreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowService;

/**
 * Purpose: invariant — 분석 답변 리뷰는 사람이 맨 위에서 물은 turn 에만 남고, 요청자가 열 수 있는 turn 이어야 하며, turn 하나에 기록 하나가
 * 남아 다시 기록하면 앞의 것을 갈아 끼운다.
 *
 * Rule: DN-C7
 */
class AnalysisReviewServiceTest {

    private final Map<String, String> store = new HashMap<>();
    private final TextStoreService textStore = mock(TextStoreService.class);
    private final TraceReadService trace = mock(TraceReadService.class);
    private AnalysisReviewService service;

    @BeforeEach
    void setUp() {
        doAnswer(inv -> store.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.WORKFLOW), any(), any(), any());
        when(textStore.read(eq(TextStoreEntityType.WORKFLOW), any(), any()))
                .thenAnswer(inv -> store.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        service = new AnalysisReviewService(textStore, trace);
    }

    private static Workflow turn(String type, String parent) {
        return Workflow.builder().workflowId("wf-1").workflowType(type).parentWorkflowId(parent).build();
    }

    private static AnalysisReview review(String reviewer, AnalysisReview.Overall overall) {
        return new AnalysisReview(reviewer, "2026-11-24T01:00:00Z", overall,
                List.of(new AnalysisReview.Point("answer sentence 2", "an unchecked assertion",
                        AnalysisReview.Reaction.DIFFERENT_REASON, "the order of checks was wrong")),
                new AnalysisReview.WouldDo("right after the first result", "look at the channel mix first", null, null),
                List.of(new AnalysisReview.Candidate("row count of a first result jumps", "check the composition")));
    }

    @Test
    void aQuestionAPersonAskedAtTheTopOfATurnCanBeReviewed() {
        when(trace.authorizeWorkflowForAgent("user1", "wf-1")).thenReturn(turn(WorkflowType.NL2SQL, null));
        assertThat(service.requireReviewable("user1", "wf-1").getWorkflowId()).isEqualTo("wf-1");

        // 이 칸이 생기기 전의 행(null)도 사람의 질의다
        when(trace.authorizeWorkflowForAgent("user1", "wf-2")).thenReturn(turn(null, null));
        assertThat(service.requireReviewable("user1", "wf-2")).isNotNull();
    }

    @Test
    void aSubRunAndATurnNoPersonAskedAreNotReviewed() {
        when(trace.authorizeWorkflowForAgent("user1", "wf-sub")).thenReturn(turn(WorkflowType.NL2SQL, "wf-parent"));
        assertThatThrownBy(() -> service.requireReviewable("user1", "wf-sub")).isInstanceOf(BusinessException.class);

        when(trace.authorizeWorkflowForAgent("user1", "wf-bot")).thenReturn(turn("QUVIBOT", null));
        assertThatThrownBy(() -> service.requireReviewable("user1", "wf-bot")).isInstanceOf(BusinessException.class);
    }

    @Test
    void aTurnOutsideWhatTheRequesterMayOpenIsRefusedAsTheTraceRefuses() {
        when(trace.authorizeWorkflowForAgent("user1", "wf-other")).thenThrow(new BusinessException(
                ExceptionMessage.NOT_AUTHORIZED));
        assertThatThrownBy(() -> service.requireReviewable("user1", "wf-other")).isInstanceOf(BusinessException.class);
    }

    @Test
    void aRecordedReviewReadsBackAndARecordingReplacesTheEarlierOne() {
        assertThat(service.read("wf-1")).isEmpty();

        service.record("wf-1", review("user1", AnalysisReview.Overall.UNRELIABLE));
        AnalysisReview first = service.read("wf-1").orElseThrow();
        assertThat(first.reviewer()).isEqualTo("user1");
        assertThat(first.points()).singleElement().satisfies(p -> {
            assertThat(p.reaction()).isEqualTo(AnalysisReview.Reaction.DIFFERENT_REASON);
            assertThat(p.reason()).isEqualTo("the order of checks was wrong");
        });
        assertThat(first.candidates()).hasSize(1);

        service.record("wf-1", review("user2", AnalysisReview.Overall.RELIABLE));
        assertThat(service.read("wf-1").orElseThrow().reviewer()).isEqualTo("user2");
    }

    @Test
    void aStoredValueThatCannotBeReadIsTreatedAsNoReview() {
        store.put("wf-1/" + AnalysisReviewService.FIELD, "{not json");
        assertThat(service.read("wf-1")).isEmpty();
    }

    @Test
    void theQuestionOnTheCardIsFlatAndCut() {
        store.put("wf-1/" + WorkflowService.INPUT_QUESTION_FIELD, "  why did\n the rate  drop?  " + "x".repeat(400));
        String shown = service.question("wf-1");
        assertThat(shown).startsWith("why did the rate drop?").doesNotContain("\n").hasSizeLessThanOrEqualTo(201);
        assertThat(service.question("wf-none")).isNull();
    }
}
