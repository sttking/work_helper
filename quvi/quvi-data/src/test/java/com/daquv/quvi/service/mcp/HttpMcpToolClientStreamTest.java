package com.daquv.quvi.service.mcp;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpTransport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi↔외부 MCP Server의 streamable-HTTP 중 <b>수신 채널</b> contract.
 * 요청/응답 절반은 {@link HttpMcpToolClientTest} 가 잠근다.
 *
 * <p>잠그는 것: initialize 가 협상한 프로토콜 version 이 이후 요청 헤더에 실린다 /
 * {@code notifications/tools/list_changed} 가 listener 로 전달된다 / 서버가 수신 채널을 제공하지
 * 않으면(405) 실패가 아니라 폴링 신호로 구분된다 / SSE {@code id:} 가 재접속 시 재개 지점으로 돌아간다 /
 * 이벤트 상한은 byte 로 세고, 줄바꿈 없이 흘리는 서버는 줄 끝을 기다리지 않고 상한에서 끊는다.
 */
class HttpMcpToolClientStreamTest {

    /** initialize 가 협상 version 을 명시적으로 되돌려주는 응답 — 헤더 전파의 출발점. */
    private static final String INIT_RESULT =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\"}}";
    private static final String LIST_CHANGED =
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}";

    private final RemoteMcpServer server = RemoteMcpServer.builder()
            .id(1L).alias("qplay").transport(McpTransport.HTTP)
            .endpoint("http://localhost/mcp").enabled(true).build();

    private final List<Map<String, String>> postHeaders = new ArrayList<>();
    private final List<Map<String, String>> streamHeaders = new ArrayList<>();

    @Test
    void negotiated_protocol_version_rides_on_subsequent_requests() {
        Fixture f = fixture();
        f.streams().add(stream(200, List.of()));

        f.client().consumeNotifications(server, s -> { });

        // initialize 자체엔 실을 version 이 없다 — 협상 전이므로.
        assertThat(postHeaders.get(0)).doesNotContainKey("MCP-Protocol-Version");
        // 그 다음부터는(initialized notification·스트림 열기) 협상 결과가 실린다.
        assertThat(postHeaders.get(1)).containsEntry("MCP-Protocol-Version", "2025-03-26");
        assertThat(streamHeaders.get(0)).containsEntry("MCP-Protocol-Version", "2025-03-26");
    }

    @Test
    void tools_list_changed_notification_reaches_listener() {
        Fixture f = fixture();
        f.streams().add(stream(200, List.of("data: " + LIST_CHANGED, "")));
        AtomicInteger fired = new AtomicInteger();

        f.client().consumeNotifications(server, s -> fired.incrementAndGet());

        assertThat(fired).hasValue(1);
    }

    @Test
    void keepalive_comments_and_unknown_notifications_do_not_fire_listener() {
        Fixture f = fixture();
        f.streams().add(stream(200, List.of(
                ": keepalive", "",
                "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\"}", "")));
        AtomicInteger fired = new AtomicInteger();

        f.client().consumeNotifications(server, s -> fired.incrementAndGet());

        assertThat(fired).hasValue(0);
    }

    @Test
    void missing_receive_channel_is_distinguished_from_failure() {
        Fixture f = fixture();
        f.streams().add(stream(405, List.of()));

        // 405 는 스펙이 허용하는 "수신 채널 없음" — 연결 실패로 취급하면 backoff 만 돌며 폴링으로 못 내려간다.
        assertThatThrownBy(() -> f.client().consumeNotifications(server, s -> { }))
                .isInstanceOf(McpToolClient.McpStreamUnsupportedException.class);
    }

    @Test
    void last_event_id_is_returned_on_reconnect() {
        Fixture f = fixture();
        f.streams().add(stream(200, List.of("id: 42", "data: " + LIST_CHANGED, "")));
        f.streams().add(stream(200, List.of()));

        f.client().consumeNotifications(server, s -> { });
        f.client().consumeNotifications(server, s -> { });

        assertThat(streamHeaders.get(0)).doesNotContainKey("Last-Event-ID");
        assertThat(streamHeaders.get(1)).containsEntry("Last-Event-ID", "42");
    }

    @Test
    void an_sse_event_over_the_size_cap_ends_the_stream_with_a_failure() {
        Fixture f = fixture();
        ReflectionTestUtils.setField(f.client(), "maxResponseBytes", 100);
        f.streams().add(stream(200, List.of("data: " + "x".repeat(60), "data: " + "x".repeat(60), "")));

        assertThatThrownBy(() -> f.client().consumeNotifications(server, s -> { }))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
    }

    @Test
    void an_sse_event_is_capped_in_bytes_not_chars() {
        Fixture f = fixture();
        ReflectionTestUtils.setField(f.client(), "maxResponseBytes", 100);
        // 40 글자 = 120 byte(UTF-8) — 글자로 세면 상한 안이다.
        f.streams().add(stream(200, List.of("data: " + "가".repeat(40), "")));

        assertThatThrownBy(() -> f.client().consumeNotifications(server, s -> { }))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
    }

    @Test
    void a_line_without_end_is_cut_at_the_cap_instead_of_filling_the_heap() {
        Fixture f = fixture();
        ReflectionTestUtils.setField(f.client(), "maxResponseBytes", 1000);
        AtomicLong served = new AtomicLong();
        // 줄바꿈 없이 끝없이 흘리는 서버 — 줄 끝을 기다리면 이 테스트는 끝나지 않는다.
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                served.incrementAndGet();
                return 'x';
            }
        };
        f.streams().add(stream(200, endless));

        assertThatThrownBy(() -> f.client().consumeNotifications(server, s -> { }))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
        // 읽기 버퍼 한 번(8 KiB) 남짓을 넘겨 읽지 않는다.
        assertThat(served.get()).isLessThan(1000 + 16 * 1024);
    }

    @Test
    void crlf_line_endings_frame_events() {
        Fixture f = fixture();
        f.streams().add(stream(200, new ByteArrayInputStream(
                ("id: 7\r\ndata: " + LIST_CHANGED + "\r\n\r\n").getBytes(StandardCharsets.UTF_8))));
        f.streams().add(stream(200, List.of()));
        AtomicInteger fired = new AtomicInteger();

        f.client().consumeNotifications(server, s -> fired.incrementAndGet());
        f.client().consumeNotifications(server, s -> { });

        assertThat(fired).hasValue(1);
        assertThat(streamHeaders.get(1)).containsEntry("Last-Event-ID", "7");
    }

    // ===== fixtures =====

    private record Fixture(HttpMcpToolClient client, Deque<HttpResponse<InputStream>> streams) { }

    @SuppressWarnings("unchecked")
    private Fixture fixture() {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        Deque<HttpResponse<String>> posts = new ArrayDeque<>();
        Deque<HttpResponse<InputStream>> streams = new ArrayDeque<>();
        try {
            when(egress.postRawCapped(any(), anyString(), anyString(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
                postHeaders.add(Map.copyOf(inv.getArgument(3)));
                HttpResponse<String> scripted = posts.poll();
                // 스크립트가 비면 핸드셰이크 응답을 계속 준다 — 이 테스트의 관심사는 POST 시퀀스가 아니다.
                return scripted != null ? scripted : resp(202, "", null);
            });
            when(egress.getStream(any(), anyString(), any())).thenAnswer(inv -> {
                streamHeaders.add(Map.copyOf(inv.getArgument(2)));
                HttpResponse<InputStream> scripted = streams.poll();
                if (scripted == null) {
                    throw new IllegalStateException("스크립트된 스트림 없음");
                }
                return scripted;
            });
        } catch (IOException e) {
            throw new RuntimeException(e); // 선언 예외 — 스텁 설정에서는 발생하지 않음
        }
        posts.add(resp(200, INIT_RESULT, "sess-1"));

        ObjectProvider<BuildProperties> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(null);
        McpCredentialProvider noAuth = (s, userId) -> Optional.empty();
        HttpMcpToolClient client = new HttpMcpToolClient(egress, noAuth, bp);
        ReflectionTestUtils.setField(client, "responseTimeoutMs", 5000L);
        return new Fixture(client, streams);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> resp(int status, String body, String sessionId) {
        HttpResponse<String> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(status);
        when(r.body()).thenReturn(body);
        Map<String, List<String>> hdrs = (sessionId == null)
                ? Map.of()
                : Map.of("Mcp-Session-Id", List.of(sessionId));
        when(r.headers()).thenReturn(HttpHeaders.of(hdrs, (a, b) -> true));
        return r;
    }

    private HttpResponse<InputStream> stream(int status, List<String> lines) {
        String body = lines.stream().map(l -> l + "\n").collect(Collectors.joining());
        return stream(status, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<InputStream> stream(int status, InputStream body) {
        HttpResponse<InputStream> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(status);
        when(r.body()).thenReturn(body);
        return r;
    }
}
