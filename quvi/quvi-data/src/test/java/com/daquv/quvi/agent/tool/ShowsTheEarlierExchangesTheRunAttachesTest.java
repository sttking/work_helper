package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.decision.DecisionEarlierExchangeDto;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.nl2sql.ConversationSeed;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;
import com.daquv.quvi.service.decision.DecisionHistory;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.ExampleView;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — <b>through the agent an ANALYSIS_INTENT example comes with the earlier exchanges a Training Run draws it
 * after</b>, both where the agent reads the Training Set and on the card where a person picks its answer, so a follow-up
 * question is answered with what came before it. What the head picked in them stays out until the example is answered,
 * and an example the Training Run draws alone comes with none.
 *
 * Rule: DN-I3
 */
class ShowsTheEarlierExchangesTheRunAttachesTest {

    private static final List<String> QUESTIONS = List.of("question one", "question two");

    private final StandardStep step = new StandardStep(NodeType.ANALYSIS_INTENT, "s",
            "## Earlier Questions\n{earlier_questions}\n\n## Question\n{user_question}",
            List.of(), null, null, null, false);

    private DecisionHistory history() {
        List<DecisionHistory.Sourced> earlier = new ArrayList<>();
        for (int i = 0; i < QUESTIONS.size(); i++) {
            String source = "wf-" + i;
            earlier.add(new DecisionHistory.Sourced(ConversationMessage.user(AnalysisIntentDecision.SPEC.render(step,
                    JsonMappers.DEFAULT.createObjectNode().put("question", QUESTIONS.get(i))).user()), source));
            earlier.add(new DecisionHistory.Sourced(ConversationMessage.assistant("B"), source));
        }
        return new DecisionHistory() {
            @Override
            public ConversationSeed seed(String sessionId, NodeType node) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ConversationSeed seedBefore(Workflow turn, NodeType node) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<Sourced> earlierWithSources(String workflowId, NodeType node) {
                return earlier;
            }
        };
    }

    private static DecisionExample example(NodeType node, DecisionExampleSource source, String answer) {
        return DecisionExample.builder().id(1L).universeId(1L).nodeType(node).source(source)
                .status(TrainingExampleStatus.USED).itemName("and by branch?").answer(answer)
                .sourceWorkflowId("wf-served").build();
    }

    private Map<String, Object> listed(DecisionExample e, boolean withInput) {
        return ListTrainingExamplesHandler.row(new ExampleView(e, JsonMappers.DEFAULT.createObjectNode(),
                DecisionTrainingSetService.referenceHidden(e),
                withInput ? DecisionTrainingSetService.earlierExchanges(history(), e) : null), withInput);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> exchanges(Map<String, Object> row) {
        return (List<Map<String, Object>>) row.get("earlierExchanges");
    }

    @Test
    void theAgentReadsTheEarlierQuestionsOfAnUnansweredExampleWithoutWhatTheHeadPicked() {
        Map<String, Object> row = listed(example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.SAMPLE, null),
                true);

        assertThat(exchanges(row)).extracting(m -> m.get("question")).containsExactly("question one", "question two");
        assertThat(exchanges(row)).extracting(m -> m.get("workflowId")).containsExactly("wf-0", "wf-1");
        assertThat(exchanges(row)).allSatisfy(m -> assertThat(m).doesNotContainKey("answer"));
    }

    @Test
    void anAnsweredExampleShowsWhatTheHeadPickedThen() {
        Map<String, Object> row = listed(example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.TRACE,
                AnalysisIntentDecision.ANALYSIS), true);

        assertThat(exchanges(row)).extracting(m -> m.get("answer"))
                .containsExactly(AnalysisIntentDecision.ANALYSIS, AnalysisIntentDecision.ANALYSIS);
    }

    @Test
    void anExampleTheRunDrawsAloneComesWithAnEmptyList() {
        Map<String, Object> row = listed(example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.MANUAL, null),
                true);

        assertThat(row).containsKey("earlierExchanges");
        assertThat(exchanges(row)).isEmpty();
    }

    @Test
    void theyComeOnlyWithTheInputAndOnlyOnAnalysisIntent() {
        assertThat(listed(example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.SAMPLE, null), false))
                .doesNotContainKey("earlierExchanges");
        assertThat(listed(example(NodeType.LABEL_REVIEW, DecisionExampleSource.SAMPLE, null), true))
                .doesNotContainKey("earlierExchanges");
    }

    @Test
    void theCardShowsThePersonTheSameEarlierExchanges() throws Exception {
        DecisionExample e = example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.SAMPLE, null);
        List<DecisionEarlierExchangeDto> earlier = DecisionTrainingSetService.earlierExchanges(history(), e);
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("question", "and by branch?");
        DecisionTrainingSetService trainingSet = mock(DecisionTrainingSetService.class);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("u1")).thenReturn(1L);
        when(trainingSet.view(1L, 7L, 1L)).thenReturn(new DecisionExampleDto(1L, "ANALYSIS_INTENT", "SAMPLE", "USED",
                null, null, null, true, null, "wf-served", input, "u1", null, null, earlier));
        AgentState state = new AgentState();
        state.setUserId("u1");
        state.setVersionId(7L);

        JsonNode res = new ObjectMapper().readTree(new PickTrainingExampleAnswersHandler(trainingSet, settings).execute(
                state, "EditTraining", new HashMap<>(Map.of("op", "pickAnswers", "node", "ANALYSIS_INTENT",
                        "items", List.of(Map.of("id", 1))))));

        JsonNode shown = res.path("data").path("picks").path("rows").get(0).path("earlierExchanges");
        assertThat(shown).hasSize(2);
        assertThat(shown.get(0).path("question").asText()).isEqualTo("question one");
        assertThat(shown.get(1).path("question").asText()).isEqualTo("question two");
        assertThat(shown.get(0).path("answer").isNull() || shown.get(0).path("answer").isMissingNode()).isTrue();
    }
}
