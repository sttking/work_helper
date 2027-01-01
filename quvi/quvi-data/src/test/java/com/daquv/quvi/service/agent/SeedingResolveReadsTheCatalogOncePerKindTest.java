package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.dto.tool.ToolDefinition;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 배선이 한 행도 없는 version 의 resolve 는 기본 배선을 저장하든(쓸 수 있는 version) 메모리에서만
 * 짓든(쓰기가 막힌 version) node 가 몇 개든 prompt·tool 카탈로그를 종류별로 한 번만 읽고, prompt description 을 node
 * 마다 묻지 않는다. 쓰기가 막힌 빈 version 은 resolve 마다 메모리 시드를 다시 지으므로 node 당 조회가 그대로 되풀이된다.
 *
 * Rule: PL-C1
 */
class SeedingResolveReadsTheCatalogOncePerKindTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;
    private static final String TOOL = "ExecuteSql";

    private final NodeConfigRepository nodeConfigs = mock(NodeConfigRepository.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final ToolService toolService = mock(ToolService.class);
    private final PromptService promptService = mock(PromptService.class);
    private final NativeToolDefaults nativeToolDefaults = mock(NativeToolDefaults.class);
    private NodeConfigResolver resolver;

    @BeforeEach
    void setUp() {
        when(toolService.findActiveByScope(BRANCH)).thenReturn(List.of(
                Tool.builder().toolName(TOOL).description("product").parameters("{}").build()));
        when(nativeToolDefaults.isDefaultIn(TOOL, NodeType.SQL_AGENT)).thenReturn(true);
        when(promptService.findActiveByScope(BRANCH)).thenReturn(List.of(
                prompt(1L, NodeType.QUVI_BOT.getDefaultContextName()),
                prompt(2L, NodeType.SQL_AGENT.getDefaultContextName())));
        when(promptService.readContents(any())).thenReturn(Map.of());

        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.mainOf(UNIVERSE_ID)).thenReturn(MAIN);

        DefaultNodeConfigSeeder seeder = new DefaultNodeConfigSeeder(nodeConfigs, promptService, nativeToolDefaults);
        resolver = new NodeConfigResolver(nodeConfigs, versions, seeder, promptService, toolService,
                mock(ResponseFormatService.class), mock(McpToolService.class), versionResolver,
                mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());
    }

    @Test
    void aWriteLockedEmptyVersionBuildsItsDefaultsFromOneReadPerKindOnEveryResolve() {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version(LayerVersionStatus.PR_OPEN)));
        when(nodeConfigs.findByVersionId(BRANCH)).thenReturn(List.of());

        resolver.resolve(UNIVERSE_ID, BRANCH);
        assertSeeded(resolver.resolve(UNIVERSE_ID, BRANCH));

        verify(nodeConfigs, never()).saveAll(anyIterable());
        verify(promptService, never()).listDescriptions(anyString(), any());
        verify(promptService, times(2)).findActiveByScope(BRANCH);
        verify(toolService, times(2)).findActiveByScope(BRANCH);
    }

    @Test
    void aWritableEmptyVersionSavesItsDefaultsFromOneReadPerKind() {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version(LayerVersionStatus.ACTIVE)));
        List<NodeConfig> saved = new ArrayList<>();
        when(nodeConfigs.findByVersionId(BRANCH)).thenAnswer(inv -> List.copyOf(saved));
        when(nodeConfigs.saveAll(anyIterable())).thenAnswer(inv -> {
            Iterable<NodeConfig> rows = inv.getArgument(0);
            rows.forEach(saved::add);
            return saved;
        });

        assertSeeded(resolver.resolve(UNIVERSE_ID, BRANCH));

        assertThat(saved).isNotEmpty();
        verify(promptService, never()).listDescriptions(anyString(), any());
        verify(promptService, times(1)).findActiveByScope(BRANCH);
        verify(toolService, times(1)).findActiveByScope(BRANCH);
    }

    private static void assertSeeded(List<AgentStepConfig> steps) {
        Map<NodeType, AgentStepConfig> byNode = steps.stream()
                .collect(Collectors.toMap(AgentStepConfig::getNodeType, s -> s));
        assertThat(byNode.get(NodeType.QUVI_BOT).getSystemPromptDescription())
                .isEqualTo(DefaultPromptWiring.SYSTEM);
        assertThat(byNode.get(NodeType.SQL_AGENT).getToolDefinitions())
                .extracting(ToolDefinition::getName).containsExactly(TOOL);
    }

    private static LayerVersion version(LayerVersionStatus status) {
        return LayerVersion.builder().universeId(UNIVERSE_ID).branchName("b").status(status).build();
    }

    private static Prompt prompt(Long id, String name) {
        return Prompt.builder().promptId(id).promptName(name).description(DefaultPromptWiring.SYSTEM).build();
    }
}
