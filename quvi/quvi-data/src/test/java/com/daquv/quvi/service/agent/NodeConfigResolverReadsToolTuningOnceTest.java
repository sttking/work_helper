package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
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
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Branch scope 의 resolve 는 node 에 걸린 tool 이 몇 개든 그 version 의 Tool Tuning 을 text_store 에서
 * 한 번만 읽고, 읽은 설명은 해당 tool 에만 입힌다.
 *
 * Rule: PL-C1
 */
class NodeConfigResolverReadsToolTuningOnceTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long BRANCH = 11L;
    private static final String BODY =
            "{\"descriptions\":{\"ExecuteSql\":\"tuned sql\",\"SearchTable\":\"tuned search\"},\"responses\":[]}";

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final ToolService toolService = mock(ToolService.class);

    @Test
    void branchResolveReadsToolTuningOnceForAllTools() {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(LayerVersion.builder().branchName("tune-1").build()));
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(BRANCH), "body")).thenReturn(BODY);
        when(toolService.findActiveByScope(BRANCH)).thenReturn(List.of(
                tool("ExecuteSql"), tool("SearchTable"), tool("ListColumns"), tool("Describe")));

        ToolTuningService toolTuning = new ToolTuningService(textStore, versions, mock(VersionWriteGuard.class),
                mock(ToolMainRepository.class), mock(McpToolService.class));
        NodeConfigResolver resolver = new NodeConfigResolver(
                mock(NodeConfigRepository.class), mock(LayerVersionRepository.class),
                mock(DefaultNodeConfigSeeder.class), mock(PromptService.class), toolService,
                mock(ResponseFormatService.class), mock(McpToolService.class), mock(ContextVersionResolver.class),
                mock(WiringVersioning.class), toolTuning, new NativeToolDefaults());

        AgentStepConfig step = resolver.resolveOne(
                toolCallingNode(List.of("ExecuteSql", "SearchTable", "ListColumns", "Describe")), BRANCH);

        Map<String, String> descriptions = step.getToolDefinitions().stream()
                .collect(Collectors.toMap(ToolDefinition::getName, ToolDefinition::getDescription));
        assertThat(descriptions).containsExactlyInAnyOrderEntriesOf(Map.of(
                "ExecuteSql", "tuned sql",
                "SearchTable", "tuned search",
                "ListColumns", "product ListColumns",
                "Describe", "product Describe"));
        verify(textStore, times(1)).read(any(), anyString(), anyString());
    }

    private static Tool tool(String name) {
        return Tool.builder().toolName(name).description("product " + name).parameters("{}").build();
    }

    private static NodeConfig toolCallingNode(List<String> toolNames) {
        NodeType nodeType = Arrays.stream(NodeType.values())
                .filter(NodeType::isToolCalling)
                .findFirst()
                .orElseThrow();
        NodeConfig nc = NodeConfig.builder()
                .universeId(UNIVERSE_ID)
                .versionId(BRANCH)
                .nodeType(nodeType)
                .build();
        nc.setToolNameList(toolNames);
        return nc;
    }
}
