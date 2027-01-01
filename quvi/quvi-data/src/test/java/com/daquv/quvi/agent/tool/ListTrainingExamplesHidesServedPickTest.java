package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.ExampleView;

/**
 * Purpose: invariant — an example that hides its reference until answered gives the agent no served pick either, since
 * on a HEAD-decided item the served pick is the reference; once answered, or on a node that shows its reference, the
 * served pick comes back.
 *
 * Rule: DN-I3
 */
class ListTrainingExamplesHidesServedPickTest {

    @Test
    void anUnansweredSampleCarriesNoServedPick() {
        Map<String, Object> row = rowOf(example(NodeType.LABEL_REVIEW, DecisionExampleSource.SAMPLE, null));

        assertThat(row).containsEntry("referenceHidden", true)
                .doesNotContainKeys("servedPick", "servedHeadId", "reference", "referenceBackend");
    }

    @Test
    void anUnansweredExampleOnANodeThatHidesItsReferenceCarriesNoServedPick() {
        Map<String, Object> row = rowOf(example(NodeType.ANALYSIS_INTENT, DecisionExampleSource.TRACE, null));

        assertThat(row).containsEntry("referenceHidden", true)
                .doesNotContainKeys("servedPick", "servedHeadId", "reference", "referenceBackend");
    }

    @Test
    void anAnsweredSampleCarriesItsServedPick() {
        Map<String, Object> row = rowOf(example(NodeType.LABEL_REVIEW, DecisionExampleSource.SAMPLE, "asis"));

        assertThat(row).containsEntry("referenceHidden", false)
                .containsEntry("servedPick", "asis").containsEntry("servedHeadId", 9L);
    }

    @Test
    void aNodeThatShowsItsReferenceCarriesTheServedPickBeforeAnAnswer() {
        Map<String, Object> row = rowOf(example(NodeType.LABEL_REVIEW, DecisionExampleSource.TRACE, null));

        assertThat(row).containsEntry("referenceHidden", false)
                .containsEntry("servedPick", "asis").containsEntry("reference", "asis");
    }

    private static Map<String, Object> rowOf(DecisionExample e) {
        return ListTrainingExamplesHandler.row(
                new ExampleView(e, null, DecisionTrainingSetService.referenceHidden(e), null), false);
    }

    private static DecisionExample example(NodeType node, DecisionExampleSource source, String answer) {
        return DecisionExample.builder().id(1L).universeId(1L).nodeType(node).source(source)
                .status(TrainingExampleStatus.USED).itemName("item").answer(answer)
                .referenceAnswer("asis").referenceBackend("HEAD").servedHeadId(9L).servedPick("asis").build();
    }
}
