package com.daquv.quvi.service.mcp;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — run issue #7013 (2026-11-23): OAUTH MCP Server 의 session 을 사람마다 나눈 뒤, 워커를 갈아끼우는
 * reconnect 가 discovery session 만 버려 endpoint 를 고친 뒤에도 사람의 {@code tools/call} 이 옛 {@code Mcp-Session-Id} 를
 * 새 endpoint 에 실었다. 지운 서버의 사람 몫 session 도 JVM 이 살아 있는 동안 남았다.
 */
class McpServerEditReopensPersonSessionTest {

    private static final String OLD_ENDPOINT = "http://mcp-old.invalid/mcp";
    private static final String NEW_ENDPOINT = "http://mcp-new.invalid/mcp";

    private final RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
    /** 보낸 요청마다 "endpoint 세션id" — initialize 는 session 헤더가 없어 "endpoint -" 로 남는다. */
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final AtomicInteger handshakes = new AtomicInteger();

    private HttpMcpToolClient client;
    private McpConnectionManager manager;

    @BeforeEach
    void setUp() throws Exception {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postRawCapped(any(), anyString(), anyString(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
            String endpoint = inv.getArgument(1);
            String body = inv.getArgument(2);
            @SuppressWarnings("unchecked")
            Map<String, String> headers = inv.getArgument(3);
            sent.add(endpoint + " " + headers.getOrDefault("Mcp-Session-Id", "-"));
            if (body.contains("\"initialize\"")) {
                return response("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", "sess-" + handshakes.incrementAndGet());
            }
            // 모르는 session 을 404 가 아닌 다른 status 로 받는 서버였다면 옛 session 을 싣는 순간 깨진다 —
            // 그래서 이 원격은 어떤 session 이든 받아 준다. 고친 뒤 무엇을 실었는지는 sent 가 본다.
            return response("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}",
                    null);
        });
        @SuppressWarnings("unchecked")
        ObjectProvider<BuildProperties> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(null);
        client = new HttpMcpToolClient(egress, (s, userId) -> Optional.ofNullable(userId).map(u -> "Bearer " + u), bp);
        ReflectionTestUtils.setField(client, "responseTimeoutMs", 5000L);

        McpToolRegistry registry = new McpToolRegistry(event -> { });
        McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);
        // 워커는 돌리지 않는다 — reconnect 가 아니라 워커를 멈추는 길이 사람 몫 session 을 버리는지 본다.
        manager = new McpConnectionManager(repository, client, discovery, registry, 20, 100, 50,
                ms -> { }, runnable -> new Thread(() -> { }));
    }

    @AfterEach
    void tearDown() {
        manager.stop();
    }

    @Test
    void after_the_endpoint_is_edited_a_persons_next_tools_call_opens_a_new_session_there() {
        RemoteMcpServer before = oauthServer(OLD_ENDPOINT);
        RemoteMcpServer after = oauthServer(NEW_ENDPOINT);
        when(repository.findByEnabledTrue()).thenReturn(List.of(before));
        manager.resync();
        client.callTool(before, "noop", Map.of(), "u1");

        when(repository.findByEnabledTrue()).thenReturn(List.of(after));
        manager.resync();
        sent.clear();
        client.callTool(after, "noop", Map.of(), "u1");

        // initialize(session 없음) → notifications/initialized → tools/call, 전부 새 endpoint 의 새 session 으로
        assertThat(sent).containsExactly(
                NEW_ENDPOINT + " -", NEW_ENDPOINT + " sess-2", NEW_ENDPOINT + " sess-2");
    }

    @Test
    void a_removed_server_leaves_no_session_behind() {
        RemoteMcpServer server = oauthServer(OLD_ENDPOINT);
        when(repository.findByEnabledTrue()).thenReturn(List.of(server));
        manager.resync();
        client.listTools(server);
        client.callTool(server, "noop", Map.of(), "u1");
        client.callTool(server, "noop", Map.of(), "u2");

        when(repository.findByEnabledTrue()).thenReturn(List.of());
        manager.resync();

        for (String cache : List.of("sessions", "sessionLocks", "protocolVersions", "lastEventIds")) {
            assertThat((Map<?, ?>) ReflectionTestUtils.getField(client, cache)).as(cache).isEmpty();
        }
    }

    private static RemoteMcpServer oauthServer(String endpoint) {
        return RemoteMcpServer.builder()
                .id(7L).alias("acme").transport(McpTransport.HTTP).authMode(McpAuthMode.OAUTH)
                .endpoint(endpoint).enabled(true).build();
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(String body, String sessionId) {
        HttpResponse<String> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(200);
        when(r.body()).thenReturn(body);
        Map<String, List<String>> headers = sessionId == null ? Map.of() : Map.of("Mcp-Session-Id", List.of(sessionId));
        when(r.headers()).thenReturn(HttpHeaders.of(headers, (a, b) -> true));
        return r;
    }
}
