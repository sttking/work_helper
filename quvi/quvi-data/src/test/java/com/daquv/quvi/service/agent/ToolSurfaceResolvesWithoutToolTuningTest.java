package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 응답 규칙을 걸지 않는 tool 표면(사람이 누른 적용)이 쓰는 resolve 는 Branch 에서도 Tool Tuning 설명을
 * 입히지 않는다. 같은 Branch 를 Tool Tuning 과 함께 풀면 튜닝된 설명이 선다 — 한쪽만 튜닝된 표면이 생기지 않게.
 *
 * Rule: CTX-C13
 */
class ToolSurfaceResolvesWithoutToolTuningTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;
    private static final String BODY = "{\"descriptions\":{\"ExecuteSql\":\"tuned sql\"},\"responses\":[]}";

    private NodeConfigResolver resolver;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(BRANCH)).thenReturn(Optional.of(LayerVersion.builder().branchName("tune-1").build()));
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(BRANCH), "body")).thenReturn(BODY);

        ToolService toolService = mock(ToolService.class);
        when(toolService.findActiveByScope(BRANCH)).thenReturn(List.of(tool("ExecuteSql"), tool("GetContext")));

        NodeConfigRepository nodeConfigs = mock(NodeConfigRepository.class);
        NodeConfig bot = NodeConfig.builder().universeId(UNIVERSE_ID).versionId(BRANCH)
                .nodeType(NodeType.QUVI_BOT).build();
        bot.setToolNameList(List.of("ExecuteSql", "GetContext"));
        when(nodeConfigs.findByVersionId(BRANCH)).thenReturn(List.of(bot));

        DefaultNodeConfigSeeder seeder = mock(DefaultNodeConfigSeeder.class);
        when(seeder.buildDefault(any(), any(), any(), any(), any())).thenAnswer(inv -> NodeConfig.builder()
                .universeId(inv.getArgument(0)).nodeType(inv.getArgument(1)).versionId(inv.getArgument(2)).build());

        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.mainOf(UNIVERSE_ID)).thenReturn(MAIN);

        resolver = new NodeConfigResolver(nodeConfigs, mock(LayerVersionRepository.class), seeder,
                mock(PromptService.class), toolService, mock(ResponseFormatService.class), mock(McpToolService.class),
                versionResolver, mock(WiringVersioning.class),
                new ToolTuningService(textStore, versions, mock(VersionWriteGuard.class),
                        mock(ToolMainRepository.class), mock(McpToolService.class)), new NativeToolDefaults());
    }

    @Test
    void aBranchResolvedWithoutToolTuningKeepsTheProductOwnedDescriptions() {
        assertThat(botDescriptions(resolver.resolve(UNIVERSE_ID, BRANCH, Set.of(AgentType.BOT), false)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "ExecuteSql", "product ExecuteSql",
                        "GetContext", "product GetContext"));
    }

    @Test
    void theSameBranchResolvedWithToolTuningCarriesItsDescriptions() {
        assertThat(botDescriptions(resolver.resolve(UNIVERSE_ID, BRANCH, Set.of(AgentType.BOT))))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "ExecuteSql", "tuned sql",
                        "GetContext", "product GetContext"));
    }

    private static Map<String, String> botDescriptions(List<AgentStepConfig> steps) {
        return AgentStepConfig.linkedToolDefinitions(steps, NodeType.QUVI_BOT).stream()
                .collect(Collectors.toMap(ToolDefinition::getName, ToolDefinition::getDescription));
    }

    private static Tool tool(String name) {
        return Tool.builder().toolName(name).description("product " + name).parameters("{}").build();
    }
}
