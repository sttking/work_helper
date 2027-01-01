package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.analysisreview.AnalysisReview;
import com.daquv.quvi.service.analysisreview.AnalysisReviewService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 분석 답변 리뷰는 확인 카드를 누른 사람의 호출로만 turn 에 남고, 첫 호출과 agent 가 confirm 을 붙인 호출은 아무것도
 * 쓰지 않으며, 카드를 누를 사람이 없는 자리와 열 수 없는 turn 에서는 카드도 세우지 않는다.
 *
 * Rule: DN-C7, MSF-C16
 */
class SubmitAnalysisReviewHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ANALYST = "analyst-1";
    private static final String TURN = "wf-1";

    private final AnalysisReviewService service = mock(AnalysisReviewService.class);
    private SubmitAnalysisReviewHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new SubmitAnalysisReviewHandler(service);
        state = new AgentState();
        state.setUserId(ANALYST);
        state.setVersionId(7L);
        when(service.requireReviewable(ANALYST, TURN))
                .thenReturn(Workflow.builder().workflowId(TURN).workflowType(WorkflowType.NL2SQL).build());
        when(service.read(TURN)).thenReturn(Optional.empty());
        when(service.question(TURN)).thenReturn("why did the rate drop?");
    }

    private static Map<String, Object> args(Boolean confirm) {
        Map<String, Object> a = new HashMap<>();
        a.put("workflowId", TURN);
        a.put("overall", "UNRELIABLE");
        a.put("points", List.of(Map.of("spot", "answer sentence 2", "agentSaw", "an unchecked assertion",
                "reaction", "DIFFERENT_REASON", "reason", "the order of checks was wrong")));
        a.put("wouldDo", Map.of("when", "right after the first result", "action", "look at the channel mix first"));
        a.put("candidates", List.of(Map.of("signal", "row count of a first result jumps", "action", "check the composition")));
        if (confirm != null) {
            a.put("confirm", confirm);
        }
        return a;
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(whenSuccess("SubmitAnalysisReview", handler.execute(state, "SubmitAnalysisReview", args)));
    }

    @Test
    void theFirstCallRaisesACardHoldingTheReviewAndWritesNothing() throws Exception {
        JsonNode res = call(args(null));

        verify(service, never()).record(anyString(), any());
        JsonNode data = res.path("data");
        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(data.path("applied").asBoolean()).isFalse();
        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("targets").get(0).asText()).isEqualTo(TURN);
        assertThat(data.path("card").path("tool").asText()).isEqualTo("SubmitAnalysisReview");
        // 카드의 [Apply] 가 붙이는 confirm 은 카드가 싣지 않는다
        assertThat(data.path("card").path("arguments").has("confirm")).isFalse();
        JsonNode review = data.path("review");
        assertThat(review.path("question").asText()).isEqualTo("why did the rate drop?");
        assertThat(review.path("review").path("reviewer").asText()).isEqualTo(ANALYST);
        assertThat(review.path("review").path("overall").asText()).isEqualTo("UNRELIABLE");
        JsonNode point = review.path("review").path("points").get(0);
        assertThat(point.path("reaction").asText()).isEqualTo("DIFFERENT_REASON");
        assertThat(point.path("reason").asText()).isEqualTo("the order of checks was wrong");
        assertThat(review.has("replaces")).isFalse();
    }

    @Test
    void aConfirmTheAgentPassesItselfDoesNotRecord() throws Exception {
        // 카드가 부른 호출이 아니면 confirm=true 여도 실행으로 읽히지 않는다
        JsonNode res = call(args(true));

        verify(service, never()).record(anyString(), any());
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
    }

    @Test
    void thePressRecordsTheReviewAsThePersonWhoPressed() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = call(args(true));

        ArgumentCaptor<AnalysisReview> recorded = ArgumentCaptor.forClass(AnalysisReview.class);
        verify(service).record(org.mockito.ArgumentMatchers.eq(TURN), recorded.capture());
        assertThat(recorded.getValue().reviewer()).isEqualTo(ANALYST);
        assertThat(recorded.getValue().overall()).isEqualTo(AnalysisReview.Overall.UNRELIABLE);
        assertThat(recorded.getValue().candidates()).singleElement()
                .satisfies(c -> assertThat(c.signal()).isEqualTo("row count of a first result jumps"));
        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("workflowId").asText()).isEqualTo(TURN);
    }

    @Test
    void anEarlierReviewOfTheTurnIsShownAsWhatTheCardReplaces() throws Exception {
        when(service.read(TURN)).thenReturn(Optional.of(new AnalysisReview("analyst-2", "2026-11-23T09:00:00Z",
                AnalysisReview.Overall.RELIABLE, null, null, null)));

        JsonNode res = call(args(null));

        assertThat(res.path("data").path("review").path("replaces").path("reviewer").asText()).isEqualTo("analyst-2");
        verify(service, never()).record(anyString(), any());
    }

    @Test
    void whereNoPersonCanPressACardNothingIsRaisedOrRecorded() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        // 동의할 사람이 없는 자리라 카드 적용으로 불린 것처럼 confirm 이 와도 쓰지 않는다
        state.setConfirmCardApply(true);

        JsonNode res = call(args(true));

        assertThat(res.path("success").asBoolean()).isFalse();
        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(service, never()).record(anyString(), any());
    }

    @Test
    void onTheMcpSurfaceTheCardIsRaisedForTheClientToAskThePerson() throws Exception {
        state.setViaMcp(true);

        JsonNode res = call(args(null));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        verify(service, never()).record(anyString(), any());
    }

    @Test
    void aTurnTheRequesterCannotReviewRaisesNoCard() throws Exception {
        when(service.requireReviewable(ANALYST, TURN))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED));

        JsonNode res = call(args(null));

        assertThat(res.path("success").asBoolean()).isFalse();
        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).record(anyString(), any());
    }

    @Test
    void anUnknownReactionOrOverallIsRefusedWithTheAllowedValues() throws Exception {
        Map<String, Object> badReaction = args(null);
        badReaction.put("points", List.of(Map.of("spot", "answer sentence 2", "reaction", "MAYBE")));
        JsonNode res = call(badReaction);
        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("AGREE", "DIFFERENT_REASON", "ADDED");

        Map<String, Object> badOverall = args(null);
        badOverall.put("overall", "MAYBE");
        assertThat(call(badOverall).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void aVerdictTheAnalystDidNotGiveStaysEmptyOnTheCard() throws Exception {
        Map<String, Object> noOverall = args(null);
        noOverall.remove("overall");

        JsonNode res = call(noOverall);

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("review").path("review").has("overall")).isFalse();
    }

    @Test
    void aCandidateIsAPairOfASignalAndTheCheckItCallsFor() throws Exception {
        Map<String, Object> half = args(null);
        half.put("candidates", List.of(Map.of("signal", "check data quality")));

        JsonNode res = call(half);

        assertThat(res.path("success").asBoolean()).isFalse();
        assertThat(res.path("error").path("message").asText()).contains("signal", "action");
    }
}
