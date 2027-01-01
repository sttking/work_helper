package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolDeferral;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-08, chat and an MCP client offered RegisterVoc only when the user typed "VOC": the tool's
 * description, which says when to offer it, is read only after the tool is expanded, and the deferred list showed it by
 * name alone under "Other", while an MCP client opens tool definitions on demand too. The moment to offer it now stands
 * where it is read before expansion: as a group line in chat's deferred list and in the data surface's instructions.
 *
 * Rule: VOC-C12
 */
class RegisterVocOfferTimingIsReadBeforeExpansionTest {

    private static ToolDefinition tool(String name) {
        return ToolDefinition.builder().name(name).description(name + " does something. More.").parameters(Map.of())
                .build();
    }

    @Test
    void chatsDeferredListCarriesTheMomentToOfferIt() {
        List<ToolDefinition> linked = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            linked.add(tool("Tool" + i));
        }
        linked.add(tool(McpVocCatalog.TOOL_REGISTER_VOC));

        String catalog = ToolDeferral.of(NodeType.ORCHESTRATOR, linked, List.of()).catalog();

        assertThat(catalog).contains("- " + McpVocCatalog.GROUP + ": " + McpVocCatalog.TOOL_REGISTER_VOC + " — "
                + McpVocCatalog.WHEN);
    }

    @Test
    void theDataSurfaceInstructionsCarryTheMomentToOfferIt() {
        assertThat(McpServer.INSTRUCTIONS_DATA).contains("RegisterVoc").contains(McpVocCatalog.WHEN);
    }
}
