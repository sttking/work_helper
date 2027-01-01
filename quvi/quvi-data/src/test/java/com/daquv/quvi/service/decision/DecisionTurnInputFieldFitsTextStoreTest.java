package com.daquv.quvi.service.decision;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStore;

import jakarta.persistence.Column;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-02 every Expression Linking turn's decision input failed to be kept: its text_store field
 * name was 32 characters against a 30-character column, so no served pick of that node could ever be sampled. Every
 * node's field name, and every conversation field, fits the column.
 */
class DecisionTurnInputFieldFitsTextStoreTest {

    private static final List<NodeType> DECISION_NODES = List.of(NodeType.SCHEMA_LINKING,
            NodeType.EXPRESSION_LINKING, NodeType.LABEL_REVIEW, NodeType.ANALYSIS_INTENT);

    @Test
    void everyDecisionNodesFieldNamesFitTheTextStoreColumn() throws Exception {
        int max = TextStore.class.getDeclaredField("fieldName").getAnnotation(Column.class).length();

        assertThat(DECISION_NODES.stream().map(DecisionTurnInputs::field))
                .allSatisfy(name -> assertThat(name).hasSizeLessThanOrEqualTo(max));
        assertThat(DECISION_NODES.stream().filter(DecisionConversation::continues).map(DecisionConversation::storeField))
                .allSatisfy(name -> assertThat(name).hasSizeLessThanOrEqualTo(max));
        assertThat(DecisionTurnInputs.field(NodeType.SCHEMA_LINKING))
                .as("names already kept at deployments stay as they are").isEqualTo("decisionInput:SCHEMA_LINKING");
    }
}
