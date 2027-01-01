package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — STDIO MCP Server 의 발견은 사람이 읽을 거절로 끝난다: 업무 오류(4xx)이고 문장이 HTTP 만
 * 동작한다고 말한다. 업무 오류가 아니면 수동 refresh 의 응답이 "알 수 없는 에러"(500)로 바뀐다.
 *
 * Rule: MC-A2
 */
class McpStdioRefreshRefusedExplicitlyTest {

    private final RemoteMcpServer stdio = RemoteMcpServer.builder().id(5L).alias("local").transport(McpTransport.STDIO)
            .endpoint("/usr/local/bin/mcp").enabled(true).build();

    private final McpToolDiscoveryService discovery = new McpToolDiscoveryService(
            mock(RemoteMcpServerRepository.class), mock(McpToolClient.class), new McpToolRegistry(event -> { }));

    @Test
    void refreshOfStdioServerIsRefusedAsBusinessErrorNamingHttp() {
        assertThatThrownBy(() -> discovery.refresh(stdio))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus().is4xxClientError()).isTrue();
                    assertThat(e.getMessage()).contains("STDIO").contains("HTTP");
                });
    }
}
