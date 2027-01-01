package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551) Branch·이중화에서 두 resolve 가 같은 version 의 PROSPECTOR 행을 동시에 만들면
 * 진 쪽 resolve 가 (version, node_type) 유일 제약 예외로 실패했다. 진 쪽은 이긴 쪽이 만든 행을 다시 읽어 수렴해야 한다.
 */
class SystemManagedNodeCreationRaceTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;

    @Test
    void theLosingResolveOfAConcurrentProspectorCreationReadsTheWinnersRowInsteadOfFailing() {
        // 저장소는 (version, node_type) 유일 제약을 흉내 낸다 — 이미 있는 node 를 다시 저장하면 거절한다.
        List<NodeConfig> stored = new ArrayList<>(List.of(row(NodeType.SQL_AGENT)));
        NodeConfigRepository nodeConfigs = mock(NodeConfigRepository.class);
        when(nodeConfigs.findByVersionId(BRANCH)).thenAnswer(inv -> {
            List<NodeConfig> snapshot = List.copyOf(stored);
            // 이 resolve 가 읽은 직후 다른 resolve 가 PROSPECTOR 를 먼저 만든다.
            if (stored.stream().noneMatch(nc -> nc.getNodeType() == NodeType.PROSPECTOR)) {
                stored.add(row(NodeType.PROSPECTOR));
            }
            return snapshot;
        });
        when(nodeConfigs.save(any(NodeConfig.class))).thenAnswer(inv -> {
            NodeConfig nc = inv.getArgument(0);
            if (stored.stream().anyMatch(s -> s.getNodeType() == nc.getNodeType())) {
                throw new DataIntegrityViolationException("duplicate (version, node_type)");
            }
            stored.add(nc);
            return nc;
        });

        List<AgentStepConfig> steps = resolver(nodeConfigs).resolve(UNIVERSE_ID, BRANCH);

        assertThat(steps).extracting(AgentStepConfig::getNodeType)
                .containsOnlyOnce(NodeType.PROSPECTOR)
                .contains(NodeType.SQL_AGENT, NodeType.QUVI_BOT);
        assertThat(stored).filteredOn(nc -> nc.getNodeType() == NodeType.PROSPECTOR).hasSize(1);
    }

    private static NodeConfigResolver resolver(NodeConfigRepository nodeConfigs) {
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(BRANCH)).thenReturn(Optional.of(LayerVersion.builder()
                .universeId(UNIVERSE_ID).branchName("b").status(LayerVersionStatus.ACTIVE).build()));
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.mainOf(UNIVERSE_ID)).thenReturn(MAIN);
        PromptService promptService = mock(PromptService.class);
        DefaultNodeConfigSeeder seeder = new DefaultNodeConfigSeeder(nodeConfigs, promptService,
                mock(NativeToolDefaults.class));
        return new NodeConfigResolver(nodeConfigs, versions, seeder, promptService, mock(ToolService.class),
                mock(ResponseFormatService.class), mock(McpToolService.class), versionResolver,
                mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());
    }

    private static NodeConfig row(NodeType nodeType) {
        return NodeConfig.builder()
                .universeId(UNIVERSE_ID)
                .versionId(BRANCH)
                .nodeType(nodeType)
                .contextName(nodeType.getDefaultContextName())
                .build();
    }
}
