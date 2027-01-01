package com.daquv.quvi.service.mcp;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — #2644 (2026-11-01): session 수립(initialize)이 session 캐시 map 의 lock 을 쥔 채 원격 왕복을 해,
 * 응답이 없는 MCP Server 하나가 같은 bin 에 떨어진 다른 MCP Server 의 tool 호출까지 멈출 수 있었다.
 */
@Isolated
class HttpMcpToolClientSessionLockTest {

    // id 1 과 17 은 기본 크기 ConcurrentHashMap 에서 같은 bin 에 떨어진다 — 예전 구현이면 B 가 A 를 기다린다.
    private final RemoteMcpServer hung = RemoteMcpServer.builder()
            .id(1L).alias("hung").transport(McpTransport.HTTP)
            .endpoint("http://mcp-hung.invalid/mcp").enabled(true).build();
    private final RemoteMcpServer healthy = RemoteMcpServer.builder()
            .id(17L).alias("healthy").transport(McpTransport.HTTP)
            .endpoint("http://mcp-healthy.invalid/mcp").enabled(true).build();

    @SuppressWarnings("unchecked")
    @Test
    void aHungInitialize_doesNotStallAnotherServersToolCall() throws Exception {
        CountDownLatch hungEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HttpResponse<String> ok = ok();
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postRawCapped(any(), anyString(), anyString(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
            String url = inv.getArgument(1);
            if (url.contains("mcp-hung")) {
                hungEntered.countDown();
                release.await(10, TimeUnit.SECONDS);
            }
            return ok;
        });
        ObjectProvider<BuildProperties> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(null);
        HttpMcpToolClient client = new HttpMcpToolClient(egress, (s, userId) -> Optional.empty(), bp);
        ReflectionTestUtils.setField(client, "responseTimeoutMs", 5000L);

        CompletableFuture<List<McpToolSpec>> hungCall = CompletableFuture.supplyAsync(() -> client.listTools(hung));
        try {
            assertThat(hungEntered.await(5, TimeUnit.SECONDS)).isTrue();

            List<McpToolSpec> healthyTools = CompletableFuture.supplyAsync(() -> client.listTools(healthy))
                    .get(5, TimeUnit.SECONDS);

            assertThat(healthyTools).extracting(McpToolSpec::name).containsExactly("t");
        } finally {
            release.countDown();
        }
        assertThat(hungCall.get(5, TimeUnit.SECONDS)).extracting(McpToolSpec::name).containsExactly("t");
    }

    // initialize·notifications/initialized·tools/list 모두에 쓰는 응답 — tools/list 만 result.tools 를 읽는다.
    @SuppressWarnings("unchecked")
    private static HttpResponse<String> ok() {
        HttpResponse<String> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(200);
        when(r.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":["
                + "{\"name\":\"t\",\"description\":\"T\",\"inputSchema\":{\"type\":\"object\"}}]}}");
        when(r.headers()).thenReturn(HttpHeaders.of(Map.of("Mcp-Session-Id", List.of("sess-1")), (a, b) -> true));
        return r;
    }
}
