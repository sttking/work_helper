package com.daquv.quvi.service.mcp.server;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the operator surface offers every tool the agent is given: no list in code narrows it, so a tool
 *          added to the agent reaches MCP clients too, an external MCP server's tool wired to the agent included. What a
 *          deployment keeps off it, it hides with a surface Tool Policy. A name that is neither a tool the agent can be
 *          given nor a registered external one is not this surface's, so calling it is a protocol error — another
 *          agent's tool (the Orchestrator's OpenInCanvas) included.
 *
 * Rule: MSF-C2
 */
class McpBotCatalogContractTest {

    @Test
    void everyOperatorToolIsOnTheOperatorSurface() throws Exception {
        List<String> operatorTools = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("seed/tools.yaml")) {
            for (JsonNode tool : JsonMappers.YAML.readTree(in).path("tools")) {
                for (JsonNode node : tool.path("defaultIn")) {
                    if ("QUVI_BOT".equals(node.asText())) {
                        operatorTools.add(tool.path("name").asText());
                    }
                }
            }
        }

        assertThat(operatorTools).isNotEmpty().contains("Skill", "ListSuggestions", "ReviewSuggestion", "AskUserQuestion");
        McpToolRegistry registry = mock(McpToolRegistry.class);
        when(registry.contains("remote__search")).thenReturn(true);
        McpServerToolService surface = new McpServerToolService(null, null, null, null, null, null, null, registry, null);

        assertThat(operatorTools).allMatch(name -> surface.offers(McpSurface.BOT, name));
        assertThat(surface.offers(McpSurface.BOT, "remote__search")).isTrue();
        assertThat(surface.offers(McpSurface.BOT, "noSuchTool")).isFalse();
        assertThat(surface.offers(McpSurface.BOT, "OpenInCanvas")).isFalse();
        assertThat(surface.offers(McpSurface.BOT, "SaveResultToFile")).isFalse();
    }
}
