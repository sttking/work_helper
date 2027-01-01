package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.tool.ToolName;

/**
 * Purpose: invariant — the MCP surfaces offer only tools that run no LLM: the data agent's tools (AskData, the three that
 * continue it, GetResultPage over its answers) and the title suggestion are in no catalog and unknown to a call, every
 * other tool stays — the operator surface and the one door's operator half keep EditEval, which runs no Eval Case and so
 * no LLM — and the instructions name no such tool.
 *
 * Rule: MSF-I14
 */
class McpLlmFreeSurfaceTest {

    private static final List<String> LLM_TOOLS = List.of("AskData", "GetAnswer", "CancelAnswer", "AddToAnswer",
            "GetResultPage", "SuggestSavedSqlTitle");

    @Test
    void noCatalogOfTheDataSurfaceNamesAToolThatRunsAnLlm() {
        List<String> candidates = new ArrayList<>(McpDataPlaneService.catalogInOrder());
        candidates.addAll(McpScreenToolCatalog.names());
        candidates.addAll(McpStarterQuestionCatalog.names());

        assertThat(candidates).doesNotContainAnyElementsOf(LLM_TOOLS)
                .contains("ListTables", "GetTableSchema", "ExecuteSql", "RetrieveCodeMapping", "MakeDataResponse",
                        "CreateDataEndpoint", "CallDataEndpoint", "ReadDataEndpoint", "UpdateDataEndpoint", "ListDataEndpoints",
                        "DeleteDataEndpoint", "ShapedSql", "TablePreview", "ListSavedSql", "SaveSql");
        assertThat(McpDataPlaneService.catalog()).doesNotContainAnyElementsOf(LLM_TOOLS);
        LLM_TOOLS.forEach(tool -> assertThat(McpDataPlaneService.canonicalName(tool)).isEqualTo(tool));
    }

    @Test
    void theOperatorSurfaceKeepsEditEval_whichRunsNoLlm() {
        McpServerToolService service = new McpServerToolService(null, null, null, null, null, null, null,
                mock(McpToolRegistry.class), null);

        List<String> operatorTools = NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire).toList();

        assertThat(operatorTools).contains(ToolName.EDIT_EVAL.wire()).allMatch(name -> service.offers(McpSurface.BOT, name));
        assertThat(operatorTools).allMatch(name -> service.offers(McpSurface.ONE, name));
        assertThat(operatorTools).doesNotContainAnyElementsOf(LLM_TOOLS);
    }

    @Test
    void instructionsNameNoToolThatRunsAnLlm() {
        assertThat(McpServer.instructionsOf(McpSurface.DATA))
                .contains("ListTables", "ExecuteSql", "MakeDataResponse", "CreateDataEndpoint")
                .doesNotContain("AskData", "GetAnswer", "AddToAnswer", "GetResultPage");
        assertThat(McpServer.instructionsOf(McpSurface.ONE)).doesNotContain("AskData");
        assertThat(McpServer.quviBotGuide()).doesNotContain("EditEval");
    }
}
