package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 꺼진 MCP Server(승인 전 등록 포함)의 tool 은 발견이 열지 않고 부를 수도 없다. 부르는 곳은
 * registry 의 옛 사본이 아니라 그 순간의 저장소 행이다(연결 변경 뒤 발견이 실패해도 옛 endpoint 로 가지 않는다).
 * 수동 refresh 로 꺼진 서버를 발견시켜도 — {@code tools/list} 가 도는 사이에 꺼지거나 지워져도 — registry 에 tool 이
 * 들어가지 않으며, registry 에 남아 있던 tool 도 서버가 꺼져 있으면 원격 호출 전에 거절된다.
 *
 * Rule: MC-C2, MC-C4, MC-I6
 */
class McpDisabledServerToolsClosedTest {

    private final RemoteMcpServer off = RemoteMcpServer.builder().id(7L).alias("off").transport(McpTransport.HTTP)
            .endpoint("http://localhost/off").enabled(false).build();

    @Mock private RemoteMcpServerRepository repository;
    @Mock private McpToolClient client;
    private final McpToolRegistry registry = new McpToolRegistry(event -> { });

    private McpToolDiscoveryService discovery;
    private McpToolService toolService;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        toolService = new McpToolService(registry, client, repository);
        discovery = new McpToolDiscoveryService(repository, client, registry);
        when(client.listTools(off)).thenReturn(List.of(new McpToolSpec("read", "read", Map.of("type", "object"))));
        when(client.callTool(any(), anyString(), anyMap(), any())).thenReturn("ok");
        when(repository.findById(7L)).thenReturn(Optional.of(off));
    }

    @Test
    void refreshOfDisabledServerLeavesNoToolInRegistry() {
        try {
            discovery.refresh(off);
        } catch (RuntimeException expected) {
            // 거절은 허용된다 — 잠그는 것은 registry 다.
        }

        assertThat(registry.all()).doesNotContainKey("off__read");
    }

    @Test
    void refreshDoesNotRegisterToolsOfServerDisabledOrDeletedDuringToolsList() {
        RemoteMcpServer read = RemoteMcpServer.builder().id(10L).alias("crm").transport(McpTransport.HTTP)
                .endpoint("http://localhost/crm").enabled(true).build();
        registry.replaceServer(10L, Map.of("crm__old", new McpToolEntry(read, "old", null)));
        AtomicBoolean stored = new AtomicBoolean(true);
        when(repository.existsByIdAndEnabledTrue(10L)).thenAnswer(inv -> stored.get());
        // 사람이 refresh 를 누른 뒤, tools/list 가 도는 사이에 끄기·삭제가 커밋되고 그 drop 이 먼저 지나간다.
        when(client.listTools(read)).thenAnswer(inv -> {
            stored.set(false);
            registry.retainServers(List.of());
            return List.of(new McpToolSpec("read", "read", Map.of("type", "object")));
        });

        assertThatThrownBy(() -> discovery.refresh(read)).isInstanceOf(RuntimeException.class);

        assertThat(registry.all()).doesNotContainKeys("crm__read", "crm__old");
    }

    @Test
    void callToolOnDisabledServerIsRefusedEvenIfRegistryStillHoldsIt() {
        registry.replaceServer(7L, Map.of("off__read", new McpToolEntry(off, "read", null)));

        assertThatThrownBy(() -> toolService.callTool("off__read", Map.of(), "someone"))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void callToolGoesToStoredRowNotRegistryCopyAfterConnectionChange() {
        RemoteMcpServer stale = RemoteMcpServer.builder().id(8L).alias("crm").transport(McpTransport.HTTP)
                .endpoint("http://old.example/mcp").enabled(true).build();
        RemoteMcpServer stored = RemoteMcpServer.builder().id(8L).alias("crm").transport(McpTransport.HTTP)
                .endpoint("http://new.example/mcp").enabled(true).build();
        registry.replaceServer(8L, Map.of("crm__read", new McpToolEntry(stale, "read", null)));
        when(repository.findById(8L)).thenReturn(Optional.of(stored));

        toolService.callTool("crm__read", Map.of(), "someone");

        verify(client).callTool(same(stored), eq("read"), anyMap(), any());
    }

    @Test
    void callToolUnderRetiredAliasIsRefusedAfterRename() {
        RemoteMcpServer stale = RemoteMcpServer.builder().id(9L).alias("crm").transport(McpTransport.HTTP)
                .endpoint("http://localhost/crm").enabled(true).build();
        RemoteMcpServer renamed = RemoteMcpServer.builder().id(9L).alias("sales").transport(McpTransport.HTTP)
                .endpoint("http://localhost/crm").enabled(true).build();
        registry.replaceServer(9L, Map.of("crm__read", new McpToolEntry(stale, "read", null)));
        when(repository.findById(9L)).thenReturn(Optional.of(renamed));

        assertThatThrownBy(() -> toolService.callTool("crm__read", Map.of(), "someone"))
                .isInstanceOf(McpToolClient.McpClientException.class);
        verify(client, never()).callTool(any(), anyString(), anyMap(), any());
    }
}
