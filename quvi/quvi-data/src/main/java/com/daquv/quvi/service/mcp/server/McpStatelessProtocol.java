package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.i18n.UiLanguage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * session 없는 revision 의 wire 규칙 — 어느 갈래의 요청인지 가르고, 헤더·{@code _meta} 를 검증하고, 결과에 그 revision 이
 * 요구하는 field 를 붙인다. 표면의 일(신원·카탈로그·Branch)은 모른다.
 */
public final class McpStatelessProtocol {

    private McpStatelessProtocol() {}

    /**
     * 목록 결과를 client 가 다시 묻지 않고 쓰는 시간. 이 서버는 목록이 바뀌었다는 알림을 보내지 않으므로, Tool Policy·
     * custom skill 을 고친 것이 client 에 닿는 데 걸리는 시간의 상한이 이것이다.
     */
    public static final long LIST_TTL_MS = 60_000L;

    // 사람마다 다르다 — Tool Policy 가 목록을 거르고 instructions 에 그 사람의 custom memory 가 붙는다. public 이면 앞단
    // 중계(mcp-fuse 같은)가 한 사람의 목록을 다른 사람에게 낼 수 있다.
    private static final String CACHE_SCOPE = "private";

    private static final Set<String> CACHEABLE_METHODS = Set.of(
            "server/discover", "tools/list", "prompts/list", "resources/list", "resources/templates/list",
            "resources/read", "events/list");

    /** {@code Mcp-Name} 헤더가 비추는 body field. */
    private static final Map<String, String> NAMED_METHODS = Map.of(
            "tools/call", "name", "prompts/get", "name", "resources/read", "uri",
            "events/poll", "name", "events/stream", "name", "events/subscribe", "name", "events/unsubscribe", "name");

    private static final String BASE64_PREFIX = "=?base64?";
    private static final String BASE64_SUFFIX = "?=";

    public record Rejection(int code, String message, JsonNode data) {}

    /**
     * 이 요청이 session 없는 revision 의 것인가. {@code initialize} 는 언제나 session revision 이다 — 그 revision 의
     * client 만 보내는 요청이다.
     */
    public static boolean isStateless(String method, JsonNode request, String headerVersion) {
        if ("initialize".equals(method)) {
            return false;
        }
        String meta = metaVersionOf(request);
        String claimed = meta != null ? meta : trimmed(headerVersion);
        if (claimed != null && McpServer.STATELESS_PROTOCOL_VERSIONS.contains(claimed)) {
            return true;
        }
        // _meta 에 version 을 싣는 것은 session 없는 revision 의 client 뿐이다 — 모르는 version 이면 그 갈래에서
        // supported 목록을 받아야 맞는 version 으로 다시 보낸다. session revision 의 400 을 받으면 initialize 로 물러난다.
        return meta != null && !McpServer.SESSION_PROTOCOL_VERSIONS.contains(meta);
    }

    /** @return 거절 사유, 통과면 null */
    public static Rejection validate(String method, JsonNode request, HttpServletRequest req) {
        String meta = metaVersionOf(request);
        if (meta == null) {
            return new Rejection(McpServer.ERR_INVALID_PARAMS,
                    "missing params._meta[\"" + McpServer.META_PROTOCOL_VERSION + "\"]", null);
        }
        String header = trimmed(req.getHeader(McpServer.HEADER_PROTOCOL_VERSION));
        if (!meta.equals(header)) {
            return new Rejection(McpServer.ERR_HEADER_MISMATCH, "Header mismatch: "
                    + McpServer.HEADER_PROTOCOL_VERSION + " header value '" + header
                    + "' does not match body value '" + meta + "'", null);
        }
        if (!McpServer.STATELESS_PROTOCOL_VERSIONS.contains(meta)) {
            return unsupportedVersion(meta);
        }
        if (!request.path("params").path("_meta").path(McpServer.META_CLIENT_CAPABILITIES).isObject()) {
            return new Rejection(McpServer.ERR_INVALID_PARAMS,
                    "missing params._meta[\"" + McpServer.META_CLIENT_CAPABILITIES + "\"]", null);
        }
        String methodHeader = req.getHeader(McpServer.HEADER_METHOD);
        if (!method.equals(methodHeader)) {
            return new Rejection(McpServer.ERR_HEADER_MISMATCH, "Header mismatch: " + McpServer.HEADER_METHOD
                    + " header value '" + methodHeader + "' does not match body value '" + method + "'", null);
        }
        String nameField = NAMED_METHODS.get(method);
        if (nameField != null) {
            String body = request.path("params").path(nameField).asText(null);
            String named = decodeHeaderValue(req.getHeader(McpServer.HEADER_NAME));
            if (named == null || !Objects.equals(body, named)) {
                return new Rejection(McpServer.ERR_HEADER_MISMATCH, "Header mismatch: " + McpServer.HEADER_NAME
                        + " header value '" + named + "' does not match body value '" + body + "'", null);
            }
        }
        return null;
    }

    /** 어느 갈래에서든 모르는 version 의 거절 — {@code supported} 를 보고 client 가 맞는 version 으로 다시 보낸다. */
    public static Rejection unsupportedVersion(String requested) {
        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ArrayNode supported = data.putArray("supported");
        McpServer.allProtocolVersions().forEach(supported::add);
        data.put("requested", requested);
        return new Rejection(McpServer.ERR_UNSUPPORTED_PROTOCOL_VERSION, "Unsupported protocol version", data);
    }

    /**
     * session revision 의 envelope 를 이 revision 의 것으로 — 결과에 {@code resultType}·{@code serverInfo}, 목록이면
     * cache 힌트를 붙인다. 계약: 받은 envelope 는 바꾸지 않는다(정적 카탈로그 node 를 돌려주는 경로가 있다).
     */
    public static JsonNode complete(JsonNode envelope, String method, JsonNode serverInfo) {
        if (!envelope.path("result").isObject()) {
            return envelope;
        }
        ObjectNode copy = envelope.deepCopy();
        ObjectNode result = (ObjectNode) copy.get("result");
        // 사람에게 묻는 결과는 input_required 를 이미 실었다 — complete 로 덮으면 client 가 묻지 않고 끝난 것으로 읽는다
        if (!result.has("resultType")) {
            result.put("resultType", "complete");
        }
        ObjectNode meta = result.path("_meta").isObject() ? (ObjectNode) result.get("_meta") : result.putObject("_meta");
        meta.set(McpServer.META_SERVER_INFO, serverInfo);
        if (CACHEABLE_METHODS.contains(method)) {
            result.put("ttlMs", LIST_TTL_MS);
            result.put("cacheScope", CACHE_SCOPE);
        }
        return copy;
    }

    /** 이 revision 에서 모르는 method 는 HTTP 404 다 — body 의 {@code -32601} 이 옛 HTTP+SSE 서버의 404 와 가른다. */
    public static boolean isMethodNotFound(JsonNode envelope) {
        return envelope.path("error").path("code").asInt(0) == McpServer.ERR_METHOD_NOT_FOUND;
    }

    /** body 가 {@code _meta} 에 실은 version. 없으면 null. */
    public static String metaVersionOf(JsonNode request) {
        JsonNode node = request.path("params").path("_meta").path(McpServer.META_PROTOCOL_VERSION);
        return node.isTextual() ? trimmed(node.asText()) : null;
    }

    /** body 가 {@code _meta} 에 실은 client 의 자기 소개. 싣지 않았으면 null. */
    public static McpSession.ClientInfo metaClientInfoOf(JsonNode request) {
        return McpSession.ClientInfo.of(request.path("params").path("_meta").get(McpServer.META_CLIENT_INFO));
    }

    /** 카드를 보는 화면이 밝힌 언어. 싣지 않았거나 모르는 언어면 비었다. */
    public static Optional<UiLanguage> metaUiLanguageOf(JsonNode request) {
        return UiLanguage.of(request.path("params").path("_meta").path(McpServer.META_UI_LANGUAGE).asText(null));
    }

    // 표준 헤더 값은 ASCII 로 못 담는 이름을 =?base64?…?= 로 싸서 보낸다. 깨진 값은 일치하지 않는 것으로 본다.
    private static String decodeHeaderValue(String value) {
        if (value == null || !value.startsWith(BASE64_PREFIX) || !value.endsWith(BASE64_SUFFIX)
                || value.length() < BASE64_PREFIX.length() + BASE64_SUFFIX.length()) {
            return value;
        }
        try {
            return new String(Base64.getDecoder().decode(
                    value.substring(BASE64_PREFIX.length(), value.length() - BASE64_SUFFIX.length())),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
