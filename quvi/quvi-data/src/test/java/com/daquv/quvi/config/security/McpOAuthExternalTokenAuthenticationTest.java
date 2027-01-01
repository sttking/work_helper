package com.daquv.quvi.config.security;

import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.BusinessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.user.DelegatedActor;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.auth.SystemExpiry;

/**
 * Purpose: invariant — 외부 발급자의 token 은 그 사람이 QUVI 에 등록돼 있을 때만 신원이 된다(등록된 사용자만 들어온다). 없는 사람은
 * 거절하고 만들지 않는다. 검증을 못 넘긴 외부 token 은 다른 전략이 신원을 세우지 못하게 표시를
 * 남기고, 외부 발급자를 설정하지 않은 배포에서는 이 전략이 JWT 를 건드리지 않는다. 사람의 속성은 그 token 에서 온다.
 *
 * Rule: AR-C15, AR-I3, MSF-IA10, MSF-ID1, MSF-ID3, UNI-A4
 */
class McpOAuthExternalTokenAuthenticationTest {

    private static final String JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln";
    private static final McpExternalIssuer.Access KIM = new McpExternalIssuer.Access("kim@acme.com", "Kim", null);

    private McpOAuthServer server;
    private McpExternalIssuer external;
    private McpSessionStore sessions;
    private UserRoleService roles;
    private AttributeMappingService attributeMapping;
    private UniverseAssignmentService universe;
    private McpOAuthAuthenticationStrategy strategy;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        server = mock(McpOAuthServer.class);
        external = mock(McpExternalIssuer.class);
        sessions = mock(McpSessionStore.class);
        roles = mock(UserRoleService.class);
        when(roles.actorFor(any())).thenReturn(DelegatedActor.refused(DelegatedActor.Kind.NOT_REGISTERED));
        attributeMapping = mock(AttributeMappingService.class);
        universe = mock(UniverseAssignmentService.class);
        ObjectProvider<UniverseAssignmentService> universeProvider = mock(ObjectProvider.class);
        when(universeProvider.getObject()).thenReturn(universe);
        when(external.enabled()).thenReturn(true);
        strategy = new McpOAuthAuthenticationStrategy(server, external, sessions, roles, mock(DeletedUserIdService.class),
                attributeMapping, new SystemExpiry(""), universeProvider);
    }

    @AfterEach
    void clear() {
        RequestAttributeContext.clear();
    }

    private static MockHttpServletRequest request(String path, String token) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", path);
        // 표면 판정(AntPathRequestMatcher)은 servlet path 를 읽는다.
        r.setServletPath(path);
        r.addHeader("Authorization", "Bearer " + token);
        return r;
    }

    private static Authentication authenticated(String userId) {
        return new UsernamePasswordAuthenticationToken(userId, null, List.of());
    }

    @Test
    void aVerifiedExternalTokenOfARegisteredUserIsTheIdentity() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        MockHttpServletRequest request = request("/mcp/data", JWT);

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNotNull();
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isNull();
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void aPersonNotRegisteredInQuvi_isRefused() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.empty());
        MockHttpServletRequest request = request("/mcp/data", JWT);

        assertThat(strategy.authenticate(request)).isNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY)).isNull();
    }

    @Test
    void anExternalTokenThatFailsVerification_marksTheRequestSoNoOtherStrategyStandsIn() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.empty());
        MockHttpServletRequest request = request("/mcp/data", JWT);

        assertThat(strategy.authenticate(request)).isNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void withoutAConfiguredIssuer_aJwtIsNotThisStrategysBusiness() {
        when(external.enabled()).thenReturn(false);
        MockHttpServletRequest request = request("/mcp/data", JWT);

        assertThat(strategy.authenticate(request)).isNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isNull();
        verify(external, never()).verify(any(), any());
    }

    @Test
    void theAttributesComeFromTheToken_notFromAnythingTheClientSent() {
        String wire = RequestAttributeWire.encode(Map.of("dept", "d-10"));
        when(external.verify(JWT, McpSurface.ONE))
                .thenReturn(Optional.of(new McpExternalIssuer.Access("kim@acme.com", "Kim", wire)));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        MockHttpServletRequest request = request("/mcp/data", JWT);
        request.addHeader("X-Quvi-User-Attributes", "client-supplied");

        strategy.authenticate(request);

        verify(attributeMapping).applyNames(eq(Map.of("dept", "d-10")));
    }

    /** 외부 token 이 서명한 속성으로 매 호출 범위 Assignment Condition 을 돌린다. */
    @Test
    void anExternalToken_runsTheUniverseAssignmentOnItsAttributes() {
        String wire = RequestAttributeWire.encode(Map.of("department", "비즈니스팀", "groups", List.of("quvi-operators")));
        when(external.verify(JWT, McpSurface.ONE))
                .thenReturn(Optional.of(new McpExternalIssuer.Access("kim@acme.com", "Kim", wire)));
        when(attributeMapping.applyNames(any())).thenAnswer(inv -> inv.getArgument(0));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));

        Authentication result = strategy.authenticate(request("/mcp/data", JWT));

        assertThat(result).isNotNull();
        verify(universe).reassign(eq("kim@acme.com"), any(RequestAttributes.class));
    }

    /** 조건 배정이 거절돼도 사람은 선 자리에 남고 호출은 선다 — 로그인·앞단 인증 입구와 같다. */
    @Test
    void aRefusedAssignmentByCondition_leavesThePersonWhereTheyStand_andTheCallStands() {
        String wire = RequestAttributeWire.encode(Map.of("department", "비즈니스팀"));
        when(external.verify(JWT, McpSurface.ONE))
                .thenReturn(Optional.of(new McpExternalIssuer.Access("kim@acme.com", "Kim", wire)));
        when(attributeMapping.applyNames(any())).thenAnswer(inv -> inv.getArgument(0));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        when(universe.reassign(eq("kim@acme.com"), any(RequestAttributes.class)))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "Universe 42 에 비활성 소스가 있습니다."));

        Authentication result = strategy.authenticate(request("/mcp/data", JWT));

        assertThat(result).isNotNull();
    }

    /** 조건 배정이 사람을 옮긴 호출은 옮겨 간 Universe 로 선다. */
    @Test
    void aCallWhoseAssignmentConditionMovedThePerson_standsWhereThePersonWasMoved() {
        Authentication before = authenticated("kim@acme.com");
        Authentication after = authenticated("kim@acme.com");
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(before), Optional.of(after));
        when(universe.reassign(eq("kim@acme.com"), any(RequestAttributes.class))).thenReturn(7L);

        assertThat(strategy.authenticate(request("/mcp/data", JWT))).isSameAs(after);
    }

    /** 바뀐 것이 없는 호출은 그 사람을 한 번만 읽는다 — 이 입구는 tools/call 마다 돈다. */
    @Test
    void aCallThatChangesNothing_readsThePersonOnce() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        // 옮기지 않았으면 null 이다 — mock 의 기본값(0L)은 옮긴 것으로 읽힌다.
        when(universe.reassign(eq("kim@acme.com"), any(RequestAttributes.class))).thenReturn(null);

        assertThat(strategy.authenticate(request("/mcp/data", JWT))).isNotNull();

        verify(roles, times(1)).authenticationOf("kim@acme.com");
    }

    @Test
    void aPersonQuviRefuses_isNeverAssigned() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.empty());

        assertThat(strategy.authenticate(request("/mcp/data", JWT))).isNull();

        verify(universe, never()).reassign(anyString(), any());
    }

    @Test
    void aQuviIssuedTokenNeverRunsTheAssignment() {
        String qvo = "qvo.payload.sig";
        when(server.verifyAccess(qvo, McpSurface.ONE))
                .thenReturn(Optional.of(new McpOAuthServer.Access("kim@acme.com", null)));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));

        assertThat(strategy.authenticate(request("/mcp/data", qvo))).isNotNull();

        verify(universe, never()).reassign(anyString(), any());
    }

    @Test
    void aSessionPinnedToAnotherPerson_isRefusedForAnExternalTokenToo() {
        when(external.verify(JWT, McpSurface.ONE)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        McpSession pinned = mock(McpSession.class);
        when(pinned.getUserId()).thenReturn("someone-else");
        when(sessions.peek("s-1")).thenReturn(Optional.of(pinned));
        MockHttpServletRequest request = request("/mcp/data", JWT);
        request.addHeader("Mcp-Session-Id", "s-1");

        assertThat(strategy.authenticate(request)).isNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void aClaimSpelledInAnotherCase_isStillThePinnedPerson() {
        // 대소문자를 가리지 않는 DBMS 에서는 claim 의 표기와 다른 저장된 id 의 계정이 찾아지고, initialize 는 그 저장된 id 를 pin 한다.
        when(external.verify(JWT, McpSurface.ONE))
                .thenReturn(Optional.of(new McpExternalIssuer.Access("Kim@Acme.com", "Kim", null)));
        when(roles.authenticationOf("Kim@Acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        McpSession pinned = mock(McpSession.class);
        when(pinned.getUserId()).thenReturn("kim@acme.com");
        when(sessions.peek("s-1")).thenReturn(Optional.of(pinned));
        MockHttpServletRequest request = request("/mcp/data", JWT);
        request.addHeader("Mcp-Session-Id", "s-1");

        assertThat(strategy.authenticate(request)).isNotNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isNull();
        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY)).isEqualTo(Boolean.TRUE);
    }

    /** 앞단(web_quvi)이 없는 배포에서 결과 파일 링크를 여는 사람은 신뢰하는 발급자의 token 으로 선다 — 데이터 표면의 audience 로 잰다. */
    @Test
    void aResultFileLinkIsOpenedByAnExternalTokenOfTheDataSurface() {
        when(external.verify(JWT, McpSurface.DATA)).thenReturn(Optional.of(KIM));
        when(roles.authenticationOf("kim@acme.com")).thenReturn(Optional.of(authenticated("kim@acme.com")));
        MockHttpServletRequest request = request("/files/rows/abc.def", JWT);

        assertThat(strategy.authenticate(request)).isNotNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void aResultFileLinkWithATokenTheIssuerRefuses_standsNoOne() {
        when(external.verify(JWT, McpSurface.DATA)).thenReturn(Optional.empty());
        MockHttpServletRequest request = request("/files/workspace/abc.def", JWT);

        assertThat(strategy.authenticate(request)).isNull();

        assertThat(request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_INVALID_TOKEN)).isEqualTo(Boolean.TRUE);
    }

    /** QUVI 자신이 낸 token 은 MCP 표면의 것이다 — 결과 파일 경로를 열지 못한다. */
    @Test
    void aResultFileLinkIsNotOpenedByQuvisOwnToken() {
        MockHttpServletRequest request = request("/files/rows/abc.def", "qvo.payload.sig");

        assertThat(strategy.authenticate(request)).isNull();

        verify(server, never()).verifyAccess(anyString(), any());
    }

    /** MCP 도 결과 파일도 아닌 경로에서는 외부 token 을 읽지 않는다. */
    @Test
    void aPathThatIsNeitherMcpNorAResultFileIsLeftAlone() {
        MockHttpServletRequest request = request("/users/me", JWT);

        assertThat(strategy.authenticate(request)).isNull();

        verify(external, never()).verify(anyString(), any());
    }
}
