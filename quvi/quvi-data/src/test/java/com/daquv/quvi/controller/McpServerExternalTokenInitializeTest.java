package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: incident — 2026-10-22 사내 q-play-quvi 에서 Keycloak 이 발급한 정상 토큰의 {@code initialize} 가 사유 로그 없이 401 이었다.
 * 필터는 외부 JWT 의 신원을 세웠는데 {@code initialize} 가 QUVI 발급 토큰({@code qvo.} 접두)만 "신원이 섰다"고 보고 외부 JWT 를
 * 곧장 401 로 보냈다.
 *
 * <p>잠그는 주장: 필터가 토큰으로 신원을 세운 {@code initialize} 는 접두와 무관하게 session 을 발급하고, 세우지 못한 JWT 는 사용자
 * 표면에서 401 이다. 막힌 token 도 login 한 줄을 남긴다 — token 이 댄 사람이 있으면 그 이름으로(AR-I4a).
 *
 * Rule: MSF-IA10
 */
class McpServerExternalTokenInitializeTest {

    private static final String JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln";
    private static final String INIT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";

    private McpServerStreamStore streams;
    private McpServerController controller;
    private AuditLogService audit;

    @BeforeEach
    void setUp() {
        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        McpSessionStore sessions = new McpSessionStore(streams, 3600L);
        McpOAuthServer oauth = mock(McpOAuthServer.class);
        when(oauth.challengeOf(any())).thenReturn("Bearer resource_metadata=\"https://quvi.example.com/prm\"");
        McpCustomContext custom = mock(McpCustomContext.class);
        when(custom.instructionsOf(any(), any(), any())).thenReturn("");
        audit = mock(AuditLogService.class);
        controller = McpServerControllerBuilder.controller().oauthServer(oauth).customContext(custom)
                .sessionStore(sessions).streamStore(streams).auditLogService(audit).build();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest request(String token) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        r.addHeader("Authorization", "Bearer " + token);
        return r;
    }

    private void signedInAs(User user) {
        QuviUserDetails details = new QuviUserDetails(user, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private ResponseEntity<?> initialize(MockHttpServletRequest request) throws Exception {
        JsonNode body = JsonMappers.DEFAULT.readTree(INIT);
        return controller.door(body, request);
    }

    @Test
    void aJwtTheFilterAuthenticated_getsASession() throws Exception {
        User kim = UserFixtures.createAdminUser();
        signedInAs(kim);
        MockHttpServletRequest request = request(JWT);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);

        ResponseEntity<?> response = initialize(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(McpServer.SESSION_HEADER)).isNotBlank();
        verify(audit).recordAs(kim.getUserId(), AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_MCP, true, null,
                null);
    }

    @Test
    void aJwtTheFilterRefused_is401WithTheInvalidTokenChallenge() throws Exception {
        MockHttpServletRequest request = request(JWT);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN, Boolean.TRUE);

        ResponseEntity<?> response = initialize(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getFirst("WWW-Authenticate")).contains("invalid_token");
        assertThat(response.getHeaders().getFirst(McpServer.SESSION_HEADER)).isNull();
    }

    @Test
    void aTokenNamingAPersonWhoCannotEnter_isRecordedAsABlockedLoginUnderThatPerson() throws Exception {
        MockHttpServletRequest request = request(JWT);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN, Boolean.TRUE);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_REFUSED_USER, "revoked-kim");

        ResponseEntity<?> response = initialize(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(audit).recordAs("revoked-kim", AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_MCP, false,
                "account unavailable", null);
    }

    @Test
    void aTokenThatCannotBeRead_isRecordedAsABlockedLoginWithNoKnownActor() throws Exception {
        MockHttpServletRequest request = request(JWT);
        request.setAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN, Boolean.TRUE);

        initialize(request);

        verify(audit).recordAs(null, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_MCP, false,
                "invalid token", null);
    }

    @Test
    void aJwtNobodyAuthenticated_isNotASessionEvenIfAPersonIsSignedIn() throws Exception {
        // 필터의 표시가 없으면 다른 전략이 세운 신원으로 사용자 표면이 열리지 않는다.
        signedInAs(UserFixtures.createAdminUser());

        ResponseEntity<?> response = initialize(request(JWT));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
