package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.filter.MdcFilter;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — MCP forward server 의 JSON-RPC 오류 envelope 는 요청 ID 를 {@code error.data.errorId} 로 싣고, 서버
 *          오류(5xx)는 문장 끝에도 그 ID 를 붙이며 거절(4xx)은 문장을 건드리지 않는다. 거절이 가져온 data 는 그대로 남는다.
 *
 * Rule: SS-I8
 */
class McpForwardErrorEnvelopesCarryErrorIdTest {

    private static final String REQUEST_ID = "req-1234";
    private static final Long UNIVERSE_ID = 901L;

    private McpServerStreamStore streams;
    private BranchContextService branches;
    private McpServerController controller;

    @BeforeEach
    void setUp() {
        MDC.put(MdcFilter.REQUEST_ID_KEY, REQUEST_ID);
        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        McpSessionStore sessions = new McpSessionStore(streams, 3600L);
        McpCustomContext custom = mock(McpCustomContext.class);
        when(custom.instructionsOf(any(), any(), any())).thenReturn("");
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        branches = mock(BranchContextService.class);
        controller = McpServerControllerBuilder.controller().oauthServer(mock(McpOAuthServer.class))
                .customContext(custom).sessionStore(sessions).streamStore(streams).settingService(settings)
                .branchContextService(branches).build();
        User operator = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(operator, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    private ResponseEntity<?> post(String body) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer token");
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        return controller.door(JsonMappers.DEFAULT.readTree(body), request);
    }

    @Test
    void aServerError_carriesTheIdInTheDataAndAtTheEndOfTheSentence() throws Exception {
        when(branches.mcpChannelPin(anyString(), anyLong())).thenThrow(new IllegalStateException("jdbc:internal-host"));

        ResponseEntity<?> response = post("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}");

        JsonNode error = ((JsonNode) response.getBody()).path("error");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(error.path("data").path("errorId").asText()).isEqualTo(REQUEST_ID);
        assertThat(error.path("message").asText()).endsWith("(error ID: " + REQUEST_ID + ")").doesNotContain("jdbc");
    }

    @Test
    void aRefusal_carriesTheIdOnlyInTheData() throws Exception {
        ResponseEntity<?> response = post("{\"jsonrpc\":\"2.0\",\"id\":1}");

        JsonNode error = ((JsonNode) response.getBody()).path("error");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.path("data").path("errorId").asText()).isEqualTo(REQUEST_ID);
        assertThat(error.path("message").asText()).isEqualTo("invalid JSON-RPC request");
    }

    @Test
    void aRefusalWithItsOwnData_keepsItAndAddsTheId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer token");
        request.addHeader(McpServer.HEADER_PROTOCOL_VERSION, "2099-01-01");
        request.addHeader(McpServer.HEADER_METHOD, "tools/list");
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);

        ResponseEntity<?> response = controller.door(JsonMappers.DEFAULT.readTree(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":{\""
                        + McpServer.META_PROTOCOL_VERSION + "\":\"2099-01-01\",\""
                        + McpServer.META_CLIENT_CAPABILITIES + "\":{}}}}"), request);

        JsonNode data = ((JsonNode) response.getBody()).path("error").path("data");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(data.path("errorId").asText()).isEqualTo(REQUEST_ID);
        assertThat(data.path("requested").asText()).isEqualTo("2099-01-01");
        assertThat(data.path("supported").isArray()).isTrue();
    }
}
