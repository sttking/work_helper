package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerToolService;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpStatelessHandles;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: boundary — an outside MCP client that still calls a renamed Eval tool by its former name (`ReadAgentTest`,
 *          `RunTest`, `SuggestAddTestCase`) reaches the current tool on the one door: Guardrail and the tool see the
 *          current name, so the same Tool Policy and Audit Log line apply. Any other name is passed on as it came.
 *
 * Rule: MSF-EV2
 */
class TheReadToolAnswersToItsFormerNameTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String VERSION = "2026-07-28";

    private final List<String> guarded = new ArrayList<>();
    private final List<String> dispatched = new ArrayList<>();
    private McpServerController controller;

    @BeforeEach
    void setUp() {
        McpServerToolService tools = mock(McpServerToolService.class);
        when(tools.offers(eq(McpSurface.ONE), anyString()))
                .thenAnswer(i -> List.of("ReadEval", "EditEval", "SuggestAddEvalCase").contains(i.<String>getArgument(1)));
        when(tools.callTool(any(), anyString(), anyMap())).thenAnswer(i -> {
            dispatched.add(i.getArgument(1));
            ObjectNode result = MAPPER.createObjectNode();
            result.putArray("content").addObject().put("type", "text").put("text", "{\"success\":true}");
            result.put("isError", false);
            return result;
        });
        McpStatelessHandles handles = mock(McpStatelessHandles.class);
        when(handles.prepare(any(), anyString(), any(), anyMap(), any()))
                .thenAnswer(i -> new McpStatelessHandles.Call(i.getArgument(3), null, null, null));
        when(handles.sessionFor(any(), any(), anyString(), any()))
                .thenAnswer(i -> new McpSession("s", McpSurface.ONE, i.getArgument(2), null, System.currentTimeMillis()));
        when(handles.finish(any(), anyString(), anyString(), any(), any(), any())).thenAnswer(i -> i.getArgument(5));
        GuardrailService guardrail = mock(GuardrailService.class);
        when(guardrail.guard(any(McpSurface.class), anyString(), anyString(), anyMap(), any())).thenAnswer(i -> {
            guarded.add(i.getArgument(2));
            return i.<Function<Map<String, Object>, JsonNode>>getArgument(4).apply(i.getArgument(3));
        });
        controller = McpServerControllerBuilder.controller().toolService(tools).handles(handles)
                .guardrailService(guardrail).build();

        User operator = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(operator, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theFormerNameRunsTheCurrentTool() throws Exception {
        JsonNode body = call("ReadAgentTest");

        assertThat(body.path("result").path("isError").asBoolean()).as(body.toString()).isFalse();
        assertThat(guarded).containsExactly("ReadEval");
        assertThat(dispatched).containsExactly("ReadEval");
    }

    @Test
    void aRenamedEditToolIsReachedByItsFormerNameToo() throws Exception {
        assertThat(call("RunTest").path("result").path("isError").asBoolean()).isFalse();
        assertThat(call("suggestaddtestcase").path("result").path("isError").asBoolean()).isFalse();

        assertThat(guarded).containsExactly("EditEval", "SuggestAddEvalCase");
        assertThat(dispatched).containsExactly("EditEval", "SuggestAddEvalCase");
    }

    @Test
    void anUnknownNameStaysUnknown() throws Exception {
        JsonNode body = call("ReadAgentTests");

        assertThat(body.path("error").path("message").asText()).contains("ReadAgentTests");
        assertThat(dispatched).isEmpty();
    }

    private JsonNode call(String tool) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer token");
        request.addHeader(McpServer.HEADER_PROTOCOL_VERSION, VERSION);
        request.addHeader(McpServer.HEADER_METHOD, "tools/call");
        request.addHeader(McpServer.HEADER_NAME, tool);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        String params = "\"_meta\":{\"" + McpServer.META_PROTOCOL_VERSION + "\":\"" + VERSION + "\",\""
                + McpServer.META_CLIENT_CAPABILITIES + "\":{}},\"name\":\"" + tool + "\",\"arguments\":{}";
        ResponseEntity<?> response = controller.door(MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
                + "\"tools/call\",\"params\":{" + params + "}}"), request);
        return (JsonNode) response.getBody();
    }
}
