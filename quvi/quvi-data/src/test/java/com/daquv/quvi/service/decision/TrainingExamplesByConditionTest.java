package com.daquv.quvi.service.decision;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.Filter;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Training Examples changed by a condition are changed only while the count read for that condition
 * still holds; otherwise nothing changes. Changed by id, every id must be an example of that node on the Version, or
 * nothing changes. Removing takes an example off the Version without touching another Version's.
 *
 * Rule: DN-C4, DN-I16
 */
class TrainingExamplesByConditionTest extends BaseUniverseIntegrationTest {

    private static final NodeType NODE = NodeType.LABEL_REVIEW;

    @Autowired
    private DecisionTrainingSetService trainingSet;
    @Autowired
    private SlVersionService versionService;

    private Long universe;
    private Long branch;

    @BeforeEach
    void versions() {
        universe = universeIdFor(1);
        versionService.createVersionForUniverse(universe, "init");
        branch = versionService.createBranchForUniverse(universe, "dt-cond", "b", "tester").getVersionId();
    }

    @Test
    void aConditionWhoseCountMovedChangesNothing() {
        example("col_a", "asis");
        example("col_b", "asis");
        example("col_c", null);
        Filter answeredAsIs = new Filter(null, DecisionExampleSource.MANUAL, null, "asis", null);

        assertThatThrownBy(() -> trainingSet.setStatus(universe, branch, NODE, answeredAsIs, 3,
                TrainingExampleStatus.EXCLUDED, false))
                .isInstanceOf(BusinessException.class).hasMessageContaining("matches 2");

        assertThat(statuses()).containsOnly(TrainingExampleStatus.USED.name());
    }

    @Test
    void aConditionWhoseCountHoldsChangesOnlyItsMatches() {
        example("col_a", "asis");
        example("col_b", "asis");
        example("col_c", null);

        int updated = trainingSet.setStatus(universe, branch, NODE,
                new Filter(null, null, null, DecisionTrainingSetService.NO_ANSWER, null), 1,
                TrainingExampleStatus.EXCLUDED, false);

        assertThat(updated).isEqualTo(1);
        assertThat(trainingSet.page(universe, branch, NODE,
                new Filter(null, null, null, null, TrainingExampleStatus.EXCLUDED), 0, 50, false).items())
                .extracting(v -> v.example().getItemName()).containsExactly("col_c");
    }

    @Test
    void anIdNotOnTheVersionChangesNothing() {
        DecisionExampleDto kept = example("col_a", "asis");

        assertThatThrownBy(() -> trainingSet.setStatus(universe, branch, NODE,
                new Filter(List.of(kept.id(), 999_999L), null, null, null, null), null,
                TrainingExampleStatus.EXCLUDED, false))
                .isInstanceOf(BusinessException.class).hasMessageContaining("999999");

        assertThat(statuses()).containsOnly(TrainingExampleStatus.USED.name());
    }

    @Test
    void removingTakesTheExampleOffTheVersion() {
        DecisionExampleDto gone = example("col_a", "asis");
        example("col_b", "hold");

        trainingSet.setStatus(universe, branch, NODE, new Filter(List.of(gone.id()), null, null, null, null), null,
                null, true);

        assertThat(trainingSet.page(universe, branch, NODE, new Filter(null, null, null, null, null), 0, 50, false)
                .items()).extracting(v -> v.example().getItemName()).containsExactly("col_b");
    }

    private DecisionExampleDto example(String column, String answer) {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("column", column).put("label", column);
        return trainingSet.create(universe, branch, "user1", NODE, input, answer, null);
    }

    private List<String> statuses() {
        return trainingSet.page(universe, branch, NODE, new Filter(null, null, null, null, null), 0, 50, false).items()
                .stream().map(v -> v.example().getStatus().name()).toList();
    }
}
