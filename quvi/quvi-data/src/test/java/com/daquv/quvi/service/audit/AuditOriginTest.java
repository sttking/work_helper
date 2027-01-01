package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 앞단(web_quvi)이 실어 보낸 접속 IP·요청 ID·단말은 API key 로 선 인증에서만 믿는다. 다른 호출자가 같은
 * 헤더를 보내도 소켓의 주소로 돌아가고, 모양이 틀린 값은 줄에 앉지 못한다. 인증이 열린 로그인 경로는 처리기가 key 를 확인한
 * 요청만 같은 신뢰로 받는다.
 *
 * Rule: AU-C7
 */
class AuditOriginTest {

    private static final QuviUserDetails PRINCIPAL = new QuviUserDetails(User.builder().userId("op").build(), Set.of());

    private static Authentication byApiKey() {
        return new ApiKeyAuthenticationToken(PRINCIPAL);
    }

    private static Authentication bySession() {
        return new UsernamePasswordAuthenticationToken(PRINCIPAL, null, PRINCIPAL.getAuthorities());
    }

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("User-Agent", "web_quvi-client");
        return request;
    }

    @Test
    void theFrontEndsForwardedValuesAreTakenWhenTheCallerIsAnApiKeyIdentity() {
        MockHttpServletRequest request = request("/trace/workflows/wf-1");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, "req-123");
        request.addHeader(AuditOrigin.HEADER_USER_AGENT, "Mozilla/5.0 (X11)");

        AuditOrigin origin = AuditOrigin.of(request, byApiKey());

        assertThat(origin).isEqualTo(new AuditOrigin("203.0.113.7", "web", "req-123", "Mozilla/5.0 (X11)"));
    }

    @Test
    void anyOtherCallerCannotSelfClaimAnAddress() {
        MockHttpServletRequest request = request("/trace/workflows/wf-1");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        request.addHeader(AuditOrigin.HEADER_USER_AGENT, "forged");

        AuditOrigin origin = AuditOrigin.of(request, bySession());

        assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
        assertThat(origin.userAgent()).isEqualTo("web_quvi-client");
        assertThat(origin.channel()).isEqualTo("direct");
    }

    /** 앞단이 끝낸 로그인을 남기는 경로는 인증이 열려 있다 — 처리기가 key 를 확인한 요청이면 같은 신뢰로 원 단말의 값을 받는다. */
    @Test
    void aLoginCallWhoseKeyTheHandlerCheckedCarriesTheBrowsersOrigin() {
        MockHttpServletRequest request = request("/api/auth/login-record");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, "req-login");
        request.addHeader(AuditOrigin.HEADER_USER_AGENT, "Mozilla/5.0 (X11)");
        request.setAttribute(AuditOrigin.KEY_VERIFIED_ATTRIBUTE, Boolean.TRUE);

        AuditOrigin origin = AuditOrigin.of(request, null);

        assertThat(origin).isEqualTo(new AuditOrigin("203.0.113.7", "web", "req-login", "Mozilla/5.0 (X11)"));
    }

    @Test
    void aLoginCallWithoutACheckedKeyKeepsItsSocketAddress() {
        MockHttpServletRequest request = request("/api/auth/login");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "203.0.113.7");

        AuditOrigin origin = AuditOrigin.of(request, null);

        assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
        assertThat(origin.channel()).isEqualTo("direct");
    }

    /** 표면이 하나뿐이던 시절의 경로 /mcp 는 문 하나의 별칭이다 — 그 경로의 줄도 mcp 채널이다. */
    @Test
    void theLegacyMcpAliasIsTheMcpChannel() {
        assertThat(AuditOrigin.of(request("/mcp"), bySession()).channel()).isEqualTo("mcp");
        assertThat(AuditOrigin.of(request("/mcp/data"), bySession()).channel()).isEqualTo("mcp");
        assertThat(AuditOrigin.of(request("/mcpx"), bySession()).channel()).isEqualTo("direct");
    }

    @Test
    void anApiKeyCallerThatForwardsNothingIsTheApiChannelAtItsSocketAddress() {
        AuditOrigin origin = AuditOrigin.of(request("/audit-log"), byApiKey());

        assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
        assertThat(origin.channel()).isEqualTo("api");
    }

    @Test
    void aValueNotShapedLikeAnIpOrRequestIdIsDropped() {
        MockHttpServletRequest request = request("/audit-log");
        request.addHeader(AuditOrigin.HEADER_CLIENT_IP, "1.2.3.4\nforged line");
        request.addHeader(AuditOrigin.HEADER_REQUEST_ID, "bad id;drop");

        AuditOrigin origin = AuditOrigin.of(request, byApiKey());

        assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
        assertThat(origin.requestId()).isNotEqualTo("bad id;drop").hasSizeLessThanOrEqualTo(64);
    }

    @Test
    void aLineWithARequestAlwaysHasARequestIdAndIpv6IsKept() {
        MockHttpServletRequest request = request("/audit-log");
        request.setRemoteAddr("2001:db8::1");

        AuditOrigin origin = AuditOrigin.of(request, bySession());

        assertThat(origin.clientIp()).isEqualTo("2001:db8::1");
        assertThat(origin.requestId()).isNotBlank();
    }

    @Test
    void theMcpSurfaceIsNamedByPathWhateverTheAuthentication() {
        assertThat(AuditOrigin.of(request("/mcp/nl2sql"), bySession()).channel()).isEqualTo("mcp");
    }

    @Test
    void outsideARequestThereIsNothingToRecord() {
        assertThat(AuditOrigin.current()).isEqualTo(AuditOrigin.NONE);
    }
}
