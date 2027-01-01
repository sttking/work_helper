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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.McpBranchPointerRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.branchcontext.McpBranchPointerStore;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 채널 포인터를 읽지 못한 {@code initialize} 는 pin 없는 session 을 내주지 않고 실패한다. pin 없음은 main pin 과
 * 같은 길로 떨어져, 낡은 포인터가 지워지고 read 가 포인터가 가리키던 branch 가 아닌 main 을 보기 때문이다. session 없는 revision 의
 * {@code server/discover} 도 같은 포인터를 읽고, 읽지 못하면 실패한다.
 *
 * Rule: MSF-I2
 */
class McpServerBranchPinFailureTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String INIT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";

    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private BranchContextService branches;
    private McpCustomContext custom;
    private McpServerController controller;

    @BeforeEach
    void setUp() {
        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        McpOAuthServer oauth = mock(McpOAuthServer.class);
        custom = mock(McpCustomContext.class);
        when(custom.instructionsOf(any(), any(), any())).thenReturn("");
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        branches = mock(BranchContextService.class);
        controller = McpServerControllerBuilder.controller().oauthServer(oauth).customContext(custom)
                .sessionStore(sessions).streamStore(streams).settingService(settings).branchContextService(branches)
                .build();
        User operator = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(operator, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    private ResponseEntity<?> initialize() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer token");
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        JsonNode body = JsonMappers.DEFAULT.readTree(INIT);
        return controller.door(body, request);
    }

    @Test
    void initializeFailsWhenTheChannelPointerCannotBeRead_andLeavesNoSession() throws Exception {
        when(branches.mcpChannelPin(anyString(), anyLong())).thenThrow(new IllegalStateException("db down"));

        ResponseEntity<?> response = initialize();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getHeaders().getFirst(McpServer.SESSION_HEADER)).isNull();
        assertThat(((JsonNode) response.getBody()).path("error").path("code").asInt())
                .isEqualTo(McpServer.ERR_INTERNAL);
    }

    @Test
    void aReadThatFailsAtThePointersOwnStorageRefusesTheConnectionInsteadOfPinningMain() throws Exception {
        McpBranchPointerRepository rows = mock(McpBranchPointerRepository.class);
        when(rows.findByUserIdAndUniverseId(anyString(), anyLong())).thenThrow(new IllegalStateException("db down"));
        BranchContextService overBrokenStorage = new BranchContextService(mock(SlVersionService.class), null, null,
                null, new McpBranchPointerStore(rows));
        when(branches.mcpChannelPin(anyString(), anyLong())).thenAnswer(inv ->
                overBrokenStorage.mcpChannelPin(inv.getArgument(0), inv.getArgument(1)));

        ResponseEntity<?> opened = initialize();

        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(opened.getHeaders().getFirst(McpServer.SESSION_HEADER)).isNull();
        assertThat(discover().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private ResponseEntity<?> discover() throws Exception {
        String version = McpServer.STATELESS_PROTOCOL_VERSIONS.iterator().next();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer token");
        request.addHeader(McpServer.HEADER_PROTOCOL_VERSION, version);
        request.addHeader(McpServer.HEADER_METHOD, "server/discover");
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        JsonNode body = JsonMappers.DEFAULT.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\","
                + "\"params\":{\"_meta\":{\"" + McpServer.META_PROTOCOL_VERSION + "\":\"" + version + "\",\""
                + McpServer.META_CLIENT_CAPABILITIES + "\":{}}}}");
        return controller.door(body, request);
    }

    @Test
    void discoverWritesItsInstructionsForThePinnedBranch_andFailsWhenThePointerCannotBeRead() throws Exception {
        when(branches.mcpChannelPin(anyString(), anyLong()))
                .thenReturn(new BranchContextService.BranchSnapshot(20L, "fix-sales", false));
        when(custom.instructionsOf(any(), any(), any())).thenAnswer(inv ->
                "pinned to " + inv.<McpSession>getArgument(2).getPinnedVersionId());

        assertThat(((JsonNode) discover().getBody()).path("result").path("instructions").asText())
                .isEqualTo("pinned to 20");

        when(branches.mcpChannelPin(anyString(), anyLong())).thenThrow(new IllegalStateException("db down"));
        assertThat(discover().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void initializeWithNoPointerStillOpensASessionOnMain() throws Exception {
        when(branches.mcpChannelPin(anyString(), anyLong())).thenReturn(null);

        ResponseEntity<?> response = initialize();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(McpServer.SESSION_HEADER)).isNotBlank();
    }
}
