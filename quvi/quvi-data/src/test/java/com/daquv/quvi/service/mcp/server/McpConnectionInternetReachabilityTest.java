package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MCP 연결 가이드는 인터넷 너머에서 붙는 client 가 닿지 못하는 주소(http, 사설·loopback IP, 사내 이름)에서
 * 그 client 로는 연결할 수 없다고 미리 알린다. 공인 이름의 https 주소에서는 알리지 않는다.
 *
 * Rule: UX-A11
 */
class McpConnectionInternetReachabilityTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://demo.daquv.com/mcp/data",
            "https://quvi.example.co.kr:8443/mcp/data",
            "https://8.8.8.8/mcp/data",
    })
    void aPublicHttpsAddressIsReachable(String url) {
        assertThat(McpConnectionService.reachableFromInternet(url)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://demo.daquv.com/mcp/data",
            "https://192.168.1.74:8010/mcp/data",
            "https://10.0.0.5/mcp/data",
            "https://172.16.3.4/mcp/data",
            "https://100.101.2.3/mcp/data",
            "https://127.0.0.1/mcp/data",
            "https://169.254.1.1/mcp/data",
            "https://[::1]/mcp/data",
            "https://[fd12:3456::1]/mcp/data",
            "https://[64:ff9b::a00:5]/mcp/data",
            "https://localhost:8199/mcp/data",
            "https://quvi-server/mcp/data",
            "https://quvi.internal/mcp/data",
            "not a url",
    })
    void anAddressOutsideTheInternetIsNot(String url) {
        assertThat(McpConnectionService.reachableFromInternet(url)).isFalse();
    }
}
