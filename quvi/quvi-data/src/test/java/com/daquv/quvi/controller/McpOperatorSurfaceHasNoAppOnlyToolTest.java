package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.mcp.server.McpBotToolResults;
import com.daquv.quvi.service.mcp.server.McpEvalCatalog;
import com.daquv.quvi.service.mcp.server.McpDataToolRouter;
import com.daquv.quvi.service.mcp.server.McpEvalToolService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpStatelessHandles;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — the one door lists no tool that only a screen may call: a screen reads through the same
 *          tools the agent uses, so no listed tool is marked app-only.
 *
 * <p>The list is the one a curator gets: every tool the seed gives the agent plus the Eval tools the server adds itself,
 * passed through the controller's own list path.
 *
 * Rule: MSF-C2
 */
class McpOperatorSurfaceHasNoAppOnlyToolTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String VERSION = "2026-07-28";

    @BeforeEach
    void signIn() {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void noToolOnTheOperatorSurfaceIsMarkedAppOnly() throws Exception {
        JsonNode tools = doorToolList().path("tools");

        List<String> names = new ArrayList<>();
        tools.forEach(tool -> names.add(tool.path("name").asText()));
        // the list is the real one, not an empty pass: seed tools and the server's own Eval tools are on it
        assertThat(names).contains("ListTables", "ReadEval", McpEvalCatalog.TOOL_START_EVAL_RUN);
        assertThat(tools).noneMatch(McpOperatorSurfaceHasNoAppOnlyToolTest::appOnly);
    }

    private static boolean appOnly(JsonNode tool) {
        JsonNode visibility = tool.path("_meta").path("ui").path("visibility");
        return visibility.isArray() && visibility.size() == 1 && "app".equals(visibility.get(0).asText());
    }

    private JsonNode doorToolList() throws Exception {
        McpServerToolService tools = mock(McpServerToolService.class);
        when(tools.listTools(any())).thenAnswer(call -> seedOperatorTools());
        when(tools.offers(any(McpSurface.class), anyString())).thenReturn(true);
        McpStatelessHandles handles = mock(McpStatelessHandles.class);
        when(handles.prepare(any(), anyString(), any(), anyMap(), any()))
                .thenAnswer(i -> new McpStatelessHandles.Call(i.getArgument(3), null, null, null));
        when(handles.sessionFor(any(), any(), anyString(), any()))
                .thenAnswer(i -> new McpSession("s", McpSurface.ONE, i.getArgument(2), null, System.currentTimeMillis()));
        when(handles.rewriteToolList(any())).thenAnswer(i -> i.getArgument(0));
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.BOT.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        McpEvalToolService eval = new McpEvalToolService(null, null, policy, null, null, null);
        McpDataToolRouter dataTools = mock(McpDataToolRouter.class);
        when(dataTools.listTools(any(), any())).thenAnswer(call -> MAPPER.createObjectNode().set("tools",
                MAPPER.createArrayNode()));
        McpServerController controller = McpServerControllerBuilder.controller().toolService(tools).dataTools(dataTools)
                .handles(handles)
                .botToolResults(new McpBotToolResults()).evalTools(eval).build();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_LEGACY);
        request.addHeader("Authorization", "Bearer token");
        request.addHeader(McpServer.HEADER_PROTOCOL_VERSION, VERSION);
        request.addHeader(McpServer.HEADER_METHOD, "tools/list");
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        String params = "\"_meta\":{\"" + McpServer.META_PROTOCOL_VERSION + "\":\"" + VERSION + "\",\""
                + McpServer.META_CLIENT_CAPABILITIES + "\":{}}";
        ResponseEntity<?> response = controller.door(MAPPER.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{" + params + "}}"), request);
        return ((JsonNode) response.getBody()).path("result");
    }

    private static ObjectNode seedOperatorTools() {
        ArrayNode tools = MAPPER.createArrayNode();
        try (InputStream in = McpOperatorSurfaceHasNoAppOnlyToolTest.class.getClassLoader()
                .getResourceAsStream("seed/tools.yaml")) {
            for (JsonNode tool : JsonMappers.YAML.readTree(in).path("tools")) {
                for (JsonNode node : tool.path("defaultIn")) {
                    if ("QUVI_BOT".equals(node.asText())) {
                        ObjectNode entry = tools.addObject();
                        entry.put("name", tool.path("name").asText());
                        entry.put("description", "d");                        entry.putObject("inputSchema").put("type", "object");
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ObjectNode listed = MAPPER.createObjectNode();
        listed.set("tools", tools);
        return listed;
    }
}
