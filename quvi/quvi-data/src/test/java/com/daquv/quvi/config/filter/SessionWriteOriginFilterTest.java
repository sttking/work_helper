package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.CorsProperties;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.entity.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — session cookie 로 인증된 쓰기는 허용된 출처에서 온 것만 받는다. 다른 출처(형제
 *          sub-domain 포함)의 브라우저가 보낸 쓰기는 handler 에 닿기 전에 403 이고, Origin 이 없는 호출·API
 *          key·MCP access token 으로 선 호출·읽기는 판정하지 않는다. key 로 서지 못한 Authorization header 는
 *          판정을 비켜 가지 못한다.
 *
 * Rule: AR-A3
 */
class SessionWriteOriginFilterTest {

    private static final String ALLOWED = "https://portal.customer.example";

    private static final QuviUserDetails PRINCIPAL = new QuviUserDetails(User.builder().userId("user1").build(), Set.of());

    private final SessionWriteOriginFilter filter = new SessionWriteOriginFilter(corsProperties(), new ObjectMapper());

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sessionWriteFromAnotherOrigin_isRefusedBeforeTheHandler() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = run(sessionRequest("POST", "https://evil.customer.example"), chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chain.getRequest()).as("handler 에 닿으면 안 된다").isNull();
    }

    @Test
    void sessionWriteFromAnAllowedOrSelfOrigin_passes() throws Exception {
        assertPasses(sessionRequest("POST", ALLOWED));

        MockHttpServletRequest self = sessionRequest("POST", "https://quvi.customer.example");
        self.setScheme("https");
        self.setServerName("quvi.customer.example");
        self.setServerPort(443);
        assertPasses(self);
    }

    @Test
    void whatIsNotABrowserSessionWrite_isNotJudged() throws Exception {
        // Origin 이 없다 — server 간 호출·CLI
        assertPasses(sessionRequest("POST", null));
        // 읽기
        assertPasses(sessionRequest("GET", "https://evil.customer.example"));
        // API key 로 선 호출
        MockHttpServletRequest apiKey = sessionRequest("POST", "https://evil.customer.example");
        apiKey.addHeader("Authorization", "Bearer key");
        SecurityContextHolder.getContext().setAuthentication(new ApiKeyAuthenticationToken(PRINCIPAL));
        assertPasses(apiKey);
        SecurityContextHolder.clearContext();
        // MCP access token 으로 선 호출
        MockHttpServletRequest token = sessionRequest("POST", "https://evil.customer.example");
        token.addHeader("Authorization", "Bearer qvo.token");
        token.setAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        assertPasses(token);
        // session 이 사람을 들고 있지 않다(sticky 용 빈 session)
        MockHttpServletRequest empty = new MockHttpServletRequest("POST", "/api/x/1/delete");
        empty.setSession(new MockHttpSession());
        empty.addHeader("Origin", "https://evil.customer.example");
        assertPasses(empty);
    }

    @Test
    void anAuthorizationHeaderThatDidNotAuthenticate_doesNotSkipTheJudgment() throws Exception {
        // key 로 서지 못한 header 를 든 요청은 session cookie 로 선다 — 그 쓰기도 출처로 판정한다.
        for (String header : List.of("Basic dXNlcjE6cHc=", "Negotiate YIIB", "Bearer wrong-key")) {
            MockHttpServletRequest request = sessionRequest("POST", "https://evil.customer.example");
            request.addHeader("Authorization", header);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(PRINCIPAL, null, PRINCIPAL.getAuthorities()));
            MockFilterChain chain = new MockFilterChain();

            assertThat(run(request, chain).getStatus()).as(header).isEqualTo(403);
            assertThat(chain.getRequest()).as(header).isNull();
        }
    }

    private void assertPasses(MockHttpServletRequest request) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = run(request, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    private MockHttpServletResponse run(MockHttpServletRequest request, MockFilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static MockHttpServletRequest sessionRequest(String method, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/x/1/delete");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE, new Object());
        request.setSession(session);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    private static CorsProperties corsProperties() {
        CorsProperties properties = new CorsProperties();
        ReflectionTestUtils.setField(properties, "allowedOrigins", List.of(ALLOWED));
        return properties;
    }
}
