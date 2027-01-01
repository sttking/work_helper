package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ListTableHandler;
import com.daquv.quvi.agent.tool.QueryReadContext;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-01, MCP 데이터 표면의 ListTables 가 그 사람 Universe 의 main 을 잡고도 늘 「versionId is not set」
 * 으로 거절됐다. 조회 정책이 agent state 에서만 version 을 읽어, 데이터 표면 state 에 실린 main 을 보지 못했다.
 */
class McpDataSurfaceReadsMainVersionTest {

    private static final Long MAIN_VERSION_ID = 9L;

    @Test
    void listTablesReadsTheMainVersionTheDataSurfaceStateCarries() throws Exception {
        SemanticService semanticService = mock(SemanticService.class);
        when(semanticService.findSemanticLayerJsonByVersionId(MAIN_VERSION_ID)).thenReturn("""
                {"semantic_tables":[{"name":"ORDERS","description":"주문","columns":[{"name":"ID","column":"ID"}]}]}
                """);
        ListTableHandler handler = new ListTableHandler(
                new QueryReadContext(semanticService, null, QuviRuntimeConfiguration.builder().userId("u1").build()));
        McpDataAgentState state = new McpDataAgentState();
        state.setVersionId(MAIN_VERSION_ID);

        String result = whenSuccess("ListTables", handler.execute(state, "ListTables", Map.of()));

        assertThat(result).contains("\"success\":true").contains("ORDERS").doesNotContain("versionId is not set");
    }
}
