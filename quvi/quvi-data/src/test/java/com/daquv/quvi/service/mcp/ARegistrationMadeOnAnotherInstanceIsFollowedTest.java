package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 다른 instance 에서 등록·수정·삭제한 MCP Server 를 재기동 없이 따라간다. 바뀐 것이 없으면 붙어 있는 연결을 흔들지 않는다.
 */
class ARegistrationMadeOnAnotherInstanceIsFollowedTest {

    private final List<RemoteMcpServer> rows = new ArrayList<>();
    private final List<Thread> started = new ArrayList<>();

    private static RemoteMcpServer server(long id, String endpoint) {
        return RemoteMcpServer.builder().id(id).alias("s" + id).transport(McpTransport.HTTP).endpoint(endpoint).enabled(true).build();
    }

    @Test
    void whatChangedInTheTableIsPickedUp() {
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findByEnabledTrue()).thenAnswer(i -> List.copyOf(rows));
        McpToolRegistry registry = new McpToolRegistry(event -> { });
        McpToolClient client = mock(McpToolClient.class);
        McpConnectionManager manager = new McpConnectionManager(repository, client,
                new McpToolDiscoveryService(repository, client, registry), registry, 1, 1, 1, ms -> { }, r -> {
                    Thread t = new Thread(() -> { });
                    started.add(t);
                    return t;
                });
        rows.add(server(1, "http://localhost/a"));
        manager.startOnReady();
        assertThat(started).hasSize(1);

        manager.followRegistrations();
        assertThat(started).as("바뀐 것이 없다").hasSize(1);

        rows.add(server(2, "http://localhost/b"));
        manager.followRegistrations();
        assertThat(started).as("새 등록").hasSize(2);
        assertThat(manager.status(2L)).isNotNull();

        rows.set(0, server(1, "http://localhost/moved"));
        manager.followRegistrations();
        assertThat(started).as("주소가 바뀐 것").hasSize(3);

        rows.remove(1);
        manager.followRegistrations();
        assertThat(manager.status(2L)).as("지워진 등록").isNull();
        manager.stop();
    }
}
