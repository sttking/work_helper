package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — the MCP Gateway reads every Universe's main and its agent's Node with set queries, so the tool list
 * does not slow down with the number of Universes; the derived queries must return the same wiring the per-Universe ones did.
 */
public class MainWiringQueryTest extends BaseIntegrationTest {

    @Autowired private LayerVersionRepository versions;
    @Autowired private NodeConfigRepository nodes;
    @Autowired private MainWiring wiring;

    @Test
    public void onlyActiveMainsAcrossUniversesCarryTheirAgentWiring() {
        Long main1 = version(9101L, "main", LayerVersionStatus.ACTIVE, 1);
        Long main2 = version(9102L, "main", LayerVersionStatus.ACTIVE, 1);
        Long branch = version(9101L, "feature", LayerVersionStatus.ACTIVE, 1);
        Long closedMain = version(9103L, "main", LayerVersionStatus.MERGED, 1);
        bot(9101L, main1, "EditColumn");
        bot(9102L, main2, "EditIssues");
        bot(9101L, branch, "GetLog");
        bot(9103L, closedMain, "EditDocuments");

        assertThat(versions.findByBranchNameAndStatus(LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE))
                .extracting(LayerVersion::getVersionId).contains(main1, main2).doesNotContain(branch, closedMain);
        assertThat(nodes.findByVersionIdInAndNodeType(List.of(main1, main2, branch), NodeType.QUVI_BOT))
                .extracting(NodeConfig::getVersionId).containsExactlyInAnyOrder(main1, main2, branch);

        Predicate<String> carried = wiring.carriedOnAnyMain();
        assertThat(carried).accepts("EditColumn", "EditIssues").rejects("GetLog", "EditDocuments");
    }

    private Long version(Long universeId, String branch, LayerVersionStatus status, int number) {
        return versions.save(LayerVersion.builder().universeId(universeId).branchName(branch).status(status)
                .version(number).build()).getVersionId();
    }

    private void bot(Long universeId, Long versionId, String tool) {
        NodeConfig row = NodeConfig.builder().universeId(universeId).versionId(versionId)
                .nodeType(NodeType.QUVI_BOT).build();
        row.setToolNameList(List.of(tool));
        nodes.save(row);
    }
}
