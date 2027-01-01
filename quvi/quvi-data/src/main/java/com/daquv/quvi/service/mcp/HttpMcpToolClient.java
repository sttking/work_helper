package com.daquv.quvi.service.mcp;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * streamable-HTTP transport 기반 {@link McpToolClient} 구현.
 *
 * <p>JSON-RPC 2.0 over HTTP. 요청은 POST({@code initialize} → {@code tools/list}/{@code tools/call}),
 * 서버→클라이언트 알림은 별도 GET 스트림({@link #consumeNotifications})으로 받는다. POST 응답은
 * {@code application/json} 또는 {@code text/event-stream} 둘 다 envelope 를 추출한다.
 *
 * <p><b>session 당 캐시가 셋</b>({@code sessions}·{@code protocolVersions}·{@code lastEventIds}) — 전부
 * {@link SessionKey} 키다. 셋은 함께 유효해야 한다: session 을 버릴 때 나머지 둘도 같이 버리지 않으면 새 session 에 옛
 * 협상 version 이나 옛 재개 지점이 실린다({@link #dropSession}).
 *
 * <p>OAUTH 서버의 {@code tools/call} 은 사용자마다 자기 session 을 쓴다 — MCP Server 는 session 에 상태를 둘 수
 * 있어, 한 session 을 여러 사용자의 bearer 로 나눠 쓰면 한 사람의 상태가 다른 사람에게 섞인다. 신원 없는
 * discovery·수신 채널 session 은 그와 따로 하나다.
 *
 * <p>공식 MCP Java SDK 를 끼우려면 이 클래스를 교체하면 된다 ({@link McpToolClient} 절연).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HttpMcpToolClient implements McpToolClient {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    /** 2025-06-18 부터 initialize 이후 모든 요청에 실어야 하는 헤더. */
    private static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";
    /** SSE 재개 지점 — 서버가 이벤트에 {@code id:} 를 달아줄 때만 의미가 있다. */
    private static final String LAST_EVENT_ID_HEADER = "Last-Event-ID";

    /** tools/list 페이지네이션 상한 — 악성/버그 서버의 무한 cursor 루프 방어. 넘으면 실패한다. */
    private static final int MAX_LIST_PAGES = 100;

    private static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024;

    private final EgressHttpClient egress;

    /** 호출자(userId) 기준 Authorization 헤더 결정 — 2점 모델(무인증 | OAuth) 강제 지점. */
    private final McpCredentialProvider credentialProvider;

    /** build-info(META-INF/build-info.properties) 가 있으면 project.version 노출. exec:java/일부 테스트엔 없을 수 있어 optional. */
    private final ObjectProvider<BuildProperties> buildProperties;

    @Value("${app.mcp.response-timeout-ms:30000}")
    private long responseTimeoutMs;

    // 원격 MCP Server 는 믿을 수 없는 받는 쪽이다 — 일반 tool 결과보다 넉넉하되 heap 을 채우지 못할 만큼.
    @Value("${app.mcp.max-response-bytes:10485760}")
    private int maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;

    /** 저장 전 시험이 쓸 일회용 캐시 키. 저장된 id 와 겹치지 않도록 음수로 쓴다({@link #probeTools}). */
    private static final AtomicLong PROBE_KEYS = new AtomicLong();

    /** session id. "" = sessionless 서버 (ConcurrentHashMap null 금지 sentinel). */
    private final Map<SessionKey, String> sessions = new ConcurrentHashMap<>();
    /** 그 session 의 수립·폐기를 줄 세우는 lock. 다른 session 끼리는 서로 기다리지 않는다. */
    private final Map<SessionKey, Object> sessionLocks = new ConcurrentHashMap<>();
    /** initialize 로 협상된 프로토콜 version. 미협상 session 은 부재 → {@link #PROTOCOL_VERSION}. */
    private final Map<SessionKey, String> protocolVersions = new ConcurrentHashMap<>();
    /** 마지막으로 받은 SSE 이벤트 id. 스트림 재개 시 서버에 돌려준다. */
    private final Map<SessionKey, String> lastEventIds = new ConcurrentHashMap<>();
    private final AtomicLong rpcId = new AtomicLong(1);

    /** userId == null 은 신원 없는 discovery·수신 채널 session 이다. NONE 서버는 늘 이것 하나를 쓴다. */
    private record SessionKey(Long serverId, String userId) {
    }

    @Override
    public List<McpToolSpec> listTools(RemoteMcpServer server) {
        requireHttp(server);
        List<McpToolSpec> specs = new ArrayList<>();
        // cursor 기반 페이지네이션 (MCP tools/list). nextCursor 가 없을 때까지 따라간다.
        // discovery 는 시스템 컨텍스트 — 호출자 신원이 없다(userId=null).
        String cursor = null;
        Set<String> seenCursors = new HashSet<>();
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            Map<String, Object> params = (cursor == null) ? Map.of() : Map.of("cursor", cursor);
            JsonNode result = rpcWithSession(server, "tools/list", params, null);
            JsonNode tools = result.path("tools");
            if (tools.isArray()) {
                for (JsonNode t : tools) {
                    String name = t.path("name").asText(null);
                    if (name == null || name.isBlank()) continue;
                    String desc = t.path("description").asText("");
                    Map<String, Object> schema = toMap(t.get("inputSchema"));
                    specs.add(new McpToolSpec(name, desc, schema));
                }
            }
            JsonNode next = result.get("nextCursor");
            if (next == null || !next.isTextual() || next.asText().isBlank()) {
                return specs; // 마지막 페이지
            }
            cursor = next.asText();
            // 잘린 목록이 정상 discovery 로 등록되면 cursor 뒤의 도구가 레지스트리에서 사라진다 — 실패로 이전 목록을 남긴다.
            if (!seenCursors.add(cursor)) {
                throw new McpClientException(
                        "MCP tools/list 가 같은 cursor 를 되풀이 (alias=" + server.getAlias() + ")");
            }
        }
        throw new McpClientException(
                "MCP tools/list 페이지 상한(" + MAX_LIST_PAGES + ") 초과 (alias=" + server.getAlias() + ")");
    }

    @Override
    public String callTool(RemoteMcpServer server, String toolName, Map<String, Object> arguments, String userId) {
        requireHttp(server);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);
        JsonNode result = rpcWithSession(server, "tools/call", params, userId);
        // MCP 는 도구 실행 실패를 JSON-RPC error 가 아니라 result.isError 로 표현한다.
        // (JSON-RPC error 는 프로토콜 레벨 — ensureNoRpcError 가 이미 처리)
        if (result.path("isError").asBoolean(false)) {
            throw new McpClientException(
                    "MCP tool 실행 오류 (alias=" + server.getAlias() + ", tool=" + toolName + "): "
                            + joinContent(result));
        }
        return joinContent(result);
    }

    @Override
    public void reconnect(RemoteMcpServer server) {
        requireHttp(server);
        SessionKey key = discoveryKey(server);
        dropSession(key);
        ensureSession(server, key);
    }

    @Override
    public void release(Long serverId) {
        // session 은 전부 sessionLock 을 거쳐 생긴다 — lock 의 키가 이 서버의 사람 몫 session 까지 빠짐없이 덮는다.
        for (SessionKey key : List.copyOf(sessionLocks.keySet())) {
            if (serverId.equals(key.serverId())) {
                dropSession(key);
                sessionLocks.remove(key);
            }
        }
    }

    @Override
    public void consumeNotifications(RemoteMcpServer server, McpNotificationListener listener) {
        requireHttp(server);
        SessionKey key = discoveryKey(server);
        String session = ensureSession(server, key);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "text/event-stream");
        credentialProvider.authorizationHeader(server, null)
                .ifPresent(h -> headers.put("Authorization", h));
        if (!session.isBlank()) {
            headers.put(SESSION_HEADER, session);
        }
        applyProtocolVersion(key, headers);
        String resume = lastEventIds.get(key);
        if (resume != null) {
            headers.put(LAST_EVENT_ID_HEADER, resume);
        }

        HttpResponse<InputStream> resp;
        try {
            resp = EndpointHealth.shared().call(server.endpointCandidates(), EgressTarget.CUSTOMER_BOUNDARY,
                    endpoint -> egress.getStream(EgressTarget.CUSTOMER_BOUNDARY, endpoint, headers));
        } catch (IOException e) {
            throw new McpClientException(
                    "MCP 수신 스트림 연결 실패 (alias=" + server.getAlias() + "): " + e.getMessage(), e);
        }
        int sc = resp.statusCode();
        // 405 = 스펙이 명시적으로 허용하는 "수신 채널 없음". 404 는 session 이 이미 죽은 것이라 같이 묶으면
        // 안 된다 — 폴링으로 내려가는 대신 재-initialize 해야 하므로 일반 실패로 던진다.
        if (sc == 405 || sc == 501) {
            closeQuietly(resp.body());
            throw new McpStreamUnsupportedException(
                    "MCP Server 가 수신 채널을 제공하지 않음 (alias=" + server.getAlias() + ", status=" + sc + ")");
        }
        if (sc < 200 || sc >= 300) {
            closeQuietly(resp.body());
            if (sc == 404) {
                dropSession(key);
            }
            throw new McpClientException(
                    "MCP 수신 스트림 열기 실패 (alias=" + server.getAlias() + ", status=" + sc + ")");
        }

        log.info("MCP 수신 스트림 연결 (alias={}{})", server.getAlias(),
                resume == null ? "" : ", resume=" + resume);
        // 줄 하나가 이벤트 상한을 넘으면 이벤트도 넘는다 — "data: " 머리만큼만 여유를 둔다.
        // 넘는 순간 끊고 던진다(close 가 연결을 끊는다) — 워커는 backoff 후 다시 붙는다.
        try (InputStream body = resp.body()) {
            consumeSse(server, key, listener, new SseLines(body, maxResponseBytes + "data: ".length()));
        } catch (SseLineTooLongException e) {
            throw streamEventTooLarge(server);
        } catch (IOException e) {
            throw new McpClientException(
                    "MCP 수신 스트림 끊김 (alias=" + server.getAlias() + "): " + e.getMessage(), e);
        }
    }

    // ===== 내부 =====

    /**
     * SSE 프레임을 조립해 JSON-RPC 메시지로 넘긴다. 빈 줄 = 이벤트 경계, {@code data:} 는 여러 줄이면
     * 개행으로 잇는다(SSE 규약).
     */
    private void consumeSse(RemoteMcpServer server, SessionKey key, McpNotificationListener listener,
                            SseLines lines) throws IOException {
        StringBuilder data = new StringBuilder();
        long dataBytes = 0;
        String line;
        while ((line = lines.next()) != null) {
            if (line.isEmpty()) {
                if (data.length() > 0) {
                    dispatchStreamMessage(server, key, listener, data.toString());
                    data.setLength(0);
                    dataBytes = 0;
                }
                continue;
            }
            if (line.startsWith(":")) {
                continue; // keepalive comment
            }
            if (line.startsWith("id:")) {
                lastEventIds.put(key, line.substring("id:".length()).trim());
                continue;
            }
            if (line.startsWith("data:")) {
                String payload = line.substring("data:".length()).trim();
                if (data.length() > 0) {
                    data.append('\n');
                    dataBytes++;
                }
                data.append(payload);
                dataBytes += payload.getBytes(StandardCharsets.UTF_8).length;
                if (dataBytes > maxResponseBytes) {
                    throw streamEventTooLarge(server);
                }
            }
            // event: / retry: 는 MCP 가 의미를 부여하지 않는다 — 무시.
        }
        if (data.length() > 0) {
            dispatchStreamMessage(server, key, listener, data.toString());
        }
    }

    private McpClientException streamEventTooLarge(RemoteMcpServer server) {
        return new McpClientException("MCP 수신 스트림 이벤트가 상한을 넘음 (alias=" + server.getAlias()
                + ", 상한=" + maxResponseBytes + " bytes)");
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException e) {
            log.debug("MCP 수신 스트림 닫기 실패: {}", e.getMessage());
        }
    }

    /** SSE 줄 읽기 — CRLF·LF·CR 셋 다 줄 끝이다(SSE 규약). 한 줄은 {@code maxLineBytes} 까지만 모은다. */
    private static final class SseLines {
        private final InputStream in;
        private final int maxLineBytes;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        // CR 다음의 LF 는 같은 줄 끝이다. 미리 읽어 보지 않는 건 CR 뒤에 서버가 멈추면 그 줄이 안 넘어오기 때문이다.
        private boolean afterCr;

        SseLines(InputStream in, int maxLineBytes) {
            this.in = new BufferedInputStream(in);
            this.maxLineBytes = maxLineBytes;
        }

        /** 다음 줄. 스트림이 끝나면 null. 상한을 넘는 줄은 줄 끝을 기다리지 않고 {@link SseLineTooLongException}. */
        String next() throws IOException {
            line.reset();
            int b;
            while ((b = in.read()) != -1) {
                if (afterCr) {
                    afterCr = false;
                    if (b == '\n') continue;
                }
                if (b == '\n') {
                    return text();
                }
                if (b == '\r') {
                    afterCr = true;
                    return text();
                }
                if (line.size() >= maxLineBytes) {
                    throw new SseLineTooLongException();
                }
                line.write(b);
            }
            return line.size() > 0 ? text() : null;
        }

        private String text() {
            return line.toString(StandardCharsets.UTF_8);
        }
    }

    private static final class SseLineTooLongException extends IOException {
    }

    /**
     * 스트림으로 온 JSON-RPC 메시지 1건 처리. 알림은 소비하고, <b>요청</b>(id 가 있는 것)은
     * method-not-found 로 응답한다 — capabilities 를 빈 객체로 광고했으니 올 게 없지만, 무응답으로 두면
     * 서버가 타임아웃까지 기다린다.
     */
    private void dispatchStreamMessage(RemoteMcpServer server, SessionKey key, McpNotificationListener listener,
                                       String json) {
        JsonNode msg;
        try {
            msg = MAPPER.readTree(json);
        } catch (Exception e) {
            log.warn("MCP 수신 스트림 파싱 실패 (alias={}): {}", server.getAlias(), e.getMessage());
            return;
        }
        dispatchStreamMessage(server, key, listener, msg);
    }

    /** {@code listener} 는 null 일 수 있다 — POST 응답 스트림에는 받을 listener 가 없어 목록 변경 알림도 로그만 남는다. */
    private void dispatchStreamMessage(RemoteMcpServer server, SessionKey key, McpNotificationListener listener,
                                       JsonNode msg) {
        String method = msg.path("method").asText(null);
        if (method == null) {
            return; // 우리 POST 요청의 응답이 스트림으로 온 경우 — 이 채널에선 쓰지 않는다.
        }
        JsonNode id = msg.get("id");
        if (id != null && !id.isNull()) {
            respondMethodNotFound(server, key, id, method);
            return;
        }
        if ("notifications/tools/list_changed".equals(method)) {
            log.info("MCP tools/list_changed 수신 (alias={})", server.getAlias());
            if (listener != null) {
                listener.onToolListChanged(server);
            }
        } else {
            log.debug("MCP 미처리 알림 (alias={}, method={})", server.getAlias(), method);
        }
    }

    private void respondMethodNotFound(RemoteMcpServer server, SessionKey key, JsonNode id, String method) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("jsonrpc", "2.0");
        env.put("id", MAPPER.convertValue(id, Object.class));
        env.put("error", Map.of("code", -32601, "message", "Method not found: " + method));
        try {
            post(server, key, sessions.get(key), env, null);
        } catch (Exception e) {
            log.debug("MCP Server 요청 거절 응답 실패 (alias={}, method={}): {}",
                    server.getAlias(), method, e.getMessage());
        }
    }

    /** 협상이 끝난 뒤에만 실린다 — initialize 요청 자체에는 실을 version 이 없다. */
    private void applyProtocolVersion(SessionKey key, Map<String, String> headers) {
        String version = protocolVersions.get(key);
        if (version != null) {
            headers.put(PROTOCOL_VERSION_HEADER, version);
        }
    }

    /** pom {@code project.version} (build-info 경유). 없으면 dev 환경 fallback. */
    private String clientVersion() {
        BuildProperties bp = buildProperties.getIfAvailable();
        return bp != null ? bp.getVersion() : "dev";
    }

    private void requireHttp(RemoteMcpServer server) {
        if (server.getTransport() != McpTransport.HTTP) {
            throw new McpClientException(
                    "지원하지 않는 MCP transport: " + server.getTransport()
                            + " (서버 alias=" + server.getAlias() + "). 현재 HTTP 만 지원.");
        }
    }

    /**
     * 저장 전 값으로 한 번 붙어 본다. 캐시 셋은 전부 id 키라, <b>이 호출만 쓰는 합성 id</b> 를
     * 잠깐 씌워 저장된 서버의 자리를 건드리지 않는다 — 그리고 끝나면 반드시 치운다.
     *
     * <p>음수를 쓰는 것은 시퀀스가 내주는 실제 id 와 절대 겹치지 않기 때문이고, 매번 다른 값을
     * 쓰는 것은 두 사람이 동시에 시험할 때 서로의 session 을 물려받지 않게 하기 위해서다.
     *
     * <p>인자를 그 자리에서 고친다(id 를 씌웠다 되돌린다). 이 객체는 요청 하나가 만든 임시값이지
     * 영속 대상이 아니다 — 저장 경로로 넘기지 말 것.
     */
    @Override
    public List<McpToolSpec> probeTools(RemoteMcpServer draft) {
        requireHttp(draft);
        Long original = draft.getId();
        draft.setId(-PROBE_KEYS.incrementAndGet());
        try {
            return listTools(draft);
        } finally {
            SessionKey key = discoveryKey(draft);
            dropSession(key);
            // 합성 id 는 다시 쓰이지 않는다 — lock 을 남기면 시험할 때마다 쌓인다.
            sessionLocks.remove(key);
            draft.setId(original);
        }
    }

    /**
     * session 을 보장하고 RPC 를 1회 수행. session 만료(404)면 session 을 비우고 1회 재시도.
     */
    private JsonNode rpcWithSession(RemoteMcpServer server, String method, Map<String, Object> params, String userId) {
        SessionKey key = sessionKey(server, userId);
        String session = ensureSession(server, key);
        try {
            return rpc(server, key, session, method, params, userId);
        } catch (McpHttpStatusException e) {
            if (e.status != 404) {
                throw translate(server, method, e);
            }
            log.info("MCP session 만료 추정 (alias={}, status=404) — 재초기화 후 1회 재시도", server.getAlias());
            dropSession(key);
        }
        String fresh = ensureSession(server, key);
        try {
            return rpc(server, key, fresh, method, params, userId);
        } catch (McpHttpStatusException e) {
            throw translate(server, method, e);
        }
    }

    // McpHttpStatusException 은 이 클래스 밖으로 나가면 안 된다 — McpToolHandler 는 McpClientException 만
    // tool-result 로 돌리므로, 새면 대화 턴이 죽는다.
    private McpClientException translate(RemoteMcpServer server, String method, McpHttpStatusException e) {
        if (e.status == 401) {
            // provider 가 토큰을 미리 붙였는데도 401 = 토큰 만료/무효/scope 부족. 대화는 죽이지 않고 안내.
            return new McpClientException(
                    "MCP 인증 실패 (alias=" + server.getAlias() + ", 401) — 토큰이 만료/무효이거나 권한이 부족합니다. "
                            + "계정을 다시 연결하세요.");
        }
        return new McpClientException(
                "MCP HTTP 호출 실패 (alias=" + server.getAlias() + ", method=" + method
                        + ", status=" + e.status + ")");
    }

    private SessionKey sessionKey(RemoteMcpServer server, String userId) {
        // NONE 서버는 요청에 신원이 실리지 않는다 — 사용자마다 session 을 나눠도 서버 쪽에선 구별이 안 된다.
        return new SessionKey(server.getId(), server.getAuthMode() == McpAuthMode.OAUTH ? userId : null);
    }

    private SessionKey discoveryKey(RemoteMcpServer server) {
        return new SessionKey(server.getId(), null);
    }

    /**
     * session lazy 수립 + 캐시. 서버가 session 헤더를 안 주면 "" 저장(sessionless).
     * per-user session 이라도 initialize 는 호출자 신원 없이(userId=null) 수립한다 — 신원은 tools/call 에만 싣는다.
     */
    private String ensureSession(RemoteMcpServer server, SessionKey key) {
        String cached = sessions.get(key);
        if (cached != null) {
            return cached;
        }
        // initialize 는 원격 왕복(최대 responseTimeoutMs)이다 — sessions.computeIfAbsent 안에서 돌리면 map 의 bin
        // lock 을 쥔 채 기다려, 같은 bin 에 떨어진 다른 서버의 tool 호출까지 멈춘다. 그래서 이 서버만의 lock 을
        // 쥐고 map 밖에서 돈다(같은 session 의 동시 첫 호출이 handshake 를 두 번 하지 않게).
        synchronized (sessionLock(key)) {
            cached = sessions.get(key);
            if (cached != null) {
                return cached;
            }
            String session;
            try {
                session = initialize(server, key);
            } catch (McpHttpStatusException e) {
                throw translate(server, "initialize", e);
            }
            sessions.put(key, session);
            return session;
        }
    }

    /** session 과 그에 딸린 협상 결과·재개 지점을 함께 버린다 — 셋이 갈리면 새 session 에 옛 값이 실린다. */
    private void dropSession(SessionKey key) {
        // 수립 중인 initialize 와 엇갈리면 협상 version 만 지워진 채 새 session 이 남는다 — 같은 lock 으로 줄 세운다.
        synchronized (sessionLock(key)) {
            sessions.remove(key);
            protocolVersions.remove(key);
            lastEventIds.remove(key);
        }
    }

    private Object sessionLock(SessionKey key) {
        return sessionLocks.computeIfAbsent(key, k -> new Object());
    }

    private String initialize(RemoteMcpServer server, SessionKey key) {
        // 협상 전이므로 실을 version 이 없다 — 이전 session 이 남긴 값이 initialize 요청에 새지 않도록 먼저 비운다.
        protocolVersions.remove(key);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "quvi", "version", clientVersion()));

        Map<String, Object> request = rpcEnvelope("initialize", params);
        HttpResponse<String> resp = post(server, key, null, request, null);
        ensure2xx(server, resp);
        JsonNode envelope = parseEnvelope(server, key, resp.body(), request.get("id"));
        ensureNoRpcError(server, envelope);

        // 협상 결과를 그대로 따른다 — 서버가 우리가 부른 version 을 못 쓰면 자기가 쓸 version 을 돌려준다.
        // 이후 모든 요청의 MCP-Protocol-Version 헤더는 이 값이어야 한다.
        String negotiated = envelope.path("result").path("protocolVersion").asText(null);
        if (negotiated != null && !negotiated.isBlank()) {
            protocolVersions.put(key, negotiated);
            if (!PROTOCOL_VERSION.equals(negotiated)) {
                log.info("MCP 프로토콜 version 협상 (alias={}): 요청={} → 합의={}",
                        server.getAlias(), PROTOCOL_VERSION, negotiated);
            }
        }

        String session = resp.headers().firstValue(SESSION_HEADER).orElse(null);
        // initialized notification (best-effort — 일부 서버는 202/빈 바디)
        try {
            post(server, key, session, notificationEnvelope(), null);
        } catch (Exception e) {
            log.debug("MCP initialized notification 실패 (alias={}): {}", server.getAlias(), e.toString());
        }
        // 폴링 서버는 주기마다 새 session 을 연다 — info 면 heartbeat 가 된다. 만료로 다시 여는 경우는
        // rpcWithSession 의 만료 로그가 남긴다.
        log.debug("MCP session 초기화 (alias={}, session={})", server.getAlias(),
                session == null ? "<none>" : "set");
        return session == null ? "" : session;
    }

    private JsonNode rpc(RemoteMcpServer server, SessionKey key, String session, String method,
                         Map<String, Object> params, String userId) {
        Map<String, Object> request = rpcEnvelope(method, params);
        HttpResponse<String> resp = post(server, key, session, request, userId);
        ensure2xx(server, resp);
        JsonNode envelope = parseEnvelope(server, key, resp.body(), request.get("id"));
        ensureNoRpcError(server, envelope);
        return envelope.path("result");
    }

    /** 단일 egress transport 경유 POST. status/헤더가 필요해 raw {@link HttpResponse} 를 받는다. */
    private HttpResponse<String> post(RemoteMcpServer server, SessionKey key, String session, Object body,
                                      String userId) {
        String json;
        try {
            json = MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new McpClientException("MCP 요청 직렬화 실패 (alias=" + server.getAlias() + ")", e);
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json, text/event-stream");
        // 2점 모델: provider 가 NONE→빈 Optional, OAUTH→per-user bearer. shared-secret 없음.
        credentialProvider.authorizationHeader(server, userId)
                .ifPresent(h -> headers.put("Authorization", h));
        if (session != null && !session.isBlank()) {
            headers.put(SESSION_HEADER, session);
        }
        applyProtocolVersion(key, headers);
        HttpResponse<String> resp;
        try {
            // 서버가 바뀌면 옛 session 은 새 서버에서 404 다 — rpcWithSession 의 재초기화가 받는다.
            // 상한보다 1 byte 더 받아 본다 — postRawCapped 는 자른 걸 알려주지 않아, 넘었는지는 그 1 byte 로 안다.
            resp = EndpointHealth.shared().call(server.endpointCandidates(), EgressTarget.CUSTOMER_BOUNDARY,
                    endpoint -> egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, endpoint, json, headers,
                            responseTimeoutMs, maxResponseBytes + 1));
        } catch (IOException e) {
            throw new McpClientException(
                    "MCP HTTP 호출 실패 (alias=" + server.getAlias() + "): " + e.getMessage(), e);
        }
        String reply = resp.body();
        // 글자 수는 byte 수보다 작거나 같다 — 글자 수가 이미 넘었으면 byte 는 셀 것도 없다.
        if (reply != null && (reply.length() > maxResponseBytes
                || reply.getBytes(StandardCharsets.UTF_8).length > maxResponseBytes)) {
            throw new McpClientException("MCP 응답이 상한을 넘음 (alias=" + server.getAlias()
                    + ", 상한=" + maxResponseBytes + " bytes)");
        }
        return resp;
    }

    /** 2xx 가 아니면 status 를 담아 던진다 — {@link #rpcWithSession} 이 404(session 만료)/401(인증) 분기에 사용. */
    private void ensure2xx(RemoteMcpServer server, HttpResponse<String> resp) {
        int sc = resp.statusCode();
        if (sc < 200 || sc >= 300) {
            throw new McpHttpStatusException(sc);
        }
    }

    /** 내부 전용 — HTTP 비정상 status 전파(404/401 분기용). WebClientResponseException 대체. */
    private static final class McpHttpStatusException extends RuntimeException {
        private final int status;

        McpHttpStatusException(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }

    private Map<String, Object> rpcEnvelope(String method, Map<String, Object> params) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("jsonrpc", "2.0");
        env.put("id", rpcId.getAndIncrement());
        env.put("method", method);
        env.put("params", params == null ? Map.of() : params);
        return env;
    }

    private Map<String, Object> notificationEnvelope() {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("jsonrpc", "2.0");
        env.put("method", "notifications/initialized");
        env.put("params", Map.of());
        return env;
    }

    /** application/json 또는 SSE(text/event-stream) 바디에서 이 요청의 JSON-RPC 응답 envelope 를 꺼낸다. */
    private JsonNode parseEnvelope(RemoteMcpServer server, SessionKey key, String body, Object requestId) {
        if (body == null || body.isBlank()) {
            throw new McpClientException("MCP 빈 응답 (alias=" + server.getAlias() + ")");
        }
        String json = body.trim();
        if (!json.startsWith("{") && !json.startsWith("[")) {
            return responseFromSse(server, key, body, String.valueOf(requestId));
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new McpClientException(
                    "MCP 응답 파싱 실패 (alias=" + server.getAlias() + "): " + e.getMessage(), e);
        }
    }

    /**
     * streamable HTTP 는 응답 앞에 알림·서버 요청을 같은 스트림에 싣는다 — 이벤트를 하나씩 읽어 id 가 맞는 응답을 고르고,
     * 나머지는 수신 채널과 같이 처리한다. id 가 맞는 것이 없으면 result/error 를 가진 마지막 메시지다.
     */
    private JsonNode responseFromSse(RemoteMcpServer server, SessionKey key, String body, String requestId) {
        // 이벤트를 이어 붙여 한 번에 읽으면 안 된다 — MAPPER 는 뒤따르는 토큰을 버리므로 맨 앞의 알림이 응답이 된다.
        JsonNode fallback = null;
        for (String data : sseEventData(body)) {
            JsonNode msg;
            try {
                msg = MAPPER.readTree(data);
            } catch (Exception e) {
                log.warn("MCP 응답 이벤트 파싱 실패 (alias={}): {}", server.getAlias(), e.getMessage());
                continue;
            }
            if (msg.hasNonNull("method")) {
                dispatchStreamMessage(server, key, null, msg);
                continue;
            }
            JsonNode id = msg.get("id");
            if (id != null && !id.isNull() && requestId.equals(id.asText())) {
                return msg;
            }
            if (msg.has("result") || msg.has("error")) {
                fallback = msg;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        throw new McpClientException("MCP 응답 스트림에 JSON-RPC 응답이 없음 (alias=" + server.getAlias() + ")");
    }

    /** 이벤트마다 {@code data:} 줄을 개행으로 이은 값. 빈 줄 = 이벤트 경계({@link #consumeSse} 와 같은 규약). */
    private static List<String> sseEventData(String body) {
        List<String> events = new ArrayList<>();
        StringBuilder data = new StringBuilder();
        for (String line : body.split("\\r\\n|\\r|\\n", -1)) {
            if (line.isEmpty()) {
                if (data.length() > 0) {
                    events.add(data.toString());
                    data.setLength(0);
                }
            } else if (line.startsWith("data:")) {
                if (data.length() > 0) data.append('\n');
                data.append(line.substring("data:".length()).trim());
            }
        }
        if (data.length() > 0) {
            events.add(data.toString());
        }
        return events;
    }

    private void ensureNoRpcError(RemoteMcpServer server, JsonNode envelope) {
        JsonNode error = envelope.get("error");
        if (error != null && !error.isNull()) {
            String msg = error.path("message").asText(error.toString());
            throw new McpClientException(
                    "MCP JSON-RPC error (alias=" + server.getAlias() + "): " + msg);
        }
    }

    /** {@code tools/call} result 의 content 블록 텍스트를 합친다. 비-텍스트 블록은 마커로만 남는다. */
    private String joinContent(JsonNode result) {
        JsonNode content = result.path("content");
        StringBuilder sb = new StringBuilder();
        boolean hasText = false;
        if (content.isArray()) {
            for (JsonNode block : content) {
                String text = blockText(block);
                if (text != null) {
                    hasText = true;
                } else {
                    // image·audio data, resource blob 은 base64 다. 반환값은 tool 메시지가 되어 text_store 와
                    // agent 세션 기록에 그대로 저장되므로 바이너리 대신 마커(type, mimeType, 바이트 수)만 남긴다.
                    text = blockMarker(block);
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(text);
            }
        }
        if (hasText) return sb.toString();
        // text content 가 없으면 structuredContent(2025-06-18 구조화 출력) 우선 전달.
        JsonNode structured = result.get("structuredContent");
        if (structured != null && !structured.isNull()) {
            return structured.toString();
        }
        if (sb.length() > 0) return sb.toString();
        // content 가 비어 있으면 result 전체를 직렬화해 전달
        return result.toString();
    }

    private static String blockText(JsonNode block) {
        String text = block.path("text").asText(null);
        if (text != null) return text;
        return block.path("resource").path("text").asText(null);
    }

    private static String blockMarker(JsonNode block) {
        String type = block.path("type").asText("unknown").toUpperCase(Locale.ROOT);
        JsonNode resource = block.path("resource");
        String base64 = block.path("data").asText(null);
        String mimeType = block.path("mimeType").asText(null);
        if (base64 == null) {
            base64 = resource.path("blob").asText(null);
            mimeType = resource.path("mimeType").asText(mimeType);
        }
        if (base64 != null) {
            return "[" + type + " " + (mimeType == null ? "unknown" : mimeType)
                    + ", " + decodedLength(base64) + " bytes]";
        }
        String uri = block.path("uri").asText(resource.path("uri").asText(null));
        return uri == null ? "[" + type + "]" : "[" + type + " " + uri + "]";
    }

    // 바이트 수만 필요하므로 디코딩하지 않고 base64 길이로 계산한다.
    private static long decodedLength(String base64) {
        long chars = base64.chars().filter(c -> c != '=' && !Character.isWhitespace(c)).count();
        return chars * 3 / 4;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return Map.of();
        }
        return MAPPER.convertValue(node, Map.class);
    }
}
