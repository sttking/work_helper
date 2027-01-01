package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.tool.ToolService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 도구를 부르는 node 는 도구가 없을 때도 null 이 아니라 빈 목록을 받는다. 이름이 비었을 때는 null,
 *          이름이 하나도 해석되지 않을 때는 빈 목록이던 두 경우가 같아야 소비자가 null 검사를 따로 하지 않는다.
 *          node type 을 하나씩 적지 않고 {@code isToolCalling()} 전부를 돌아, node 가 늘어도 이 약속이 지켜진다.
 *
 * Rule: MC-C3
 */
class NodeConfigResolverToolDefinitionsTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long VERSION_ID = 10L;

    private NodeConfigResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new NodeConfigResolver(
                mock(NodeConfigRepository.class), mock(LayerVersionRepository.class),
                mock(DefaultNodeConfigSeeder.class), mock(PromptService.class), mock(ToolService.class),
                mock(ResponseFormatService.class), mock(McpToolService.class), mock(ContextVersionResolver.class),
                mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());
    }

    static Stream<NodeType> toolCallingNodes() {
        return Arrays.stream(NodeType.values()).filter(NodeType::isToolCalling);
    }

    static Stream<NodeType> nodesThatDoNotCallTools() {
        return Arrays.stream(NodeType.values()).filter(type -> !type.isToolCalling());
    }

    private static NodeConfig config(NodeType nodeType, List<String> toolNames) {
        NodeConfig nc = NodeConfig.builder()
                .universeId(UNIVERSE_ID)
                .versionId(VERSION_ID)
                .nodeType(nodeType)
                .build();
        nc.setToolNameList(toolNames);
        return nc;
    }

    @ParameterizedTest
    @MethodSource("toolCallingNodes")
    void toolCallingNodeWithoutToolNames_getsEmptyList(NodeType nodeType) {
        AgentStepConfig step = resolver.resolveOne(config(nodeType, List.of()), VERSION_ID);

        assertThat(step.getToolDefinitions()).isNotNull().isEmpty();
    }

    @ParameterizedTest
    @MethodSource("toolCallingNodes")
    void toolCallingNodeWhoseNamesResolveToNothing_getsEmptyList(NodeType nodeType) {
        AgentStepConfig step = resolver.resolveOne(config(nodeType, List.of("RetiredTool")), VERSION_ID);

        assertThat(step.getToolDefinitions()).isNotNull().isEmpty();
    }

    @ParameterizedTest
    @MethodSource("nodesThatDoNotCallTools")
    void nodeThatDoesNotCallTools_stillCarriesNoToolList(NodeType nodeType) {
        AgentStepConfig step = resolver.resolveOne(config(nodeType, List.of()), VERSION_ID);

        assertThat(step.getToolDefinitions()).isNull();
    }
}
