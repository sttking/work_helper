package com.daquv.quvi.migration.boot;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionExampleVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;

import jakarta.persistence.EntityManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — Training Examples were a Universe's, seen by every Version of it. When they became a Version's value,
 * the ones that already existed are linked once to the Universe's main and its open Branches, as they were seen before; an
 * example already linked by identity is not linked twice, a Universe's examples reach no other Universe's Versions, and a
 * second run changes nothing.
 *
 * <p>Also locks: an example whose stored node name the code no longer defines is skipped, so one such row does not keep the
 * correction from ever finishing.
 *
 * Rule: DN-I16, DL-V2
 */
class DecisionExampleVersionMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private DecisionExampleVersionMigration migration;
    @Autowired private DecisionExampleRepository examples;
    @Autowired private DecisionExampleVersionRepository links;
    @Autowired private SlVersionService versionService;
    @Autowired private EntityManager entityManager;

    private DecisionExample example(Long universeId, String workflowId, String item) {
        return examples.saveAndFlush(DecisionExample.builder().universeId(universeId)
                .nodeType(NodeType.LABEL_REVIEW).itemName(item).source(DecisionExampleSource.TRACE)
                .status(TrainingExampleStatus.USED).sourceWorkflowId(workflowId).build());
    }

    @Test
    void existingExamplesReachTheMainAndTheOpenBranchOfTheirOwnUniverseOnlyOnce() {
        Long universe = universeIdFor(1);
        Long other = universeIdFor(2);
        LayerVersion main = versionService.createVersionForUniverse(universe, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universe, "mig-a", "a", "tester");
        LayerVersion otherMain = versionService.createVersionForUniverse(other, "init");
        DecisionExample mine = example(universe, "wf-1", "col_a");
        example(other, "wf-9", "col_z");

        int linked = migration.migrate();

        assertThat(linked).isEqualTo(3);
        assertThat(links.findByVersionId(main.getVersionId())).extracting(l -> l.getExampleId()).containsExactly(mine.getId());
        assertThat(links.findByVersionId(branch.getVersionId())).extracting(l -> l.getIdentity())
                .containsExactly("LABEL_REVIEW|wf-1|col_a");
        assertThat(links.findByVersionId(otherMain.getVersionId())).hasSize(1);
        assertThat(migration.migrate()).as("a version that already uses the identity gets nothing again").isZero();
        assertThat(links.count()).isEqualTo(3);
    }

    @Test
    void anExampleOfAGoneNodeIsSkippedAndTheRestAreLinked() {
        Long universe = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universe, "init");
        DecisionExample kept = example(universe, "wf-1", "col_a");
        DecisionExample gone = example(universe, "wf-1", "col_b");
        entityManager.createNativeQuery("UPDATE quvi_decision_example SET node_type = ?1 WHERE id = ?2")
                .setParameter(1, "CUSTOM_REPORT_GENERATE")
                .setParameter(2, gone.getId())
                .executeUpdate();
        entityManager.clear();

        assertThat(migration.migrate()).isEqualTo(1);
        assertThat(links.findByVersionId(main.getVersionId())).extracting(l -> l.getExampleId())
                .containsExactly(kept.getId());
    }
}
