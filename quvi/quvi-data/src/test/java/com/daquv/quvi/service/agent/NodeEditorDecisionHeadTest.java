package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — a Version's node setting names a Decision Head only while its method is the Decision Head. A
 * save from the Agent screen under generation or Provider Decision drops the head id it still carries, so a head the
 * Version no longer decides with can be deleted without refusing every later save of that node, and a stored setting
 * naming a head that is gone takes unrelated edits.
 *

 */
class NodeEditorDecisionHeadTest extends BaseUniverseIntegrationTest {

    private static final long GONE_HEAD = 987_654_321L;

    @Autowired private NodeEditorService nodeEditorService;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private SlVersionService versionService;

    private Long universeId;
    private Long branchId;

    @BeforeEach
    void aBranchWithWiring() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
        branchId = versionService.createBranchForUniverse(universeId, "decision", "edit decision", "tester")
                .getVersionId();
    }

    private static NodeOverride method(String mode, Long headId, Double threshold) {
        NodeOverride o = new NodeOverride();
        o.setDecisionMode(mode);
        o.setDecisionHeadId(headId);
        o.setDecisionThreshold(threshold);
        return o;
    }

    private NodeOverride stored(NodeType node) {
        return NodeOverrideJson.parse(nodeConfigEditService.configOf(universeId, branchId, node).orElseThrow());
    }

    private void apply(NodeType node, NodeOverride o) {
        nodeEditorService.apply(universeId, branchId, node, new NodeConfigPatch(null, null, null, o));
    }

    private void storeAsIs(NodeType node, NodeOverride o) {
        NodeConfig nc = nodeConfigEditService.ensure(universeId, branchId, node);
        nc.setNodeOverride(NodeOverrideJson.serialize(o));
        nodeConfigEditService.save(universeId, nc);
    }

    @Test
    void aSaveUnderGenerationOrProviderDecisionDropsTheHeadItStillCarries() {
        apply(NodeType.LABEL_REVIEW, method(NodeOverride.DECISION_MODE_GENERATION, GONE_HEAD, null));
        assertThat(stored(NodeType.LABEL_REVIEW).getDecisionHeadId()).isNull();

        apply(NodeType.SCHEMA_LINKING, method(NodeOverride.DECISION_MODE_PROVIDER, GONE_HEAD, 0.4));
        NodeOverride provider = stored(NodeType.SCHEMA_LINKING);
        assertThat(provider.getDecisionHeadId()).isNull();
        assertThat(provider.getDecisionThreshold()).as("Provider Decision reads its Threshold").isEqualTo(0.4);
    }

    @Test
    void aStoredSettingNamingAGoneHeadUnderGenerationTakesAnUnrelatedEdit() {
        storeAsIs(NodeType.SCHEMA_LINKING, method(NodeOverride.DECISION_MODE_GENERATION, GONE_HEAD, 0.06));

        NodeOverride edit = method(NodeOverride.DECISION_MODE_GENERATION, GONE_HEAD, 0.06);
        edit.setRetryCount(1);
        apply(NodeType.SCHEMA_LINKING, edit);

        NodeOverride after = stored(NodeType.SCHEMA_LINKING);
        assertThat(after.getRetryCount()).isEqualTo(1);
        assertThat(after.getDecisionHeadId()).isNull();
        assertThat(after.getDecisionThreshold()).as("generation reads no Threshold").isNull();
    }

    @Test
    void theDecisionHeadMethodStillNeedsAHeadOfThisUniverse() {
        assertThatThrownBy(() -> apply(NodeType.LABEL_REVIEW,
                method(NodeOverride.DECISION_MODE_HEAD, GONE_HEAD, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not a Decision Head");
    }
}
