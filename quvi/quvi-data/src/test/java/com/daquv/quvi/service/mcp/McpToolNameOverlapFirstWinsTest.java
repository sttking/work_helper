package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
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
 * Purpose: invariant — namespaced 이름이 이미 다른 도구로 실려 있으면 뒤에 온 도구는 싣지 않고 먼저 온 도구가 남는다. 겹침이
 * 한 서버의 tools/list 안에서 나든, Alias 가 같은 두 서버 사이에서 나든 같다.
 *
 * Rule: MC-I2
 */
class McpToolNameOverlapFirstWinsTest {

    private final McpToolClient client = mock(McpToolClient.class);
    private final McpToolRegistry registry = new McpToolRegistry(event -> { });
    private final RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
    private final McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);

    @BeforeEach
    void setUp() {
        when(repository.existsByIdAndEnabledTrue(any())).thenReturn(true);
    }

    @Test
    void aNameRepeatedInOneToolsListKeepsTheFirstDefinition() {
        RemoteMcpServer server = server(1L, "github");
        when(client.listTools(server)).thenReturn(List.of(spec("search", "first"), spec("search", "second")));

        assertThat(discovery.refresh(server)).isEqualTo(1);

        assertThat(registry.all()).containsOnlyKeys("github__search");
        assertThat(registry.get("github__search").orElseThrow().definition().getDescription()).isEqualTo("first");
    }

    @Test
    void aNameRepeatedAcrossServersKeepsTheEarlierServersTool() {
        RemoteMcpServer earlier = server(1L, "github");
        RemoteMcpServer later = server(2L, "github");
        when(client.listTools(earlier)).thenReturn(List.of(spec("search", "first")));
        when(client.listTools(later)).thenReturn(List.of(spec("search", "second")));

        discovery.refresh(later);
        discovery.refresh(earlier);

        assertThat(registry.all()).containsOnlyKeys("github__search");
        assertThat(registry.get("github__search").orElseThrow().definition().getDescription()).isEqualTo("first");
    }

    private static RemoteMcpServer server(long id, String alias) {
        return RemoteMcpServer.builder().id(id).alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + id).enabled(true).build();
    }

    private static McpToolSpec spec(String name, String description) {
        return new McpToolSpec(name, description, Map.of("type", "object"));
    }
}
