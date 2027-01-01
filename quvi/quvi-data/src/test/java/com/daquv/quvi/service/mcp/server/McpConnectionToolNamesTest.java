package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 설정의 MCP 연결 줄이 보이는 도구는 그 사람의 {@code tools/list} 가 싣는 것과 같은 판정을 탄다. Tool Policy 가
 * 닫은 도구는 빠지고, LLM 을 부르는 도구({@code AskData} 와 그 답을 잇는 도구)는 닫지 않아도 보이지 않는다.
 *
 * Rule: MSF-ID8
 */
class McpConnectionToolNamesTest {

    private static final String USER = "alice";

    @Test
    void aToolClosedByPolicyIsNotListed_andNoToolThatCallsAnLlmIsListed() {
        ToolCallGate gate = (user, tool) -> "ExecuteSql".equals(tool)
                ? ToolCallGate.Decision.deny("closed", "closed") : ToolCallGate.Decision.ALLOW;

        List<String> names = serviceWith(gate).toolNamesFor(USER);

        assertThat(names).contains("MakeDataResponse", "ListTables", "GetTableSchema", "RetrieveCodeMapping")
                .doesNotContain("ExecuteSql", "AskData", "GetResultPage", "GetAnswer", "CancelAnswer", "AddToAnswer");
        assertThat(names).isSubsetOf(McpDataPlaneService.catalog());
    }

    private static McpDataPlaneService serviceWith(ToolCallGate gate) {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(anyString())).thenReturn(gate);
        return new McpDataPlaneService(null, null, null, null, policies, JsonMappers.DEFAULT, new McpDataResponseTool(null, null, JsonMappers.DEFAULT, 1000), mock(AuditLogService.class), InquiryPurposeGate.OPEN);
    }
}
