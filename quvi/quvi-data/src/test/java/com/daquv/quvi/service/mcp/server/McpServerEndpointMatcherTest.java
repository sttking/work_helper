package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — {@link McpServer#ENDPOINT_MATCHER} 는 context-path 를 strip 한 app-상대 경로에
 *          매칭해야 한다. 운영 환경 context-path(quvi {@code /v3}, 고객사 WAR 컨텍스트 등)에서도 {@code /mcp}
 *          가 인식돼 api key 전략이 손을 떼고 access token 전략이 "내 것" 으로 잡음을 잠근다.
 *          {@code getRequestURI()}(=context-path 포함) 하드코딩 비교로 회귀하면 {@code /v3/mcp} 가 매칭
 *          실패하므로 이 테스트가 깨진다.
 *
 * Rule: MSF-I7, MSF-I8, MSF-I10
 */
class McpServerEndpointMatcherTest {

    @Test
    void matches_underNonRootContextPath() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v3/mcp");
        req.setContextPath("/v3");
        req.setServletPath("/mcp");
        assertThat(McpServer.ENDPOINT_MATCHER.matches(req)).isTrue();
    }

    @Test
    void matches_atRootContextPath() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/mcp");
        req.setServletPath("/mcp");
        assertThat(McpServer.ENDPOINT_MATCHER.matches(req)).isTrue();
    }

    @Test
    void doesNotMatch_otherPaths() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v3/api/foo");
        req.setContextPath("/v3");
        req.setServletPath("/api/foo");
        assertThat(McpServer.ENDPOINT_MATCHER.matches(req)).isFalse();
    }

    /**
     * 경로를 늘렸는데 이 매처만 안 넓히면, 새 엔드포인트에서 {@code ApiKeyAuthenticationStrategy} 가
     * 손을 떼지 않아 <b>위임 헤더로 조용히 통과</b>한다. 표면 경로 전부가 매처에 있어야 한다.
     */
    @Test
    void everySurfacePathMatches() {
        for (McpSurface surface : McpSurface.PATHS) {
            assertThat(McpServer.ENDPOINT_MATCHER.matches(requestFor(surface.getPath())))
                    .as("surface path %s 가 매처에 없다 — 위임 헤더 경로가 열린다", surface.getPath())
                    .isTrue();
        }
        assertThat(McpServer.ENDPOINT_MATCHER.matches(requestFor(McpServer.ENDPOINT_LEGACY))).isTrue();
    }

    /**
     * {@code /mcp/oauth/**} 는 client 축(외부 MCP Server 소비)의 OAuth 경로이지 정방향 표면이 아니다.
     * 매처를 {@code /mcp/**} 와일드카드로 바꾸면 여기까지 잡혀 그쪽 api key 인증이 사라진다.
     */
    @Test
    void doesNotMatch_clientSideOAuthPaths() {
        assertThat(McpServer.ENDPOINT_MATCHER.matches(requestFor("/mcp/oauth/authorize"))).isFalse();
        assertThat(McpServer.ENDPOINT_MATCHER.matches(requestFor("/mcp/oauth/callback"))).isFalse();
    }

    /** 정방향 경로는 모두 같은 문(ONE)이다 — MCP 밖 경로는 어느 표면도 아니다. */
    @Test
    void everyForwardPathIsTheSameDoor() {
        for (String path : List.of(McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY)) {
            assertThat(McpServer.surfaceOf(requestFor(path))).as(path).contains(McpSurface.ONE);
        }
        assertThat(McpServer.surfaceOf(requestFor("/mcp/oauth/authorize"))).isEmpty();
        assertThat(McpServer.surfaceOf(requestFor("/nl2sql"))).isEmpty();
    }

    private static MockHttpServletRequest requestFor(String appRelativePath) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v3" + appRelativePath);
        req.setContextPath("/v3");
        req.setServletPath(appRelativePath);
        return req;
    }
}
