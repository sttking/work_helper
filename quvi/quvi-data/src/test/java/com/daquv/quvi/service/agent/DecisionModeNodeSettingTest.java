package com.daquv.quvi.service.agent;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — the decision method of a Decision Node and the head it points at are values of the Version's node
 * setting: they survive the node_override column, count as an override on their own, are refused on a node that decides
 * nothing, a head mode without a head is refused, and a Linking node's Threshold is one the pointed head's Training Run
 * measured — empty, or already stored with the same head, passes. A Provider Decision needs no head, and its Threshold
 * is any score in range, since nothing measured it.
 *

 */
class DecisionModeNodeSettingTest {

    private static NodeOverride head(Long id) {
        NodeOverride o = new NodeOverride();
        o.setDecisionMode(NodeOverride.DECISION_MODE_HEAD);
        o.setDecisionHeadId(id);
        return o;
    }

    @Test
    void theSettingSurvivesTheStoredColumnAndCountsAsAnOverrideOnItsOwn() {
        NodeConfig row = NodeConfig.builder().nodeType(NodeType.SCHEMA_LINKING)
                .nodeOverride(NodeOverrideJson.serialize(head(12L))).build();

        NodeOverride read = NodeOverrideJson.parse(row);

        assertThat(read).isNotNull();
        assertThat(read.getDecisionMode()).isEqualTo("HEAD");
        assertThat(read.getDecisionHeadId()).isEqualTo(12L);
        assertThat(read.hasAnyOverride()).as("it is not an LLM parameter").isFalse();
        assertThat(read.hasAnyNodeOverride()).isTrue();
    }

    @Test
    void theNodeOnTopWinsAndAnEmptyOneLetsTheLayerBelowShowThrough() {
        NodeOverride over = new NodeOverride();
        over.setDecisionMode(NodeOverride.DECISION_MODE_GENERATION);

        NodeOverride merged = over.onTopOf(head(12L));

        assertThat(merged.getDecisionMode()).isEqualTo("GENERATION");
        assertThat(merged.getDecisionHeadId()).isEqualTo(12L);
        assertThat(new NodeOverride().onTopOf(head(12L)).getDecisionMode()).isEqualTo("HEAD");
    }

    @Test
    void onlyADecisionNodeTakesAMethodAndAHeadModeNeedsAHead() {
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, head(12L))).isNull();
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SQL_AGENT, head(12L)))
                .contains("Decision Node");
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, head(null)))
                .contains("needs decisionHeadId");
        NodeOverride unknown = new NodeOverride();
        unknown.setDecisionMode("AUTO");
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, unknown))
                .contains("GENERATION", "HEAD", "PROVIDER");
    }

    @Test
    void onlyALinkingNodeTakesAThresholdAndItIsAScore() {
        NodeOverride threshold = head(12L);
        threshold.setDecisionThreshold(0.06);

        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, threshold)).isNull();
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.LABEL_REVIEW, threshold))
                .contains("Linking Decision Node");
        threshold.setDecisionThreshold(0.0);
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, threshold)).contains("above 0");
        threshold.setDecisionThreshold(1.5);
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SCHEMA_LINKING, threshold)).contains("at most 1");
    }

    @Test
    void aThresholdIsOneThePointedHeadsRunMeasured() {
        NodeOverride measured = head(12L);
        measured.setDecisionThreshold(0.06);
        NodeOverride unmeasured = head(12L);
        unmeasured.setDecisionThreshold(0.07);
        List<Double> points = List.of(0.12, 0.06);

        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(measured, null, points)).isNull();
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(head(12L), null, points))
                .as("empty is the run's default").isNull();
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(unmeasured, null, points)).contains("0.07", "0.06");
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(measured, null, List.of()))
                .as("a head whose run measured none keeps its default").contains("must be empty");
        NodeOverride headless = new NodeOverride();
        headless.setDecisionThreshold(0.06);
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(headless, null, List.of()))
                .contains("needs decisionHeadId");
    }

    @Test
    void aThresholdAlreadyStoredWithTheSameHeadDoesNotBlockAnUnrelatedSave() {
        NodeOverride stored = head(12L);
        stored.setDecisionThreshold(0.07);
        NodeOverride same = head(12L);
        same.setDecisionThreshold(0.07);
        same.setRetryCount(1);
        NodeOverride otherHead = head(13L);
        otherHead.setDecisionThreshold(0.07);

        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(same, stored, List.of(0.06))).isNull();
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(otherHead, stored, List.of(0.06))).isNotNull();
    }

    @Test
    void aGenerationModeKeepsItsHeadAndANodeWithNoSettingIsNotRefused() {
        NodeOverride generation = head(12L);
        generation.setDecisionMode(NodeOverride.DECISION_MODE_GENERATION);

        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.LABEL_REVIEW, generation)).isNull();
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SQL_AGENT, new NodeOverride())).isNull();
    }

    @Test
    void aProviderDecisionNeedsNoHeadAndTakesAnyThresholdInRange() {
        NodeOverride provider = new NodeOverride();
        provider.setDecisionMode(NodeOverride.DECISION_MODE_PROVIDER);
        provider.setDecisionThreshold(0.37);

        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.EXPRESSION_LINKING, provider)).isNull();
        assertThat(NodeOverrideChoices.unmeasuredThresholdRefusal(provider, null, List.of()))
                .as("no Training Run measures a Provider Decision").isNull();
        provider.setDecisionThreshold(1.5);
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.EXPRESSION_LINKING, provider))
                .as("the screen shows this reason as written — it names the field as the screen does")
                .startsWith("Threshold ").contains("at most 1");
        provider.setDecisionThreshold(null);
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.ANALYSIS_INTENT, provider)).isNull();
        assertThat(NodeOverrideChoices.decisionRefusal(NodeType.SQL_AGENT, provider)).isNotNull();
    }
}
