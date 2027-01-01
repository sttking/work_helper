package com.daquv.quvi.service.decision;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionExampleVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a Training Example's body is stored once and a Version names the ones it uses: a fork copies only
 * the names, an edit made on one Version never shows on another that shares the body (the editing Version gets a new body
 * and the other keeps the old), a body no Version uses any more is deleted, and a merge moves the names a Branch changed
 * to the target without copying any body.
 *
 * Rule: DN-I16
 */
class DecisionExampleVersionTest extends BaseUniverseIntegrationTest {

    private static final NodeType NODE = NodeType.SCHEMA_LINKING;

    @Autowired private DecisionTrainingSetService trainingSet;
    @Autowired private DecisionExampleVersionService versions;
    @Autowired private DecisionExampleRepository examples;
    @Autowired private DecisionExampleVersionRepository links;
    @Autowired private SlVersionService versionService;

    private Long universe;
    private Long first;
    private Long second;

    @BeforeEach
    void branches() {
        universe = universeIdFor(1);
        versionService.createVersionForUniverse(universe, "init");
        first = versionService.createBranchForUniverse(universe, "ex-a", "a", "tester").getVersionId();
        second = versionService.createBranchForUniverse(universe, "ex-b", "b", "tester").getVersionId();
    }

    private DecisionExampleDto made(String table) {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("question", "monthly sales").put("table", table)
                .put("description", "d");
        return trainingSet.create(universe, first, "user1", NODE, input, "true", null);
    }

    private static ObjectNode answer(String value) {
        return JsonMappers.DEFAULT.createObjectNode().put("answer", value);
    }

    private String answerIn(Long version, Long exampleId) {
        return trainingSet.get(universe, version, exampleId).answer();
    }

    @Test
    void aForkSharesTheBodiesAndAnEditOnOneVersionDoesNotReachTheOther() {
        DecisionExampleDto created = made("SALES");
        versions.forkToScope(first, second);
        assertThat(examples.count()).as("a fork copies names, not bodies").isEqualTo(1);

        trainingSet.update(universe, second, created.id(), answer("false"));

        assertThat(trainingSet.list(universe, second, NODE, null, null, 0, 50).items())
                .extracting(DecisionExampleDto::answer).containsExactly("false");
        assertThat(trainingSet.list(universe, first, NODE, null, null, 0, 50).items())
                .extracting(DecisionExampleDto::answer).containsExactly("true");
        assertThat(examples.count()).as("the editing Version got a body of its own").isEqualTo(2);
    }

    @Test
    void aBodyOnlyOneVersionUsesIsEditedInPlace() {
        DecisionExampleDto created = made("SALES");

        trainingSet.update(universe, first, created.id(), answer("false"));

        assertThat(examples.count()).isEqualTo(1);
        assertThat(answerIn(first, created.id())).isEqualTo("false");
    }

    @Test
    void aBodyNoVersionUsesAnyMoreIsDeletedButNotWhileAnotherUsesIt() {
        DecisionExampleDto created = made("SALES");
        versions.forkToScope(first, second);

        trainingSet.delete(universe, first, created.id());
        assertThat(examples.count()).as("the other Version still uses it").isEqualTo(1);

        versions.deleteByScope(second);
        assertThat(examples.count()).isZero();
        assertThat(links.count()).isZero();
    }

    @Test
    void theDiffCarriesWhatABranchAddedChangedAndRemovedByItsIdentity() {
        DecisionExampleDto kept = made("SALES");
        DecisionExampleDto removed = made("USERS");
        versions.forkToScope(first, second);
        trainingSet.update(universe, second, kept.id(), answer("false"));
        trainingSet.delete(universe, second, removed.id());
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("question", "q").put("table", "STOCK").put("description", "d");
        trainingSet.create(universe, second, "user1", NODE, input, "true", null);

        var before = versions.snapshotForDiff(first);
        var after = versions.snapshotForDiff(second);

        assertThat(before).hasSize(2);
        assertThat(after).hasSize(2);
        String keptIdentity = before.keySet().stream().filter(k -> before.get(k).input().contains("SALES")).findFirst().orElseThrow();
        assertThat(after.get(keptIdentity).answer()).isEqualTo("false");
        assertThat(before.get(keptIdentity).answer()).isEqualTo("true");
        assertThat(after.keySet()).doesNotContainAnyElementsOf(
                before.keySet().stream().filter(k -> before.get(k).input().contains("USERS")).toList());
    }

    @Test
    void aMergeMovesTheNamesTheBranchChangedAndCopiesNoBody() {
        DecisionExampleDto kept = made("SALES");
        DecisionExampleDto removed = made("USERS");
        Long target = versionService.createBranchForUniverse(universe, "ex-t", "t", "tester").getVersionId();
        versions.forkToScope(first, target);
        versions.forkToScope(first, second);
        trainingSet.update(universe, second, kept.id(), answer("false"));
        trainingSet.delete(universe, second, removed.id());
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("question", "q").put("table", "STOCK").put("description", "d");
        DecisionExampleDto added = trainingSet.create(universe, second, "user1", NODE, input, "true", null);
        long bodies = examples.count();

        for (var e : versions.snapshotForDiff(second).entrySet()) {
            var old = versions.snapshotForDiff(target).get(e.getKey());
            if (old == null) {
                versions.applyDiff(entry(e.getKey(), DiffStatus.ADDED), target, second);
            } else if (!old.equals(e.getValue())) {
                versions.applyDiff(entry(e.getKey(), DiffStatus.MODIFIED), target, second);
            }
        }
        for (String name : versions.snapshotForDiff(target).keySet()) {
            if (!versions.snapshotForDiff(second).containsKey(name)) {
                versions.applyDiff(entry(name, DiffStatus.DELETED), target, second);
            }
        }

        List<DecisionExampleDto> merged = trainingSet.list(universe, target, NODE, null, null, 0, 50).items();
        assertThat(merged).extracting(DecisionExampleDto::answer).containsExactlyInAnyOrder("false", "true");
        assertThat(merged).extracting(DecisionExampleDto::id).contains(added.id());
        assertThat(examples.count()).as("a merge moves names; no body is copied").isLessThanOrEqualTo(bodies);
        assertThat(merged).extracting(e -> e.input().path("table").asText()).containsExactlyInAnyOrder("SALES", "STOCK");
        assertThat(DecisionExampleSource.MANUAL.name()).isEqualTo(merged.get(0).source());
    }

    private static DiffEntry entry(String name, DiffStatus status) {
        DiffEntry entry = new DiffEntry();
        entry.setName(name);
        entry.setStatus(status);
        return entry;
    }
}
