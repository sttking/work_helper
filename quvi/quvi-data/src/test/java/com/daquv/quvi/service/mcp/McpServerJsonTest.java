package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — server.json 은 quvi-data 가 붙을 수 있는 모양(remotes 의 streamable-http)만 등록을 세운다.
 * 로컬 실행(packages)·sse 만 있는 서버는 거절되고, 선언된 headers 는 등록을 막지 않되 붙지 않는다고 경고한다
 * — quvi-data 는 무인증과 OAuth 로만 붙고 고정 헤더 값을 보관하지 않는다.
 * url 이 endpoint column 보다 길면 요청 때 거절된다 — 승인 때 DB 오류(HTTP 500)로 드러나지 않게.
 *
 * Rule: MC-A3, MC-I10
 */
class McpServerJsonTest {

    @Test
    void streamableHttpRemoteIsRead() {
        McpServerJson.Parsed p = McpServerJson.parse(McpServerJson.generate(
                "com.example/doc-search", "1.2.0", "사내 문서 검색", "https://mcp.example.internal/doc/mcp"));

        assertThat(p.name()).isEqualTo("com.example/doc-search");
        assertThat(p.version()).isEqualTo("1.2.0");
        assertThat(p.endpoint()).isEqualTo("https://mcp.example.internal/doc/mcp");
        assertThat(p.warnings()).isEmpty();
    }

    @Test
    void declaredHeadersWarnButDoNotBlock() {
        McpServerJson.Parsed p = McpServerJson.parse("""
                {"name":"com.example/branch","description":"영업점","version":"0.1.0",
                 "remotes":[{"type":"streamable-http","url":"https://mcp.example.internal/branch",
                   "headers":[{"name":"X-API-Key","isRequired":true,"isSecret":true}]}]}""");

        assertThat(p.warnings()).singleElement().asString().contains("X-API-Key");
    }

    @Test
    void serversQuviCannotReachAreRefused() {
        assertThatThrownBy(() -> McpServerJson.parse("""
                {"name":"com.example/local","description":"d","version":"1.0.0",
                 "packages":[{"registryType":"npm","identifier":"x","transport":{"type":"stdio"}}]}"""))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> McpServerJson.parse("""
                {"name":"com.example/sse","description":"d","version":"1.0.0",
                 "remotes":[{"type":"sse","url":"https://mcp.example.internal/sse"}]}"""))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void urlLongerThanTheEndpointColumnIsRefused() {
        String prefix = "https://mcp.example.internal/";
        String fits = prefix + "a".repeat(RemoteMcpServer.MAX_ENDPOINT - prefix.length());
        String tooLong = fits + "a";

        assertThat(McpServerJson.parse(McpServerJson.generate("com.example/long", "1.0.0", "d", fits)).endpoint())
                .isEqualTo(fits);
        assertThatThrownBy(() -> McpServerJson.parse(McpServerJson.generate("com.example/long", "1.0.0", "d", tooLong)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(String.valueOf(RemoteMcpServer.MAX_ENDPOINT));
    }
}
