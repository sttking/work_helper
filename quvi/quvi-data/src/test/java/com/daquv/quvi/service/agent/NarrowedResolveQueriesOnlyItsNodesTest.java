package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agentScope 로 좁힌 Branch resolve 는 범위 밖 node 의 복구(배선 치유·backfill)를 위해 prompt 를
 * 이름으로 묻지 않고, 범위 안 node 의 복구와 결과는 종류별 카탈로그를 한 번씩만 읽어 짓는다. 좁히지 않은 resolve 는 같은
 * 한 번의 읽기로 범위 밖 node 까지 복구한다.
 *
 * Rule: PL-C2
 */
class NarrowedResolveQueriesOnlyItsNodesTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;

    private final NodeConfigRepository nodeConfigs = mock(NodeConfigRepository.class);
    private final ToolService toolService = mock(ToolService.class);
    private final PromptService promptService = mock(PromptService.class);
    private NodeConfigResolver resolver;

    @BeforeEach
    void setUp() {
        // 둘 다 배선이 빈 행 — 하나는 BOT 범위 안, 하나는 밖. 나머지 non-optional node 는 행이 없어 backfill 대상이다.
        when(nodeConfigs.findByVersionId(BRANCH)).thenReturn(List.of(
                unwired(NodeType.QUVI_BOT), unwired(NodeType.SQL_AGENT)));
        when(toolService.findActiveByScope(BRANCH)).thenReturn(List.of());
        when(promptService.findActiveByScope(BRANCH)).thenReturn(List.of(
                prompt(1L, NodeType.QUVI_BOT.getDefaultContextName(), DefaultPromptWiring.SYSTEM),
                prompt(2L, NodeType.SQL_AGENT.getDefaultContextName(), DefaultPromptWiring.SYSTEM)));
        when(promptService.readContents(any())).thenReturn(Map.of());

        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.mainOf(UNIVERSE_ID)).thenReturn(MAIN);

        DefaultNodeConfigSeeder seeder = new DefaultNodeConfigSeeder(
                nodeConfigs, promptService, mock(NativeToolDefaults.class));
        resolver = new NodeConfigResolver(nodeConfigs, mock(LayerVersionRepository.class), seeder, promptService,
                toolService, mock(ResponseFormatService.class), mock(McpToolService.class), versionResolver,
                mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());
    }

    @Test
    void aNarrowedResolveRepairsOnlyItsNodesFromOneReadPerKind() {
        Map<NodeType, AgentStepConfig> steps =
                byNode(resolver.resolve(UNIVERSE_ID, BRANCH, Set.of(AgentType.BOT)));

        assertThat(steps.keySet()).containsExactlyInAnyOrder(NodeType.QUVI_BOT, NodeType.PROSPECTOR);
        assertThat(steps.get(NodeType.QUVI_BOT).getSystemPromptDescription())
                .isEqualTo(DefaultPromptWiring.SYSTEM);
        verify(promptService, never()).listDescriptions(anyString(), any());
        verify(promptService, times(1)).findActiveByScope(BRANCH);
        verify(toolService, times(1)).findActiveByScope(BRANCH);
    }

    @Test
    void anUnnarrowedResolveRepairsEveryNodeFromTheSameOneReadPerKind() {
        Map<NodeType, AgentStepConfig> steps = byNode(resolver.resolve(UNIVERSE_ID, BRANCH));

        assertThat(steps).containsKeys(NodeType.SQL_AGENT, NodeType.CONTEXT_COMPACT);
        assertThat(steps.get(NodeType.SQL_AGENT).getSystemPromptDescription())
                .isEqualTo(DefaultPromptWiring.SYSTEM);
        verify(promptService, never()).listDescriptions(anyString(), any());
        verify(promptService, times(1)).findActiveByScope(BRANCH);
        verify(toolService, times(1)).findActiveByScope(BRANCH);
    }

    private static Map<NodeType, AgentStepConfig> byNode(List<AgentStepConfig> steps) {
        return steps.stream().collect(Collectors.toMap(AgentStepConfig::getNodeType, s -> s));
    }

    private static NodeConfig unwired(NodeType nodeType) {
        return NodeConfig.builder()
                .universeId(UNIVERSE_ID)
                .versionId(BRANCH)
                .nodeType(nodeType)
                .contextName(nodeType.getDefaultContextName())
                .build();
    }

    private static Prompt prompt(Long id, String name, String description) {
        return Prompt.builder().promptId(id).promptName(name).description(description).build();
    }
}
