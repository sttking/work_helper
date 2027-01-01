package com.daquv.quvi.service.mcp;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpTransport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi↔외부 MCP Server HTTP JSON-RPC contract.
 * tools/list cursor 페이지네이션, tools/call 의 result.isError(도구 실패), structuredContent
 * (2025-06-18 구조화 출력) 처리를 잠근다. 비-텍스트 content(base64)는 마커로만 tool 메시지에 남는다. 실제 HTTP 대신 단일 egress transport
 * {@link EgressHttpClient#postRawCapped} 를 스텁해 MCP 응답 시퀀스를 주입한다
 * (initialize → notifications/initialized → 본 메서드 순서).
 * 상한을 넘은 응답은 잘린 채 받아들여지지 않고 실패로 나온다.
 * SSE 로 온 응답은 앞선 알림 이벤트가 아니라 이 요청의 응답으로 읽히고, 응답이 없으면 실패로 나온다.
 */
class HttpMcpToolClientTest {

    private static final String INIT_RESULT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}";

    private final RemoteMcpServer server = RemoteMcpServer.builder()
            .id(1L).alias("sap").transport(McpTransport.HTTP)
            .endpoint("http://localhost/mcp").enabled(true).build();

    @Test
    void listTools_follows_nextCursor_pagination() {
        // Given: 첫 페이지가 nextCursor 를 주고 두 번째 페이지가 마무리
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":["
                + "{\"name\":\"a\",\"description\":\"A\",\"inputSchema\":{\"type\":\"object\"}}"
                + "],\"nextCursor\":\"c1\"}}"));
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"tools\":["
                + "{\"name\":\"b\",\"description\":\"B\",\"inputSchema\":{\"type\":\"object\"}}"
                + "]}}"));

        // When
        List<McpToolSpec> specs = clientWith(q).listTools(server);

        // Then: 두 페이지의 도구가 모두 등록 (nextCursor 없는 페이지에서 멈춤)
        assertThat(specs).extracting(McpToolSpec::name).containsExactly("a", "b");
    }

    @Test
    void listTools_fails_when_the_server_repeats_a_cursor() {
        Deque<HttpResponse<String>> q = handshake();
        for (int i = 2; i <= 4; i++) {
            q.add(json("{\"jsonrpc\":\"2.0\",\"id\":" + i + ",\"result\":{\"tools\":[],\"nextCursor\":\"same\"}}"));
        }

        assertThatThrownBy(() -> clientWith(q).listTools(server))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("cursor");
        // initialize·알림·tools/list 첫 두 페이지만 보내고 멈춘다 — 셋째 페이지는 읽지 않는다
        assertThat(q).hasSize(1);
    }

    @Test
    void listTools_fails_instead_of_returning_a_list_cut_at_the_page_cap() {
        Deque<HttpResponse<String>> q = handshake();
        for (int i = 0; i < 101; i++) {
            q.add(json("{\"jsonrpc\":\"2.0\",\"id\":" + (i + 2) + ",\"result\":{\"tools\":["
                    + "{\"name\":\"t" + i + "\",\"description\":\"\",\"inputSchema\":{\"type\":\"object\"}}"
                    + "],\"nextCursor\":\"c" + i + "\"}}"));
        }

        assertThatThrownBy(() -> clientWith(q).listTools(server))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
    }

    @Test
    void a_reply_over_the_size_cap_fails_instead_of_being_cut() {
        Deque<HttpResponse<String>> q = handshake();
        String big = "x".repeat(1_000);
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"text\",\"text\":\"" + big + "\"}]}}"));
        HttpMcpToolClient client = clientWith(q);
        ReflectionTestUtils.setField(client, "maxResponseBytes", 500);

        assertThatThrownBy(() -> client.callTool(server, "noop", Map.of(), null))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
    }

    @Test
    void a_reply_whose_bytes_exceed_the_cap_while_chars_do_not_fails_too() {
        Deque<HttpResponse<String>> q = handshake();
        String korean = "가".repeat(200); // 200 글자, 600 byte
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"text\",\"text\":\"" + korean + "\"}]}}"));
        HttpMcpToolClient client = clientWith(q);
        ReflectionTestUtils.setField(client, "maxResponseBytes", 500);

        assertThatThrownBy(() -> client.callTool(server, "noop", Map.of(), null))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("상한");
    }

    @Test
    void callTool_throws_when_result_isError_true() {
        // Given: JSON-RPC 성공이지만 tool 실행 실패(result.isError)
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"text\",\"text\":\"boom\"}],\"isError\":true}}"));

        // When / Then: 도구 실패는 McpClientException 으로 surface (에러 텍스트 포함)
        assertThatThrownBy(() -> clientWith(q).callTool(server, "post_invoice", Map.of(), null))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("boom");
    }

    @Test
    void callTool_returns_structuredContent_when_no_text_block() {
        // Given: text content 가 없고 structuredContent 만 있는 결과
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[],"
                + "\"structuredContent\":{\"total\":42}}}"));

        // When
        String result = clientWith(q).callTool(server, "get_total", Map.of(), null);

        // Then: structuredContent 를 직렬화해 전달 (raw envelope fallback 아님)
        assertThat(result).contains("total").contains("42");
    }

    @Test
    void callTool_replaces_binary_content_with_a_marker_and_drops_the_base64() {
        // Given: text 없이 image data 와 embedded resource blob 만 있는 결과 (둘 다 base64)
        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"image\",\"data\":\"" + png + "\",\"mimeType\":\"image/png\"},"
                + "{\"type\":\"resource\",\"resource\":{\"uri\":\"file:///r.pdf\","
                + "\"mimeType\":\"application/pdf\",\"blob\":\"JVBERi0=\"}}]}}"));

        // When
        String result = clientWith(q).callTool(server, "render_chart", Map.of(), null);

        // Then: 블록마다 마커(type, mimeType, 바이트 수)만 남고 base64 는 tool 메시지로 가지 않는다
        assertThat(result).isEqualTo("[IMAGE image/png, 70 bytes]\n[RESOURCE application/pdf, 5 bytes]");
        assertThat(result).doesNotContain(png).doesNotContain("JVBERi0");
    }

    @Test
    void callTool_keeps_text_and_marks_the_image_beside_it() {
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"text\",\"text\":\"chart below\"},"
                + "{\"type\":\"image\",\"data\":\"AAAA\",\"mimeType\":\"image/png\"}]}}"));

        String result = clientWith(q).callTool(server, "render_chart", Map.of(), null);

        assertThat(result).isEqualTo("chart below\n[IMAGE image/png, 3 bytes]");
    }

    @Test
    void callTool_joins_text_content_on_success() {
        // Given: 정상 text content
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":["
                + "{\"type\":\"text\",\"text\":\"line1\"},{\"type\":\"text\",\"text\":\"line2\"}]}}"));

        // When
        String result = clientWith(q).callTool(server, "noop", Map.of(), null);

        // Then
        assertThat(result).isEqualTo("line1\nline2");
    }

    @Test
    void callTool_over_sse_returns_the_response_not_the_notification_sent_before_it() {
        // Given: POST 응답 스트림에 notifications/message 이벤트가 응답보다 먼저 온다
        Deque<HttpResponse<String>> q = handshake();
        q.add(json(sse(
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\",\"params\":{\"level\":\"info\",\"data\":\"working\"}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}")));

        // When / Then: 알림이 아니라 이 요청의 응답이 tool 결과가 된다
        assertThat(clientWith(q).callTool(server, "noop", Map.of(), null)).isEqualTo("ok");
    }

    @Test
    void listTools_over_sse_keeps_the_tools_when_a_notification_comes_first() {
        Deque<HttpResponse<String>> q = handshake();
        q.add(json(sse(
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\",\"params\":{\"level\":\"info\",\"data\":\"listing\"}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":["
                        + "{\"name\":\"a\",\"description\":\"A\",\"inputSchema\":{\"type\":\"object\"}}]}}")));

        List<McpToolSpec> specs = clientWith(q).listTools(server);

        assertThat(specs).extracting(McpToolSpec::name).containsExactly("a");
    }

    @Test
    void an_sse_reply_without_a_response_fails_instead_of_reading_as_an_empty_result() {
        // Given: 스트림에 알림만 있고 응답이 없다
        Deque<HttpResponse<String>> q = handshake();
        q.add(json(sse(
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\",\"params\":{\"level\":\"info\",\"data\":\"bye\"}}")));

        // When / Then: 빈 성공 결과로 돌리지 않는다
        assertThatThrownBy(() -> clientWith(q).callTool(server, "noop", Map.of(), null))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("응답이 없음");
    }

    @Test
    void callTool_establishes_session_without_caller_identity_and_carries_it_only_on_tools_call() {
        // Given: session 이 없는 서버 — 첫 tools/call 이 session 수립을 겸한다. 두 번째는 404(session 만료) 후 재수립.
        Deque<HttpResponse<String>> q = handshake();
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}"));
        q.add(resp(404, "", null));
        q.addAll(handshake());
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}"));
        List<String> seen = new ArrayList<>();
        HttpMcpToolClient client = clientWith(q, (srv, userId) -> {
            seen.add(String.valueOf(userId));
            return Optional.empty();
        });

        // When
        client.callTool(server, "noop", Map.of(), "u1");
        client.callTool(server, "noop", Map.of(), "u1");

        // Then: initialize·initialized 는 신원 없이, tools/call(404 재시도 포함)만 호출자 신원으로 나간다
        assertThat(seen).containsExactly(
                "null", "null", "u1",
                "u1", "null", "null", "u1");
    }

    @Test
    void callTool_on_oauth_server_gives_each_user_their_own_session_apart_from_discovery() {
        // Given: OAUTH 서버 — discovery, u1, u2 가 차례로 session 을 연다. 서버는 handshake 마다 다른 session id 를 준다.
        RemoteMcpServer oauth = RemoteMcpServer.builder()
                .id(2L).alias("oauth").transport(McpTransport.HTTP).authMode(McpAuthMode.OAUTH)
                .endpoint("http://localhost/mcp").enabled(true).build();
        String ok = "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[],"
                + "\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}";
        Deque<HttpResponse<String>> q = handshake("sess-discovery");
        q.add(json(ok));
        q.addAll(handshake("sess-u1"));
        q.add(json(ok));
        q.addAll(handshake("sess-u2"));
        q.add(json(ok));
        q.add(json(ok));
        List<Map<String, String>> sent = new ArrayList<>();
        HttpMcpToolClient client = clientWith(q, (srv, userId) -> Optional.ofNullable(userId).map(u -> "Bearer " + u),
                sent);

        // When
        client.listTools(oauth);
        client.callTool(oauth, "noop", Map.of(), "u1");
        client.callTool(oauth, "noop", Map.of(), "u2");
        client.callTool(oauth, "noop", Map.of(), "u1");

        // Then: 각 사용자의 tools/call 은 자기 bearer 와 자기 session 으로만 나간다 — discovery session 도 섞이지 않는다
        List<String> toolCalls = sent.stream()
                .filter(h -> h.containsKey("Authorization"))
                .map(h -> h.get("Authorization") + "@" + h.get("Mcp-Session-Id"))
                .toList();
        assertThat(toolCalls).containsExactly(
                "Bearer u1@sess-u1", "Bearer u2@sess-u2", "Bearer u1@sess-u1");
    }

    @Test
    void callTool_on_none_server_shares_one_session_across_users() {
        // Given: NONE 서버 — 요청에 신원이 없으니 사용자마다 session 을 나눌 근거가 없다
        Deque<HttpResponse<String>> q = handshake("sess-1");
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"a\"}]}}"));
        q.add(json("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"b\"}]}}"));
        HttpMcpToolClient client = clientWith(q);

        // When / Then: handshake 는 한 번 — 두 번째 사용자가 새 initialize 를 부르면 스크립트가 어긋나 실패한다
        assertThat(client.callTool(server, "noop", Map.of(), "u1")).isEqualTo("a");
        assertThat(client.callTool(server, "noop", Map.of(), "u2")).isEqualTo("b");
    }

    @Test
    void callTool_surfaces_initialize_failure_as_McpClientException() {
        // Given: session 수립(initialize) 자체가 비-2xx
        Deque<HttpResponse<String>> q = new ArrayDeque<>();
        q.add(resp(503, "", null));

        // When / Then: McpToolHandler 가 tool-result 로 돌릴 수 있는 타입으로 나온다
        assertThatThrownBy(() -> clientWith(q).callTool(server, "noop", Map.of(), "u1"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("status=503");
    }

    @Test
    void callTool_surfaces_failure_after_session_expiry_retry_as_McpClientException() {
        // Given: tools/call 이 404(session 만료) → 재초기화는 성공 → 재시도가 401
        Deque<HttpResponse<String>> q = handshake();
        q.add(resp(404, "", null));
        q.addAll(handshake());
        q.add(resp(401, "", null));

        // When / Then
        assertThatThrownBy(() -> clientWith(q).callTool(server, "noop", Map.of(), "u1"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("401");
    }

    @Test
    void callTool_surfaces_reinitialize_failure_after_session_expiry_as_McpClientException() {
        // Given: tools/call 이 404(session 만료) → 재초기화가 비-2xx
        Deque<HttpResponse<String>> q = handshake();
        q.add(resp(404, "", null));
        q.add(resp(500, "", null));

        // When / Then
        assertThatThrownBy(() -> clientWith(q).callTool(server, "noop", Map.of(), "u1"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("status=500");
    }

    // ===== fixtures =====

    /** initialize(session 헤더 포함) + notifications/initialized(202) 응답 시퀀스. */
    private Deque<HttpResponse<String>> handshake() {
        return handshake("sess-1");
    }

    private Deque<HttpResponse<String>> handshake(String sessionId) {
        Deque<HttpResponse<String>> q = new ArrayDeque<>();
        q.add(resp(200, INIT_RESULT, sessionId));
        q.add(resp(202, "", null));
        return q;
    }

    /** 메시지 하나가 SSE 이벤트 하나({@code event: message}, {@code data:} 한 줄, 빈 줄로 끝). */
    private static String sse(String... messages) {
        StringBuilder sb = new StringBuilder();
        for (String m : messages) {
            sb.append("event: message\ndata: ").append(m).append("\n\n");
        }
        return sb.toString();
    }

    private HttpResponse<String> json(String body) {
        return resp(200, body, null);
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

    private HttpMcpToolClient clientWith(Deque<HttpResponse<String>> responses) {
        // NONE 모드 server(authMode 기본값) — provider 는 헤더를 붙이지 않는다.
        return clientWith(responses, (server, userId) -> Optional.empty());
    }

    private HttpMcpToolClient clientWith(Deque<HttpResponse<String>> responses, McpCredentialProvider credentials) {
        return clientWith(responses, credentials, new ArrayList<>());
    }

    /** {@code sentHeaders} 에 요청마다 실린 헤더를 보낸 순서대로 모은다. */
    @SuppressWarnings("unchecked")
    private HttpMcpToolClient clientWith(Deque<HttpResponse<String>> responses, McpCredentialProvider credentials,
                                         List<Map<String, String>> sentHeaders) {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        try {
            // egress.postRawCapped 가 호출될 때마다 스크립트된 응답을 순서대로 반환.
            when(egress.postRawCapped(any(), anyString(), anyString(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
                sentHeaders.add(Map.copyOf((Map<String, String>) inv.getArgument(3)));
                HttpResponse<String> r = responses.poll();
                if (r == null) {
                    throw new IllegalStateException("스크립트된 응답 없음");
                }
                return r;
            });
        } catch (IOException e) {
            throw new RuntimeException(e); // postRawCapped 선언 예외 — 스텁 설정에서는 실제로 발생하지 않음
        }
        ObjectProvider<BuildProperties> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(null);

        // 생성자 인자 순서 = 필드 선언 순서(@RequiredArgsConstructor): egress, credentialProvider, buildProperties.
        HttpMcpToolClient client = new HttpMcpToolClient(egress, credentials, bp);
        ReflectionTestUtils.setField(client, "responseTimeoutMs", 5000L);
        return client;
    }
}
