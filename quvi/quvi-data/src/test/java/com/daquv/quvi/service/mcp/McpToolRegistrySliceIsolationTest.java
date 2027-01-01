package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 MCP Server의 발견 실패는 <b>다른 서버의</b> 등록된 도구를 레지스트리에서
 * 떨어뜨리지 않고, <b>자기 도구</b>도 떨어뜨리지 않는다. 레지스트리에서 도구가 사라지는 유일한 경로는
 * 그 서버가 비활성화·삭제되는 것뿐이다.
 *
 * <p>후자가 의도적인 비대칭이다: 서버가 잠깐 죽었다고 도구를 빼면 LLM 의 도구 목록에서 조용히
 * 사라지지만, 옛 정의를 남겨두면 호출이 그 자리에서 실패하며 원인을 말한다.
 *
 * <p>도구 목록의 순회 순서(서버 id 순, 서버 안에서는 원격 서버가 준 순서)는 JVM 을 다시 띄워도 같다.
 *
 * Rule: MC-C2, MC-I5, MC-I8
 */
class McpToolRegistrySliceIsolationTest {

    private final RemoteMcpServer alpha = server(1L, "alpha");
    private final RemoteMcpServer beta = server(2L, "beta");

    private RemoteMcpServerRepository repository;
    private McpToolClient client;
    private McpToolRegistry registry;
    private McpToolDiscoveryService discovery;

    @BeforeEach
    void setUp() {
        repository = mock(RemoteMcpServerRepository.class);
        client = mock(McpToolClient.class);
        registry = new McpToolRegistry(event -> { });
        discovery = new McpToolDiscoveryService(repository, client, registry);

        when(repository.findByEnabledTrue()).thenReturn(List.of(alpha, beta));
        when(repository.existsByIdAndEnabledTrue(any())).thenReturn(true);
        when(client.listTools(alpha)).thenReturn(List.of(spec("a1")));
        when(client.listTools(beta)).thenReturn(List.of(spec("b1")));
        discovery.refresh();
    }

    @Test
    void failing_server_does_not_drop_the_other_servers_tools() {
        when(client.listTools(alpha))
                .thenThrow(new McpToolClient.McpClientException("connection refused"));

        discovery.refresh();

        assertThat(registry.all()).containsKey("beta__b1");
    }

    @Test
    void failing_server_keeps_its_own_previously_discovered_tools() {
        when(client.listTools(alpha))
                .thenThrow(new McpToolClient.McpClientException("connection refused"));

        discovery.refresh();

        assertThat(registry.all()).containsKey("alpha__a1");
    }

    @Test
    void disabling_a_server_drops_its_tools() {
        when(repository.findByEnabledTrue()).thenReturn(List.of(beta));

        discovery.refresh();

        assertThat(registry.all()).doesNotContainKey("alpha__a1").containsKey("beta__b1");
    }

    @Test
    void per_server_slice_replacement_leaves_other_slices_untouched() {
        when(client.listTools(beta)).thenReturn(List.of(spec("b2")));

        discovery.refresh(beta);

        assertThat(registry.all()).containsKeys("alpha__a1", "beta__b2").doesNotContainKey("beta__b1");
    }

    @Test
    void tool_list_keeps_server_order_then_the_servers_own_listing_order() {
        when(client.listTools(alpha)).thenReturn(List.of(spec("a3"), spec("a1"), spec("a2")));
        when(client.listTools(beta)).thenReturn(List.of(spec("b2"), spec("b1")));

        discovery.refresh();

        assertThat(registry.all().keySet()).containsExactly(
                "alpha__a3", "alpha__a1", "alpha__a2", "beta__b2", "beta__b1");
    }

    // ===== fixtures =====

    private static RemoteMcpServer server(long id, String alias) {
        return RemoteMcpServer.builder().id(id).alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + alias).enabled(true).build();
    }

    private static McpToolSpec spec(String name) {
        return new McpToolSpec(name, name + " tool", Map.of("type", "object"));
    }
}
