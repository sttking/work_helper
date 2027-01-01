package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the MCP Gateway marks an operator-surface tool as offered to no one exactly when the agent's Node on no Universe's main
 * carries it. A tool counts as carried when it is linked there, when it stands with a linked tool (CreateBranch
 * beside a writing tool, a paired read), when it is required on the agent's Node (the run loads it though the wiring lacks
 * it), or when a main with no agent Node yet will be seeded with it as a product default.
 *
 * Rule: MSF-ID13
 */
class MainWiringTest {

    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final NodeConfigRepository nodes = mock(NodeConfigRepository.class);

    @Test
    void aToolIsCarriedWhenLinkedOrStandingWithALinkedTool() {
        mainsOf(mainOf(10L, List.of("EditColumn", "EditIssues")));

        Predicate<String> carried = wiring().carriedOnAnyMain();

        assertThat(carried).accepts("EditColumn", "editcolumn", "CreateBranch", "ReadVersions", "ReadIssues")
                .rejects("GetLog", "ReadAuditLog");
    }

    @Test
    void aRequiredToolIsCarriedThoughTheWiringLacksIt() {
        mainsOf(mainOf(10L, List.of("EditColumn")));

        assertThat(wiring().carriedOnAnyMain())
                .accepts("CreateBranch", "ListContexts", "EditContext", "EditVersions", "ReadVersions")
                .rejects("GetLog");
    }

    @Test
    void aMainWithNoAgentNodeCountsTheProductDefaults() {
        mainsOf();
        when(versions.findByBranchNameAndStatus(LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE))
                .thenReturn(List.of(LayerVersionFixtures.withId(20L, "main")));

        assertThat(wiring().carriedOnAnyMain()).accepts("ReadResources", "EditVersions").rejects("RunSomethingElse");
    }

    @Test
    void aDeploymentWithoutAMainCarriesNothing() {
        mainsOf();

        assertThat(wiring().carriedOnAnyMain()).rejects("ReadResources", "ListTables");
    }

    @Test
    void aMainWithoutAgentNodeBesideOneWithItStillCountsTheProductDefaults() {
        mainsOf(mainOf(10L, List.of("EditColumn")));
        when(versions.findByBranchNameAndStatus(LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE))
                .thenReturn(List.of(LayerVersionFixtures.withId(10L, "main"), LayerVersionFixtures.withId(20L, "main")));

        assertThat(wiring().carriedOnAnyMain()).accepts("EditColumn", "ReadResources");
    }

    private MainWiring wiring() {
        return new MainWiring(versions, nodes, new NativeToolDefaults());
    }

    private NodeConfig mainOf(Long versionId, List<String> tools) {
        NodeConfig bot = NodeConfig.builder().universeId(versionId).versionId(versionId)
                .nodeType(NodeType.QUVI_BOT).build();
        bot.setToolNameList(tools);
        return bot;
    }

    private void mainsOf(NodeConfig... bots) {
        when(versions.findByBranchNameAndStatus(LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE))
                .thenReturn(Arrays.stream(bots)
                        .map(b -> LayerVersionFixtures.withId(b.getVersionId(), "main")).toList());
        when(nodes.findByVersionIdInAndNodeType(anyCollection(), eq(NodeType.QUVI_BOT)))
                .thenReturn(List.of(bots));
    }
}
