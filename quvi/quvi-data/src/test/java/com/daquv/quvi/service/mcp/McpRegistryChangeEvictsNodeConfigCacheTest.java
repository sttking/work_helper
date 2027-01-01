package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.dto.tool.ToolDefinition;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MCP registry 의 tool 정의가 바뀌면 main-scope node config 캐시는 다음 resolve 에서
 * 그 정의를 본다. 캐시는 {@code AgentConfigChanged} 로만 비워지므로, registry 가 그 이벤트를 "정의가
 * 실제로 달라졌을 때만" 내는지를 잠근다 — 내용이 같은 재발견(폴링)은 이벤트가 없어야 evict 가 heartbeat 가
 * 되지 않고, 같은 이름의 schema 변경은 이름 집합이 같아도 이벤트가 있어야 LLM 이 옛 schema 를 쥐지 않는다.
 *
 * Rule: MC-C3
 */
class McpRegistryChangeEvictsNodeConfigCacheTest {

    private final RemoteMcpServer alpha = RemoteMcpServer.builder().id(1L).alias("alpha").transport(McpTransport.HTTP)
            .endpoint("http://localhost/alpha").enabled(true).build();

    private final List<Object> events = new ArrayList<>();
    private McpToolRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new McpToolRegistry(events::add);
    }

    @Test
    void newServerSlicePublishesAgentConfigChanged() {
        registry.replaceServer(1L, Map.of("alpha__x", entry("x", Map.of("type", "object"))));

        assertThat(agentConfigChangedCount()).isEqualTo(1);
    }

    @Test
    void rediscoveryWithIdenticalContentPublishesNothing() {
        registry.replaceServer(1L, Map.of("alpha__x", entry("x", Map.of("type", "object"))));
        events.clear();

        registry.replaceServer(1L, Map.of("alpha__x", entry("x", Map.of("type", "object"))));

        assertThat(agentConfigChangedCount()).isZero();
    }

    @Test
    void sameNameWithDifferentSchemaPublishesAgentConfigChanged() {
        registry.replaceServer(1L, Map.of("alpha__x", entry("x", Map.of("type", "object"))));
        events.clear();

        registry.replaceServer(1L, Map.of("alpha__x",
                entry("x", Map.of("type", "object", "properties", Map.of("q", Map.of("type", "string"))))));

        assertThat(agentConfigChangedCount()).isEqualTo(1);
    }

    @Test
    void retainingNoServerPublishesAgentConfigChanged() {
        registry.replaceServer(1L, Map.of("alpha__x", entry("x", Map.of("type", "object"))));
        events.clear();

        registry.retainServers(List.of());

        assertThat(registry.all()).isEmpty();
        assertThat(agentConfigChangedCount()).isEqualTo(1);
    }

    // ===== fixtures =====

    private long agentConfigChangedCount() {
        return events.stream().filter(SemanticCacheEvents.AgentConfigChanged.class::isInstance).count();
    }

    private McpToolEntry entry(String rawName, Map<String, Object> schema) {
        ToolDefinition definition = ToolDefinition.builder()
                .name(McpToolRegistry.namespacedName(alpha.getAlias(), rawName))
                .description(rawName + " tool")
                .parameters(schema)
                .build();
        return new McpToolEntry(alpha, rawName, definition);
    }
}
