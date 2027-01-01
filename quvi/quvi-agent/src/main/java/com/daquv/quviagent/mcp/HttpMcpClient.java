package com.daquv.quviagent.mcp;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.llm.egress.SocketHttpExchange;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.RenewingHttpClient;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

/**
 * streamable-HTTP transport 의 {@link McpClient} — JSON-RPC 2.0 을 POST 로 보낸다. 응답은 {@code application/json} 이든
 * {@code text/event-stream} 이든 envelope 를 꺼낸다. 서버→클라이언트 알림은 자원의 구독({@link #subscribe})에서만 듣는다.
 *
 * <p>계약: 한 인스턴스는 한 사람의 session 하나다 — 다른 사람의 토큰으로 같은 인스턴스를 쓰지 않는다. 토큰은 요청마다
 * {@code token} 공급자에서 읽는다(만료 갱신을 따라간다).
 *
 * <p>{@link #stateless} 는 session 없는 revision(2026-07-28)으로 말한다 — 매 요청이 자기 version 과 "사람에게 form 을 물을 수
 * 있다"는 capability 를 싣는다. 서버가 쓰기를 사람에게 묻는 것은 이 revision 의 요청뿐이라, 쓰기가 닿는 클라이언트는 이쪽이다.
 * 그 revision 을 모르는 서버가 400 과 JSON-RPC 가 아닌 본문으로 답하면(그 revision 이 정한 되돌아가기 신호) 이 인스턴스는
 * initialize 의 revision 으로 바꿔 그 요청을 다시 보내고, 그 뒤로도 그쪽으로 말한다(AGH-I29).
 *
 * <p>서버를 여럿 적은 주소면 요청마다 살아 있다고 보는 첫 서버로 가고, 닿지 못하면 다음 서버로 이어 보낸다. session 은 그것을 연 서버의
 * 것이라 그 서버로만 가고, 그 서버에 닿지 못하면 다음 서버에서 새로 연다.
 */
@Slf4j
public final class HttpMcpClient implements McpClient {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";
    private static final String STATELESS_VERSION = "2026-07-28";
    private static final String META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";
    /** 물음에: 화면이 서 있는 동안 {@code message} 대신 보일 글. 모르는 클라이언트는 둘 다 보인다. */
    private static final String META_MESSAGE_WITH_VIEW = "com.daquv.quring/message-with-view";
    private static final String META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
    private static final String SKILLS_EXTENSION = "io.modelcontextprotocol/skills";
    // session 없는 revision 은 결과마다 _meta 의 이 칸에 serverInfo 를 싣는다.
    private static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";
    private static final String SKILL_SCHEME = "skill://";
    private static final String RESULT_INPUT_REQUIRED = "input_required";
    private static final String UI_SCHEME = "ui://";
    private static final String BASE64_PREFIX = "=?base64?";
    private static final String BASE64_SUFFIX = "?=";
    // 악성·버그 서버의 무한 cursor 루프 방어
    private static final int MAX_LIST_PAGES = 100;
    private static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024;
    // 자원 하나는 파일 한 덩어리다 — quvi-data 가 한 번에 내는 파일(20MB)의 base64 와 봉투가 들어가는 크기.
    private static final int MAX_RESOURCE_RESPONSE_BYTES = 32 * 1024 * 1024;
    // quvi-data 가 파일 자원의 이름을 싣는 자리 — resources/read 의 내용에는 이름 칸이 없다.
    private static final String META_FILE_NAME = "com.daquv.quvi/fileName";
    // 서버가 Decoding Rule 을 내는 자원의 주소를 알리는 자리.
    private static final String META_DECODING_RULES = "com.daquv.quvi/decodingRules";
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
    // 프로세스에 하나다. JDK 17 의 HttpClient 는 저마다 셀렉터 스레드와 연결 풀을 쥐고 닫을 수도 없어 GC 가 거둘 때까지 남는데,
    // 이 클래스의 인스턴스는 턴마다 서버 수만큼 생긴다. 사람에 매인 것(토큰·쿠키)은 두지 않는다 — 토큰은 요청의 헤더로만 간다.
    // HTTP/1.1 인 것은 HTTP/2 면 한 서버로 가는 모든 대화의 요청이 연결 하나에 실려, 그 연결이 멈출 때 함께 멈추기 때문이다.
    private static final HttpClient HTTP = new RenewingHttpClient(() -> EgressTls.trust(HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)), EgressTarget.CUSTOMER_BOUNDARY).build());

    // 적은 서버의 첫째 — 서버를 가리키는 이름이다. 요청이 가는 곳은 targets() 가 고른다.
    private final URI endpoint;
    private final List<URI> listed;
    private final Supplier<String> token;
    // null 이면 직접 간다.
    private final PcRoute route;
    // 등록된 이름. 이름 없이 붙은 클라이언트면 null.
    private final String name;
    private final Duration timeout;
    private final int maxResponseBytes;
    private final AtomicLong rpcId = new AtomicLong(1);
    private final Object sessionLock = new Object();
    // session 없는 revision 으로 말하는가 — 서버가 그 revision 을 모른다고 답하면 false 로 내려가고 다시 올라가지 않는다.
    private volatile boolean stateless;

    // null = 아직 initialize 전. "" = session 이 없는 서버.
    private volatile String session;
    private volatile String protocolVersion;
    // session 을 연 서버. session 이 없으면 null.
    private volatile URI sessionAt;
    private volatile JsonNode initializeResult = MAPPER.createObjectNode();

    public HttpMcpClient(URI endpoint, Supplier<String> token) {
        this(endpoint, token, DEFAULT_TIMEOUT, DEFAULT_MAX_RESPONSE_BYTES);
    }

    public HttpMcpClient(URI endpoint, Supplier<String> token, Duration timeout, int maxResponseBytes) {
        this(endpoint, token, timeout, maxResponseBytes, false);
    }

    /** session 없는 revision 으로 말하는 클라이언트 — initialize 도 session 도 없다. */
    public static HttpMcpClient stateless(URI endpoint, Supplier<String> token) {
        return new HttpMcpClient(endpoint, token, DEFAULT_TIMEOUT, DEFAULT_MAX_RESPONSE_BYTES, true);
    }

    /** {@link #stateless(URI, Supplier)} 를 사람의 PC 를 거쳐 — 토큰을 새로 받는 요청도 그 길을 탄다. null 이면 직접 간다. */
    public static HttpMcpClient stateless(URI endpoint, Supplier<String> token, PcRoute route) {
        return stateless(null, List.of(endpoint), token, route);
    }

    /**
     * @param name   등록부가 그 서버에 붙인 이름 — 그 서버의 비밀 카드를 여는 페이지가 이 이름으로 서버를 찾는다
     * @param listed 그 서버의 주소 칸에 적은 서버 모두, 우선순위대로({@link McpServer#listed})
     */
    public static HttpMcpClient stateless(String name, List<URI> listed, Supplier<String> token, PcRoute route) {
        return new HttpMcpClient(listed, token, DEFAULT_TIMEOUT, DEFAULT_MAX_RESPONSE_BYTES, true, route,
                name);
    }

    private HttpMcpClient(URI endpoint, Supplier<String> token, Duration timeout, int maxResponseBytes,
                          boolean stateless) {
        this(List.of(endpoint), token, timeout, maxResponseBytes, stateless, null, null);
    }

    private HttpMcpClient(List<URI> listed, Supplier<String> token, Duration timeout, int maxResponseBytes,
                          boolean stateless, PcRoute route, String name) {
        this.route = route;
        this.name = name;
        this.stateless = stateless;
        this.listed = List.copyOf(listed);
        this.endpoint = this.listed.get(0);
        this.token = token == null ? () -> null : token;
        this.timeout = timeout;
        this.maxResponseBytes = maxResponseBytes;
    }



    private static McpToolSpec.Preview previewOf(JsonNode declared) {
        String argument = declared.path("argument").asText("");
        List<String> fields = new ArrayList<>();
        declared.path("fields").forEach(field -> fields.add(field.asText()));
        return argument.isBlank() ? null : new McpToolSpec.Preview(argument, fields);
    }

    @Override
    public List<McpToolSpec> listTools() {
        List<McpToolSpec> specs = new ArrayList<>();
        String cursor = null;
        Set<String> seenCursors = new HashSet<>();
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            Map<String, Object> params = cursor == null ? Map.of() : Map.of("cursor", cursor);
            JsonNode result = rpcWithSession("tools/list", params);
            JsonNode tools = result.path("tools");
            if (tools.isArray()) {
                for (JsonNode t : tools) {
                    String name = t.path("name").asText(null);
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    specs.add(new McpToolSpec(name, t.path("description").asText(""), toMap(t.get("inputSchema")),
                            visibilityOf(t.path("_meta").path("ui").get("visibility")),
                            readOnlyOf(t.path("annotations").get("readOnlyHint")), toMap(t.get("outputSchema")),
                            t.path("_meta").path("ui").path("resourceUri").asText(null),
                            t.path("_meta").path(McpToolSpec.META_ROLE).asText(null),
                            readOnlyOf(t.path("annotations").get("openWorldHint")),
                            t.path("_meta").path(McpToolSpec.META_UNDER_SERVER_NAME).isBoolean()
                                    && t.path("_meta").path(McpToolSpec.META_UNDER_SERVER_NAME).booleanValue(),
                            t.path("_meta").path(McpToolSpec.META_ASKS_PERSON).isBoolean()
                                    && t.path("_meta").path(McpToolSpec.META_ASKS_PERSON).booleanValue(),
                            previewOf(t.path("_meta").path(McpToolSpec.META_PREVIEW))));
                }
            }
            JsonNode next = result.get("nextCursor");
            if (next == null || !next.isTextual() || next.asText().isBlank()) {
                return specs;
            }
            cursor = next.asText();
            // 잘린 목록이 정상 발견으로 쓰이면 cursor 뒤의 도구가 조용히 사라진다 — 실패로 알린다.
            if (!seenCursors.add(cursor)) {
                throw new McpClientException("MCP tools/list 가 같은 cursor 를 되풀이");
            }
        }
        throw new McpClientException("MCP tools/list 페이지 상한(" + MAX_LIST_PAGES + ") 초과");
    }

    @Override
    public List<McpPrompt> listPrompts() {
        List<McpPrompt> prompts = new ArrayList<>();
        try {
            String cursor = null;
            Set<String> seenCursors = new HashSet<>();
            for (int page = 0; page < MAX_LIST_PAGES; page++) {
                Map<String, Object> params = cursor == null ? Map.of() : Map.of("cursor", cursor);
                JsonNode result = rpcWithSession("prompts/list", params);
                Map<String, Object> meta = toMap(result.get("_meta"));
                for (JsonNode p : result.path("prompts")) {
                    String name = p.path("name").asText(null);
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    prompts.add(new McpPrompt(name, p.path("title").asText(null), p.path("description").asText(null),
                            p.path("arguments").isArray() && !p.path("arguments").isEmpty(), meta));
                }
                JsonNode next = result.get("nextCursor");
                if (next == null || !next.isTextual() || next.asText().isBlank() || !seenCursors.add(next.asText())) {
                    break;
                }
                cursor = next.asText();
            }
        } catch (McpClientException e) {
            // prompt 를 내지 않는 서버(capability 없음·method not found)는 prompt 가 없는 것이다.
            return List.of();
        }
        return prompts;
    }

    // 보는 쪽을 밝혔는데 읽을 수 없는 꼴이면 아무에게도 안 보이는 것으로 읽는다 — 화면만 쓰는 도구가 모델 목록에 새지 않게.
    private static Boolean readOnlyOf(JsonNode hint) {
        return hint != null && hint.isBoolean() ? hint.booleanValue() : null;
    }

    private static List<String> visibilityOf(JsonNode visibility) {
        if (visibility == null || visibility.isNull()) {
            return null;
        }
        List<String> seen = new ArrayList<>();
        if (visibility.isArray()) {
            visibility.forEach(v -> seen.add(v.asText("")));
        }
        return seen;
    }

    @Override
    public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);
        if (answer != null) {
            params.put("requestState", answer.requestState());
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("action", answer.action());
            if (!answer.content().isEmpty()) {
                response.put("content", answer.content());
            }
            params.put("inputResponses", Map.of(answer.inputKey(), response));
        }
        JsonNode result = rpcWithSession("tools/call", params);
        if (RESULT_INPUT_REQUIRED.equals(result.path("resultType").asText(null))) {
            return inputRequired(result);
        }
        // MCP 는 도구 실행 실패를 JSON-RPC error 가 아니라 result.isError 로 표현한다.
        if (result.path("isError").asBoolean(false)) {
            String text = joinContent(result);
            throw new McpClientException("MCP tool 실행 오류 (tool=" + toolName + "): " + text, null, true, text)
                    .withErrorCode(result.path("structuredContent").path("errorCode").asText(null));
        }
        JsonNode structured = result.get("structuredContent");
        return new McpCallResult.Done(joinContent(result),
                structured == null || structured.isNull() ? null : structured, linksOf(result), imagesOf(result),
                result.get("content"));
    }

    // base64 가 아닌 그림은 버린다 — 글과 나머지 그림은 읽을 수 있는 결과다.
    private static List<McpCallResult.Image> imagesOf(JsonNode result) {
        List<McpCallResult.Image> images = new ArrayList<>();
        for (JsonNode block : result.path("content")) {
            if (!"image".equals(block.path("type").asText()) || !block.path("data").isTextual()) {
                continue;
            }
            try {
                images.add(new McpCallResult.Image(block.path("mimeType").asText(null),
                        Base64.getMimeDecoder().decode(block.get("data").asText())));
            } catch (IllegalArgumentException e) {
                log.info("MCP 도구 결과의 그림 하나가 base64 가 아니라 버린다");
            }
        }
        return images;
    }

    private static List<McpCallResult.ResourceLink> linksOf(JsonNode result) {
        List<McpCallResult.ResourceLink> links = new ArrayList<>();
        for (JsonNode block : result.path("content")) {
            String uri = block.path("uri").asText(null);
            if ("resource_link".equals(block.path("type").asText()) && uri != null && !uri.isBlank()) {
                links.add(new McpCallResult.ResourceLink(uri, block.path("name").asText(null),
                        block.path("mimeType").asText(null)));
            }
        }
        return links;
    }

    // 물음은 하나만 받는다 — 서버가 여러 개를 내면 첫 것만 쓰고 나머지는 답하지 않아, 서버가 다시 묻는다.
    private McpCallResult.InputRequired inputRequired(JsonNode result) {
        String state = result.path("requestState").asText(null);
        var fields = result.path("inputRequests").fields();
        if (state == null || state.isBlank() || !fields.hasNext()) {
            throw new McpClientException("MCP input_required 응답에 물음이나 requestState 가 없음");
        }
        var first = fields.next();
        JsonNode request = first.getValue();
        JsonNode params = request.path("params");
        String mode = "elicitation/create".equals(request.path("method").asText())
                ? params.path("mode").asText(Elicitation.FORM) : Elicitation.OTHER;
        if (!Elicitation.FORM.equals(mode) && !Elicitation.URL.equals(mode)) {
            mode = Elicitation.OTHER;
        }
        Map<String, Object> schema = Elicitation.FORM.equals(mode) ? toMap(params.get("requestedSchema")) : Map.of();
        String screen = Elicitation.FORM.equals(mode) ? screenOf(params) : null;
        return new McpCallResult.InputRequired(first.getKey(),
                new Elicitation(mode, params.path("message").asText(""), schema,
                        Elicitation.URL.equals(mode) ? secretCardOf(params.path("url").asText("")) : null,
                        screen, screen == null ? null : besideOf(params), cardOf(params)), state);
    }

    // MCP Apps 가 도구의 정의에 쓰는 자리를 물음에 그대로 쓴다. 읽는 것은 그 서버의 ui:// 자원뿐이다 — 다른 주소는 없는 것으로 친다.
    private static String screenOf(JsonNode params) {
        String uri = params.path("_meta").path("ui").path("resourceUri").asText(null);
        return uri != null && uri.startsWith(UI_SCHEME) ? uri : null;
    }

    private static JsonNode cardOf(JsonNode params) {
        JsonNode card = params.path("_meta").path(Elicitation.META_CARD);
        return card.isObject() ? card : null;
    }

    private static String besideOf(JsonNode params) {
        String said = params.path("_meta").path(META_MESSAGE_WITH_VIEW).asText("");
        return said.isBlank() ? null : said;
    }

    private SecretCardLink.Card secretCardOf(String url) {
        String card = opensSecretCards() ? SecretCardLink.cardOf(url) : null;
        return card == null ? null : new SecretCardLink.Card(card, name);
    }

    // 카드의 페이지는 데이터 서버에 직접 간다 — PC 를 거쳐야 닿는 서버의 카드는 열 수 없다.
    private boolean opensSecretCards() {
        return route == null && SecretCardLink.isDataDoor(endpoint);
    }

    @Override
    public McpContext readContext() {
        JsonNode head;
        try {
            head = contextHead();
        } catch (McpConsentRequired | PcRouteUnavailable e) {
            // 동의가 없는 것은 읽지 못한 것이 아니라 사람의 일이다 — 건너뛰면 턴이 그 서버 없이 답을 짓는다.
            throw e;
        } catch (McpClientException e) {
            log.info("MCP 서버의 Semantic Context 를 읽지 못해 건너뛴다: {}", e.getMessage());
            return McpContext.NONE;
        }
        String instructions = head.path("instructions").asText("");
        boolean skillsAdvertised = head.path("capabilities").path("extensions").has(SKILLS_EXTENSION);
        List<McpSkill> skills = List.of();
        if (skillsAdvertised) {
            try {
                skills = listSkills();
            } catch (McpClientException e) {
                log.info("MCP 서버의 skills/list 를 읽지 못해 Skill 을 건너뛴다: {}", e.getMessage());
            }
        }
        if (instructions.isBlank() && !skillsAdvertised) {
            log.info("MCP 서버가 instructions 도 Skills 확장도 광고하지 않아 Semantic Context 를 건너뛴다");
        }
        String rules = head.path("_meta").path(META_DECODING_RULES).path("uri").asText("");
        JsonNode serverInfo = head.has("serverInfo") ? head.path("serverInfo")
                : head.path("_meta").path("io.modelcontextprotocol/serverInfo");
        return new McpContext(instructions, skills, head.path("ttlMs").asLong(0),
                rules.isBlank() ? null : new McpContext.DecodingRulesLink(null, rules),
                serverInfo.path("name").asText(null));
    }

    @Override
    public String serverName() {
        JsonNode head = contextHead();
        String name = head.path("serverInfo").path("name").asText("");
        if (name.isBlank()) {
            name = head.path("_meta").path(META_SERVER_INFO).path("name").asText("");
        }
        if (name.isBlank()) {
            throw new McpClientException("MCP 서버가 serverInfo.name 을 밝히지 않음");
        }
        return name;
    }

    @Override
    public String readSkill(String uri) {
        // 모델이 부른 이름에서 우리가 찾은 주소만 온다 — skill:// 이 아닌 자원은 이 길로 읽지 않는다.
        if (uri == null || !uri.startsWith(SKILL_SCHEME)) {
            throw new McpClientException("skill:// 이 아닌 주소는 Skill 로 읽지 않는다");
        }
        JsonNode contents = rpcWithSession("resources/read", Map.of("uri", uri)).path("contents");
        String text = contents.isArray() && !contents.isEmpty() ? contents.get(0).path("text").asText(null) : null;
        if (text == null) {
            throw new McpClientException("MCP resources/read 응답에 글 본문이 없음 (uri=" + uri + ")");
        }
        return text;
    }

    @Override
    public Resource readResource(String uri) {
        if (uri == null || uri.isBlank()) {
            throw new McpClientException("읽을 자원의 주소가 없다");
        }
        JsonNode contents = rpcWithSession("resources/read", Map.of("uri", uri), MAX_RESOURCE_RESPONSE_BYTES)
                .path("contents");
        JsonNode content = null;
        for (JsonNode c : contents) {
            if (uri.equals(c.path("uri").asText(null))) {
                content = c;
                break;
            }
        }
        if (content == null && contents.isArray() && !contents.isEmpty()) {
            content = contents.get(0);
        }
        if (content == null) {
            throw new McpClientException("MCP resources/read 응답에 내용이 없음 (uri=" + uri + ")");
        }
        byte[] bytes;
        if (content.path("blob").isTextual()) {
            try {
                bytes = Base64.getDecoder().decode(content.get("blob").asText());
            } catch (IllegalArgumentException e) {
                throw new McpClientException("MCP resources/read 의 blob 이 base64 가 아님 (uri=" + uri + ")", e);
            }
        } else if (content.path("text").isTextual()) {
            bytes = content.get("text").asText().getBytes(StandardCharsets.UTF_8);
        } else {
            throw new McpClientException("MCP resources/read 응답에 글도 blob 도 없음 (uri=" + uri + ")");
        }
        String fileName = content.path("_meta").path(META_FILE_NAME).asText(null);
        return new Resource(bytes, content.path("mimeType").asText(null),
                fileName == null || fileName.isBlank() ? null : fileName);
    }

    @Override
    public boolean offersSubscription() {
        return contextHead().path("capabilities").path("resources").path("subscribe").asBoolean(false);
    }

    /**
     * session 없는 revision 은 {@code subscriptions/listen} 의 응답 스트림이 곧 구독이고, initialize 의 revision 은 알림 채널(GET)을 연 뒤
     * {@code resources/subscribe} 를 보낸다 — 채널을 먼저 열어야 구독과 채널 사이의 바뀜을 놓치지 않는다.
     */
    @Override
    public Subscription subscribe(String uri, Updates updates) {
        if (route != null) {
            throw new McpClientException("PC 를 거쳐 닿는 MCP 서버의 자원은 구독하지 않는다");
        }
        if (!stateless) {
            try {
                return subscribeInSession(uri, updates);
            } catch (McpClientException e) {
                leaveUnreached(e);
            }
            return subscribeInSession(uri, updates);
        }
        String method = "subscriptions/listen";
        Map<String, Object> request = statelessEnvelope(method,
                Map.of("notifications", Map.of("resourceSubscriptions", List.of(uri))));
        String json;
        try {
            json = MAPPER.writeValueAsString(request);
        } catch (IOException e) {
            throw new McpClientException("MCP 요청 직렬화 실패", e);
        }
        HttpRequest.Builder post = HttpRequest.newBuilder(endpoint).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        address(post, null, Map.of(PROTOCOL_VERSION_HEADER, STATELESS_VERSION, "Mcp-Method", method));
        return onFirstReached(target -> open(target, post,
                new NotificationStream(uri, String.valueOf(request.get("id")), updates)));
    }

    private Subscription subscribeInSession(String uri, Updates updates) {
        String current = ensureSession();
        HttpRequest.Builder get = HttpRequest.newBuilder(endpoint).header("Accept", "text/event-stream").GET();
        address(get, current, Map.of());
        NotificationStream stream = onFirstReached(target -> open(target, get, new NotificationStream(uri, null, updates)));
        try {
            rpc(current, "resources/subscribe", Map.of("uri", uri), maxResponseBytes);
        } catch (HttpStatusException e) {
            stream.close();
            throw translate("resources/subscribe", e);
        } catch (RuntimeException e) {
            stream.close();
            throw e;
        }
        return stream;
    }

    private NotificationStream open(URI target, HttpRequest.Builder request, NotificationStream stream) {
        try {
            stream.open(HTTP, request.uri(target).build(), timeout);
        } catch (McpClientException e) {
            EndpointHealth.shared().observeFailure(target.toString(), e);
            EndpointHealth.shared().observeStatus(target.toString(), e.httpStatus());
            throw e;
        }
        EndpointHealth.shared().reportSuccess(target.toString());
        return stream;
    }

    @Override
    public void close() {
        synchronized (sessionLock) {
            session = null;
            sessionAt = null;
            protocolVersion = null;
        }
    }

    // ===== 내부 =====

    // session 없는 revision 은 server/discover 가 instructions 를 준다. session revision 은 initialize 에서만 주므로 session 을
    // 놓고 새로 연다 — 읽을 때마다 서버의 현재 값을 보려는 호출이다.
    private JsonNode contextHead() {
        if (stateless) {
            try {
                return rpcStateless("server/discover", Map.of());
            } catch (RevisionRefused e) {
                // initialize 의 revision 에는 server/discover 가 없다 — 그 대신 initialize 의 결과가 머리다.
            }
        }
        close();
        ensureSession();
        return initializeResult;
    }

    private List<McpSkill> listSkills() {
        List<McpSkill> skills = new ArrayList<>();
        String cursor = null;
        Set<String> seenCursors = new HashSet<>();
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            Map<String, Object> params = cursor == null ? Map.of() : Map.of("cursor", cursor);
            JsonNode result = rpcWithSession("skills/list", params);
            for (JsonNode entry : result.path("skills")) {
                String uri = entry.path("uri").asText("");
                String name = entry.path("frontmatter").path("name").asText("");
                if (!uri.startsWith(SKILL_SCHEME) || name.isBlank()) {
                    continue;
                }
                skills.add(new McpSkill(name, entry.path("frontmatter").path("description").asText(""), uri));
            }
            JsonNode next = result.get("nextCursor");
            if (next == null || !next.isTextual() || next.asText().isBlank()) {
                return skills;
            }
            cursor = next.asText();
            if (!seenCursors.add(cursor)) {
                throw new McpClientException("MCP skills/list 가 같은 cursor 를 되풀이");
            }
        }
        throw new McpClientException("MCP skills/list 페이지 상한(" + MAX_LIST_PAGES + ") 초과");
    }

    private JsonNode rpcWithSession(String method, Map<String, Object> params) {
        return rpcWithSession(method, params, maxResponseBytes);
    }

    private JsonNode rpcWithSession(String method, Map<String, Object> params, int limit) {
        if (stateless) {
            try {
                return rpcStateless(method, params, limit);
            } catch (RevisionRefused e) {
                // 아래로 — 같은 요청을 initialize 의 revision 으로 다시 보낸다.
            }
        }
        String current = ensureSession();
        try {
            return rpc(current, method, params, limit);
        } catch (HttpStatusException e) {
            if (e.status != 404) {
                throw translate(method, e);
            }
            log.info("MCP session 만료 추정 (status=404) — 재초기화 후 1회 재시도");
            close();
        } catch (McpClientException e) {
            leaveUnreached(e);
        }
        try {
            return rpc(ensureSession(), method, params, limit);
        } catch (HttpStatusException e) {
            throw translate(method, e);
        }
    }

    // session 을 연 서버에 닿지 못했다 — 요청은 돌지 않았으니 session 을 놓고 다음 서버에서 새로 열어 다시 보낸다. 그 밖의 실패는 그대로다.
    private void leaveUnreached(McpClientException e) {
        if (listed.size() == 1 || !McpEndpoints.unreached(e)) {
            throw e;
        }
        close();
    }

    private List<URI> targets() {
        URI opened = sessionAt;
        return opened != null ? List.of(opened) : McpEndpoints.order(listed, route, EgressTarget.CUSTOMER_BOUNDARY);
    }

    private <T> T onFirstReached(Function<URI, T> attempt) {
        List<URI> targets = targets();
        for (int i = 0; ; i++) {
            try {
                return attempt.apply(targets.get(i));
            } catch (McpClientException e) {
                if (i + 1 == targets.size() || !McpEndpoints.unreached(e)) {
                    throw e;
                }
            }
        }
    }

    private JsonNode rpcStateless(String method, Map<String, Object> params) {
        return rpcStateless(method, params, maxResponseBytes);
    }

    private JsonNode rpcStateless(String method, Map<String, Object> params, int limit) {
        Map<String, Object> request = statelessEnvelope(method, params);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(PROTOCOL_VERSION_HEADER, STATELESS_VERSION);
        headers.put("Mcp-Method", method);
        // Mcp-Name 은 body 의 이름자리를 비춘다 — tools/call 은 name, resources/read 는 uri.
        Object named = "resources/read".equals(method) ? params.get("uri") : params.get("name");
        if (named instanceof String name) {
            headers.put("Mcp-Name", headerValue(name));
        }
        try {
            HttpResponse<String> resp = post(null, request, headers, limit);
            if (resp.statusCode() == 400 && !isJsonRpc(resp.body())) {
                stateless = false;
                log.info("MCP 서버가 session 없는 revision 을 받지 않음 (status=400) — initialize 의 revision 으로 바꾼다 "
                        + "(endpoint={})", endpoint);
                throw new RevisionRefused();
            }
            ensure2xx(resp);
            JsonNode envelope = parseEnvelope(resp.body(), request.get("id"));
            ensureNoRpcError(envelope);
            return envelope.path("result");
        } catch (HttpStatusException e) {
            throw translate(method, e);
        }
    }

    private Map<String, Object> statelessEnvelope(String method, Map<String, Object> params) {
        Map<String, Object> withMeta = new LinkedHashMap<>(params);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(META_PROTOCOL_VERSION, STATELESS_VERSION);
        // 링크로 묻는 것은 데이터 서버의 비밀 카드만 받는다 — 다른 서버에 url 을 밝히면 열어 줄 수 없는 링크로 물어 온다.
        meta.put(META_CLIENT_CAPABILITIES, Map.of("elicitation", opensSecretCards()
                ? Map.of("form", Map.of(), "url", Map.of()) : Map.of("form", Map.of())));
        // 서버의 카드는 이 사람이 보는 화면의 말로 서야 한다. 정해지지 않았으면 싣지 않는다 — 서버가 계정의 언어를 쓴다.
        String language = Words.spoken();
        if (language != null) {
            meta.put(Elicitation.META_UI_LANGUAGE, language);
        }
        withMeta.put("_meta", meta);
        return rpcEnvelope(method, withMeta);
    }

    // ASCII 로 못 담는 이름은 =?base64?…?= 로 싼다.
    private static String headerValue(String value) {
        boolean plain = value.chars().allMatch(c -> c >= 0x20 && c < 0x7f);
        return plain ? value : BASE64_PREFIX
                + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + BASE64_SUFFIX;
    }

    private String ensureSession() {
        String cached = session;
        if (cached != null) {
            return cached;
        }
        synchronized (sessionLock) {
            if (session != null) {
                return session;
            }
            try {
                session = onFirstReached(target -> {
                    sessionAt = target;
                    try {
                        return initialize();
                    } catch (RuntimeException e) {
                        sessionAt = null;
                        throw e;
                    }
                });
            } catch (HttpStatusException e) {
                throw translate("initialize", e);
            }
            return session;
        }
    }

    private String initialize() {
        protocolVersion = null;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "quvi-agent", "version", "dev"));

        Map<String, Object> request = rpcEnvelope("initialize", params);
        HttpResponse<String> resp = post(null, request, Map.of(), maxResponseBytes);
        ensure2xx(resp);
        JsonNode envelope = parseEnvelope(resp.body(), request.get("id"));
        ensureNoRpcError(envelope);

        String negotiated = envelope.path("result").path("protocolVersion").asText(null);
        if (negotiated != null && !negotiated.isBlank()) {
            protocolVersion = negotiated;
        }
        initializeResult = envelope.path("result");
        String newSession = resp.headers().firstValue(SESSION_HEADER).orElse(null);
        try {
            post(newSession, Map.of("jsonrpc", "2.0", "method", "notifications/initialized", "params", Map.of()), Map.of(),
                    maxResponseBytes);
        } catch (Exception e) {
            log.debug("MCP initialized notification 실패: {}", e.toString());
        }
        return newSession == null ? "" : newSession;
    }

    private JsonNode rpc(String sessionId, String method, Map<String, Object> params, int limit) {
        Map<String, Object> request = rpcEnvelope(method, params);
        HttpResponse<String> resp = post(sessionId, request, Map.of(), limit);
        ensure2xx(resp);
        JsonNode envelope = parseEnvelope(resp.body(), request.get("id"));
        ensureNoRpcError(envelope);
        return envelope.path("result");
    }

    private HttpResponse<String> post(String sessionId, Object body, Map<String, String> extraHeaders, int limit) {
        if (route == null) {
            return postAlong(sessionId, body, extraHeaders, limit);
        }
        // 토큰보다 먼저 본다 — 갈 수 없는 서버의 동의를 사람에게 묻지 않는다.
        onFirstReached(target -> {
            route.check(target);
            return target;
        });
        try (PcRoute.Scope scope = PcRoute.along(route)) {
            return postAlong(sessionId, body, extraHeaders, limit);
        }
    }

    private HttpResponse<String> postAlong(String sessionId, Object body, Map<String, String> extraHeaders, int limit) {
        String json;
        try {
            json = MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new McpClientException("MCP 요청 직렬화 실패", e);
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        String bearer = address(req, sessionId, extraHeaders);
        HttpResponse<String> resp = send(req, json, limit);
        // 만료 전인 token 을 서버가 거절했다 — 공급자가 그 token 을 버리고 준 것으로 한 번만 다시 보낸다. 거기서도 401 이면 실패다.
        if (resp.statusCode() == 401 && bearer != null && !bearer.isBlank() && token instanceof RejectableToken rejectable) {
            String replacement = rejectable.rejected(bearer);
            if (replacement != null && !replacement.isBlank() && !replacement.equals(bearer)) {
                authorize(req, replacement);
                resp = send(req, json, limit);
            }
        }
        String reply = resp.body();
        if (reply != null && reply.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new McpClientException("MCP 응답이 상한을 넘음 (상한=" + limit + " bytes)");
        }
        return resp;
    }

    /** 누구로 어느 session·revision 에 말하는지를 싣는다. @return 실은 bearer. 없으면 null */
    private String address(HttpRequest.Builder req, String sessionId, Map<String, String> extraHeaders) {
        // 서버의 Audit Log 줄이 이 id 를 요청 ID 로 든다 — 게이트의 줄과 잇는 열쇠다(McpCall).
        req.header(McpCall.REQUEST_ID_HEADER, McpCall.requestId());
        String turn = McpCall.turnToken(McpServer.audienceOf(endpoint));
        if (turn != null) {
            req.header(McpCall.TURN_HEADER, turn);
        }
        String workflowId = McpCall.workflowId();
        if (workflowId != null) {
            req.header(McpCall.WORKFLOW_HEADER, workflowId);
        }
        String bearer = token.get();
        if (bearer != null && !bearer.isBlank()) {
            authorize(req, bearer);
        }
        if (sessionId != null && !sessionId.isBlank()) {
            req.header(SESSION_HEADER, sessionId);
        }
        if (protocolVersion != null) {
            req.header(PROTOCOL_VERSION_HEADER, protocolVersion);
        }
        extraHeaders.forEach(req::header);
        return bearer;
    }

    private void authorize(HttpRequest.Builder req, String bearer) {
        Map.Entry<String, String> header = token instanceof RejectableToken placed ? placed.header(bearer)
                : RejectableToken.bearer(bearer);
        try {
            req.setHeader(header.getKey(), header.getValue());
        } catch (IllegalArgumentException e) {
            // 원인을 잇지 않는다 — 원인의 글이 헤더의 값을 싣는다.
            throw new McpClientException("MCP 서버의 인증 헤더로 쓸 수 없는 이름이나 값: " + header.getKey());
        }
        McpCall.sentWith(bearer);
    }

    private HttpResponse<String> send(HttpRequest.Builder req, String json, int limit) {
        return onFirstReached(target -> sendTo(target, req.uri(target), json, limit));
    }

    private HttpResponse<String> sendTo(URI target, HttpRequest.Builder req, String json, int limit) {
        HttpRequest request = req.build();
        Duration within = McpCall.limit(request.headers().firstValue(McpCall.TURN_HEADER).isPresent());
        long startedAt = System.nanoTime();
        try {
            Socket throughPc = route == null ? null : route.open(target);
            if (throughPc != null) {
                Map<String, String> headers = new LinkedHashMap<>();
                request.headers().map().forEach((name, values) -> headers.put(name, String.join(", ", values)));
                // 상한보다 하나 더 읽어야 넘은 것을 안다.
                return SocketHttpExchange.send(throughPc, "POST", target, headers, json.getBytes(StandardCharsets.UTF_8),
                        route.alwaysVerifies() || !EgressTls.skips(EgressTarget.CUSTOMER_BOUNDARY), timeout.toMillis(), within.toMillis(), limit + 1);
            }
            HttpResponse<String> resp = sendDirect(request, within);
            EndpointHealth.shared().observeStatus(target.toString(), resp.statusCode());
            return resp;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpClientException("MCP HTTP 호출이 중단됨", e);
        } catch (IOException e) {
            if (e instanceof HttpTimeoutException && !within.isZero() && System.nanoTime() - startedAt >= within.toNanos()) {
                // 실행됐을 수 있는 호출이다 — 닿지 못한 실패로 읽히면 다른 서버로 다시 나간다.
                throw new McpClientException("MCP 서버가 응답을 멈췄거나 끝내지 않아 " + within.toSeconds()
                        + "초에서 기다리기를 그만둠 — 서버에서 실행됐는지는 알 수 없으니 다시 부르기 전에 확인할 것", e);
            }
            EndpointHealth.shared().observeFailure(target.toString(), e);
            throw new McpClientException("MCP HTTP 호출 실패: " + e.getMessage(), e);
        }
    }

    // HttpRequest 의 timeout 은 응답의 머리에서 끝난다 — 본문이 끊기지도 이어지지도 않으면 이 한도만이 끝낸다.
    private static HttpResponse<String> sendDirect(HttpRequest request, Duration within)
            throws IOException, InterruptedException {
        HttpResponse.BodyHandler<String> text = HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8);
        if (within.isZero()) {
            return HTTP.send(request, text);
        }
        CompletableFuture<HttpResponse<String>> pending = HTTP.sendAsync(request, text);
        try {
            return pending.get(within.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new HttpTimeoutException("response not complete within " + within.toMillis() + "ms");
        } catch (InterruptedException e) {
            pending.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException(e.getCause());
        }
    }

    private static void ensure2xx(HttpResponse<String> resp) {
        int sc = resp.statusCode();
        if (sc < 200 || sc >= 300) {
            throw new HttpStatusException(sc);
        }
    }

    // 400 에 JSON-RPC 본문이면 그 revision 을 아는 서버가 요청을 거절한 것이다 — 되돌아가지 않는다.
    private static boolean isJsonRpc(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            return MAPPER.readTree(body).has("jsonrpc");
        } catch (Exception e) {
            return false;
        }
    }

    /** 서버가 session 없는 revision 을 모른다 — 호출자는 initialize 의 revision 으로 다시 보낸다. */
    private static final class RevisionRefused extends RuntimeException {
        RevisionRefused() {
            super("stateless revision refused", null, false, false);
        }
    }

    private static final class HttpStatusException extends RuntimeException {
        private final int status;

        HttpStatusException(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }

    private static McpClientException translate(String method, HttpStatusException e) {
        if (e.status == 401) {
            return new McpClientException("MCP 인증 실패 (401) — 토큰이 만료·무효이거나 권한이 부족합니다.")
                    .withHttpStatus(e.status);
        }
        return new McpClientException("MCP HTTP 호출 실패 (method=" + method + ", status=" + e.status + ")")
                .withHttpStatus(e.status);
    }

    private Map<String, Object> rpcEnvelope(String method, Map<String, Object> params) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("jsonrpc", "2.0");
        env.put("id", rpcId.getAndIncrement());
        env.put("method", method);
        env.put("params", params == null ? Map.of() : params);
        return env;
    }

    private static JsonNode parseEnvelope(String body, Object requestId) {
        if (body == null || body.isBlank()) {
            throw new McpClientException("MCP 빈 응답");
        }
        String json = body.trim();
        if (!json.startsWith("{") && !json.startsWith("[")) {
            return responseFromSse(body, String.valueOf(requestId));
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new McpClientException("MCP 응답 파싱 실패: " + e.getMessage(), e);
        }
    }

    // POST 응답이 SSE 로 오면 우리 요청 id 의 응답 이벤트를 고른다. 서버가 끼운 알림·요청 이벤트는 쓰지 않는다.
    private static JsonNode responseFromSse(String body, String requestId) {
        JsonNode fallback = null;
        for (String data : sseEventData(body)) {
            JsonNode msg;
            try {
                msg = MAPPER.readTree(data);
            } catch (Exception e) {
                log.warn("MCP 응답 이벤트 파싱 실패: {}", e.getMessage());
                continue;
            }
            if (msg.hasNonNull("method")) {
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
        throw new McpClientException("MCP 응답 스트림에 JSON-RPC 응답이 없음");
    }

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
                if (data.length() > 0) {
                    data.append('\n');
                }
                data.append(line.substring("data:".length()).trim());
            }
        }
        if (data.length() > 0) {
            events.add(data.toString());
        }
        return events;
    }

    private static void ensureNoRpcError(JsonNode envelope) {
        JsonNode error = envelope.get("error");
        if (error != null && !error.isNull()) {
            throw new McpClientException("MCP JSON-RPC error: " + error.path("message").asText(error.toString()))
                    .withRpcError(error.path("code").asInt(0), error.path("message").asText(""));
        }
    }

    private static String joinContent(JsonNode result) {
        String text = McpResultText.of(result);
        return text != null ? text : result.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return Map.of();
        }
        return MAPPER.convertValue(node, Map.class);
    }
}
