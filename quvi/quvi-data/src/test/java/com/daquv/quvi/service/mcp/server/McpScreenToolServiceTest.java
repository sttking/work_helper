package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the screen tool family is uniform: every tool it holds is listed app-only, an undeclared argument is
 * refused before the tool runs, a refusal is a sentence and one audit line, and a failure nobody expected is not turned into a
 * sentence here (the outer fence of tools/call owns it).
 *
 * Rule: MSF-SC2
 */
class McpScreenToolServiceTest {

    private final AuditLogService audit = mock(AuditLogService.class);
    private final ToolPolicyService policy = mock(ToolPolicyService.class);

    private McpScreenTool tool(String name, RuntimeException failure) {
        return new McpScreenTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "test tool";
            }

            @Override
            public ObjectNode inputSchema() {
                ObjectNode schema = JsonMappers.DEFAULT.createObjectNode().put("type", "object");
                schema.putObject("properties").putObject("value").put("type", "string");
                return schema;
            }

            @Override
            public JsonNode call(String userId, Map<String, Object> arguments) {
                if (failure != null) {
                    throw failure;
                }
                return JsonMappers.DEFAULT.createObjectNode().put("echo", String.valueOf(arguments.get("value")));
            }
        };
    }

    private McpScreenToolService service(McpScreenTool... tools) {
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        return new McpScreenToolService(List.of(tools), policy, audit);
    }

    @Test
    void everyToolIsListedAppOnly_inRegistrationOrder() {
        McpScreenToolService service = service(tool("First", null), tool("Second", null));

        JsonNode listed = service.listTools("user1").path("tools");

        assertThat(listed).extracting(t -> t.path("name").asText()).containsExactly("First", "Second");
        listed.forEach(t -> assertThat(t.path("_meta").path("ui").path("visibility").toString())
                .isEqualTo("[\"app\"]"));
    }

    @Test
    void twoToolsOfOneNameCannotBothBeRegistered() {
        assertThatThrownBy(() -> service(tool("Same", null), tool("Same", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aToolThatRefusesWithASentence_isAFailedCallWithThatSentenceAndOneAuditLine() {
        McpScreenToolService service = service(tool("Refuses",
                new BusinessException(ExceptionMessage.INVALID_INPUT, "no good")));

        JsonNode result = service.callTool("user1", "Refuses", Map.of("value", "x"), "user1");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("no good");
        verify(audit).recordAs(eq("user1"), eq("tool.Refuses"), any(), eq(false), any(), any());
    }

    @Test
    void aFailureNobodyExpected_isLeftToTheOuterFence() {
        McpScreenToolService service = service(tool("Breaks", new IllegalStateException("db down")));

        assertThatThrownBy(() -> service.callTool("user1", "Breaks", Map.of(), "user1"))
                .isInstanceOf(IllegalStateException.class);
        verify(audit, never()).recordAs(anyString(), anyString(), any(), anyBoolean(), any(), any());
    }

    @Test
    void theAuditLineCarriesTheArgumentsAsGiven() {
        McpScreenToolService service = service(tool("Echo", null));

        service.callTool("user1", "Echo", Map.of("value", "x"), "user1");

        verify(audit).recordAs("user1", "tool.Echo", McpSurface.DATA.getServerName(), true, null, "value=x");
    }
}
