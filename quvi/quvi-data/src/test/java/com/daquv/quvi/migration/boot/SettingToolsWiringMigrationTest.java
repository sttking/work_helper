package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a node that carried a former setting tool carries every tool split from it, also where the
 * former tool was already renamed to ReadResources·EditResources before the split tools could join: such a node gains
 * the QuFeed, Pipelines, Prospector and Starter Questions pairs once, a node without the Resources pair is left as it
 * is, and a pair an operator takes off afterwards stays off.
 *
 * Rule: UX-C3
 */
class SettingToolsWiringMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private SettingToolsWiringMigration migration;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private SlVersionService versionService;

    @BeforeEach
    void notYetRun() {
        // 컨텍스트 기동이 이미 표시를 남겼다 — 업그레이드 첫 기동처럼 다시 돌게 한다.
        startupCorrections.deleteById(SettingToolsWiringMigration.MARKER_ID);
    }

    @Test
    void aNodeOnTheRenamedPairGainsTheSplitPairsOnce() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        Long main = mainOf(universeId);
        wire(universeId, main, NodeType.QUVI_BOT, List.of("ReadResources", "EditResources", "ListContexts"));
        wire(universeId, main, NodeType.SQL_AGENT, List.of("ExecuteSql"));

        migration.run(null);

        assertThat(tools(main, NodeType.QUVI_BOT)).containsExactly("ReadResources", "ReadQuFeed", "ReadPipelines",
                "ReadProspector", "ReadStarterQuestions", "EditResources", "EditQuFeed", "EditPipelines",
                "EditProspector", "EditStarterQuestions", "ListContexts");
        assertThat(tools(main, NodeType.SQL_AGENT)).containsExactly("ExecuteSql");

        wire(universeId, main, NodeType.QUVI_BOT, List.of("ReadResources", "EditResources", "ListContexts"));

        migration.run(null);

        assertThat(tools(main, NodeType.QUVI_BOT)).containsExactly("ReadResources", "EditResources", "ListContexts");
    }

    @Test
    void aSplitToolAlreadyThereIsNotWiredTwice() {
        Long universeId = universeIdFor(2);
        versionService.createVersionForUniverse(universeId, "init");
        Long main = mainOf(universeId);
        wire(universeId, main, NodeType.QUVI_BOT, List.of("readqufeed", "ReadResources"));

        migration.run(null);

        assertThat(tools(main, NodeType.QUVI_BOT)).containsExactly("readqufeed", "ReadResources", "ReadPipelines",
                "ReadProspector", "ReadStarterQuestions");
    }

    private void wire(Long universeId, Long versionId, NodeType nodeType, List<String> tools) {
        NodeConfig nc = nodeConfigRepository.findByVersionIdAndNodeType(versionId, nodeType)
                .orElseGet(() -> NodeConfig.builder().universeId(universeId).versionId(versionId).nodeType(nodeType)
                        .build());
        nc.setToolNameList(tools);
        nodeConfigRepository.saveAndFlush(nc);
    }

    private List<String> tools(Long versionId, NodeType nodeType) {
        return nodeConfigRepository.findByVersionIdAndNodeType(versionId, nodeType).orElseThrow().getToolNameList();
    }

    private Long mainOf(Long universeId) {
        return versionService.findMainVersionForUniverse(universeId).orElseThrow().getVersionId();
    }
}
