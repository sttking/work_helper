package com.daquv.quvi.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.service.auth.SystemExpiry;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.ThreadContextSnapshot;

/**
 * Purpose: boundary — 외부 발급자가 찍은 token 으로 데이터 표면에 온 요청을 서빙하며 남긴 Audit Log 줄은 그 token 의 jti 를 Token ID 로,
 * 그 token 을 받은 client({@code client_id}) 를 Acting client 로, 호출자가 보낸 {@code X-Request-Id} 를 요청 ID 로 들고 DB 에 앉는다 — 그 요청의 일을 다른
 * 스레드가 이어 남긴 줄도 같다. token 없이 온 요청의 줄은 두 칸이 비어 있다.
 *
 * Rule: AU-C7, AU-C16
 */
class AuditLineNamesTheRequestsTokenTest extends BaseIntegrationTest {

    private static final String JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln";

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private McpExternalIssuer external;
    private UserRoleService roles;
    private McpOAuthAuthenticationStrategy strategy;
    private String actor;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        actor = "token-line-" + UUID.randomUUID();
        external = mock(McpExternalIssuer.class);
        when(external.enabled()).thenReturn(true);
        roles = mock(UserRoleService.class);
        when(roles.authenticationOf("user1")).thenReturn(Optional.of(
                new UsernamePasswordAuthenticationToken("user1", null, List.of())));
        AttributeMappingService attributeMapping = mock(AttributeMappingService.class);
        when(attributeMapping.applyNames(any())).thenAnswer(inv -> inv.getArgument(0));
        strategy = new McpOAuthAuthenticationStrategy(mock(McpOAuthServer.class), external,
                mock(McpSessionStore.class), roles, mock(DeletedUserIdService.class),
                attributeMapping, new SystemExpiry(""), mock(ObjectProvider.class));
    }

    @AfterEach
    void leaveNoRequestBehind() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    @Test
    void aLineServingATokensCallCarriesItsJtiClientAndTheCallersRequestId() {
        serve(tokenRequest("call-7f3a"), "jti-1", "agent-client");

        auditLogService.recordAs(actor, "tool.AskData", "mcp-data", true, null, null);

        AuditLog row = only();
        assertThat(row.getTokenId()).isEqualTo("jti-1");
        assertThat(row.getActingClient()).isEqualTo("agent-client");
        assertThat(row.getRequestId()).isEqualTo("call-7f3a");
        assertThat(row.getChannel()).isEqualTo(AuditOrigin.CHANNEL_MCP);
    }

    @Test
    void aTokenNamingNoClientCarriesTheJtiAndNoActingClient() {
        serve(tokenRequest("call-own"), "jti-own", null);

        auditLogService.recordAs(actor, "tool.ExecuteSql", "mcp-data", true, null, null);

        AuditLog row = only();
        assertThat(row.getTokenId()).isEqualTo("jti-own");
        assertThat(row.getActingClient()).isNull();
    }

    @Test
    void aLineTheRequestsWorkLeavesOnAnotherThreadCarriesTheSameToken() throws Exception {
        serve(tokenRequest("call-fork"), "jti-fork", "agent-client");
        ThreadContextSnapshot submitter = ThreadContextSnapshot.capture();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture.runAsync(() -> {
                try (ThreadContextSnapshot.Binding bound = submitter.bind()) {
                    auditLogService.recordAs(actor, "tool.Fork", null, true, null, null);
                }
            }, pool).join();
        } finally {
            pool.shutdownNow();
        }

        AuditLog row = only();
        assertThat(row.getTokenId()).isEqualTo("jti-fork");
        assertThat(row.getActingClient()).isEqualTo("agent-client");
        assertThat(row.getRequestId()).isEqualTo("call-fork");
    }

    @Test
    void aRequestWithNoTokenLeavesBothEmpty() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader("X-Request-Id", "call-none");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        auditLogService.recordAs(actor, "tool.AskData", "mcp-data", false, "authentication required", null);

        AuditLog row = only();
        assertThat(row.getTokenId()).isNull();
        assertThat(row.getActingClient()).isNull();
        assertThat(row.getRequestId()).isEqualTo("call-none");
    }

    private static MockHttpServletRequest tokenRequest(String requestId) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.setServletPath(McpServer.ENDPOINT_DATA);
        request.addHeader("Authorization", "Bearer " + JWT);
        request.addHeader("X-Request-Id", requestId);
        return request;
    }

    // 인증 필터가 하는 대로 — token 을 검증해 신원을 세우고, 그 요청을 이 스레드의 요청으로 둔다.
    private void serve(MockHttpServletRequest request, String jti, String client) {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(
                new McpExternalIssuer.Access("user1", "User One", null, jti, client)));
        Authentication authentication = strategy.authenticate(request);
        assertThat(authentication).isNotNull();
        SecurityContextHolder.getContext().setAuthentication(authentication);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private AuditLog only() {
        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10)).getContent();
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }
}
