package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * MCP Registry 표준 {@code server.json} 을 읽고 만든다 — 서버 하나의 설명서(이름·버전·접속 좌표)다.
 *
 * <p>quvi-data 가 붙을 수 있는 모양만 받는다: {@code remotes} 의 {@code streamable-http} 하나. {@code packages}(로컬
 * 실행)와 {@code sse} 는 quvi client 가 붙지 못하므로 등록을 세우지 않는다 — 붙지 못하는 서버가 "쓰는 중"으로
 * 서면 운영자는 연결이 된 것으로 읽는다.
 *
 * <p>{@code headers} 는 거절하지 않고 경고만 한다. quvi-data 는 무인증 | OAuth 2.1 두 가지로만 붙고 고정 헤더 값을
 * 보관하지 않는다 — 선언된 헤더는 그대로 저장되지만 붙지 않는다.
 */
public final class McpServerJson {

    public static final String SCHEMA = "https://static.modelcontextprotocol.io/schemas/2025-12-11/server.schema.json";

    // 공식 schema 의 name 패턴 — 역 DNS 이름공간 하나와 서버 이름 하나.
    private static final Pattern NAME = Pattern.compile("^[a-zA-Z0-9.-]+/[a-zA-Z0-9._-]+$");
    private static final int NAME_MAX = 200;
    private static final int VERSION_MAX = 100;
    private static final String STREAMABLE_HTTP = "streamable-http";

    private McpServerJson() {}

    /** @param warnings 등록은 서지만 사람이 알아야 하는 것 — 붙지 않는 헤더 등 */
    public record Parsed(String name, String version, String title, String description,
                         String endpoint, List<String> warnings) {}

    /** 틀리면 {@link BusinessException}(INVALID_INPUT) — 메시지가 사람에게 그대로 간다. */
    public static Parsed parse(String text) {
        if (text == null || text.isBlank()) {
            throw invalid("server.json 이 비었습니다");
        }
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(text);
        } catch (JsonProcessingException e) {
            throw invalid("server.json 이 JSON 이 아닙니다: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw invalid("server.json 은 JSON 객체여야 합니다");
        }
        String name = text(root, "name");
        if (name == null) throw invalid("name 이 없습니다");
        if (name.length() > NAME_MAX || !NAME.matcher(name).matches()) {
            throw invalid("name 은 'io.github.회사/서버' 처럼 이름공간/이름 꼴이어야 합니다: " + name);
        }
        String version = text(root, "version");
        if (version == null) throw invalid("version 이 없습니다");
        if (version.length() > VERSION_MAX) throw invalid("version 이 너무 깁니다");
        String description = text(root, "description");
        if (description == null) throw invalid("description 이 없습니다");

        List<String> warnings = new ArrayList<>();
        JsonNode remote = pickRemote(root, warnings);
        String url = text(remote, "url");
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw invalid("remotes 의 url 이 http(s) 주소가 아닙니다: " + url);
        }
        // 요청은 길이 제한 없이 저장되고 url 은 승인 때 endpoint column 으로 옮겨진다 — 여기서 막지 않으면
        // 요청·미리보기는 통과하고 승인이 DB 오류로 깨진다.
        if (url.length() > RemoteMcpServer.MAX_ENDPOINT) {
            throw invalid("remotes 의 url 은 " + RemoteMcpServer.MAX_ENDPOINT + "자까지입니다 (" + url.length() + "자)");
        }
        // url 변수는 쓰는 쪽이 값을 채우는 자리다 — quvi-data 는 그 값을 받을 칸이 없다.
        if (url.contains("{")) {
            throw invalid("url 에 변수({...})가 있습니다. quvi 는 url 변수를 채우지 않습니다: " + url);
        }
        JsonNode headers = remote.get("headers");
        if (headers != null && headers.isArray() && !headers.isEmpty()) {
            List<String> names = new ArrayList<>();
            headers.forEach(h -> names.add(text(h, "name")));
            warnings.add("quvi 는 server.json 의 headers 를 붙이지 않습니다(인증은 무인증·OAuth 두 가지): "
                    + String.join(", ", names));
        }
        return new Parsed(name, version, text(root, "title"), description, url, List.copyOf(warnings));
    }

    /** 칸으로 친 등록을 server.json 으로 — 사람이 server.json 없이 등록해도 이력은 같은 모양이 된다. */
    public static String generate(String name, String version, String description, String endpoint) {
        ObjectNode root = JsonMappers.DEFAULT.createObjectNode();
        root.put("$schema", SCHEMA);
        root.put("name", name);
        root.put("description", description);
        root.put("version", version);
        ArrayNode remotes = root.putArray("remotes");
        ObjectNode remote = remotes.addObject();
        remote.put("type", STREAMABLE_HTTP);
        remote.put("url", endpoint);
        return pretty(root);
    }

    /**
     * 이 기능 전에 등록된 서버의 이름 — 그때는 이름이 없었다. alias 를 이름공간 {@code local} 아래 둔다.
     * 이름에 못 쓰는 글자는 {@code -} 로 바꾼다.
     */
    public static String legacyName(String alias) {
        String safe = alias == null ? "" : alias.replaceAll("[^a-zA-Z0-9._-]", "-");
        return "local/" + (safe.isEmpty() ? "server" : safe);
    }

    private static JsonNode pickRemote(JsonNode root, List<String> warnings) {
        JsonNode remotes = root.get("remotes");
        List<JsonNode> streamable = new ArrayList<>();
        List<String> otherTypes = new ArrayList<>();
        if (remotes != null && remotes.isArray()) {
            for (JsonNode r : remotes) {
                String type = text(r, "type");
                if (STREAMABLE_HTTP.equals(type)) streamable.add(r);
                else otherTypes.add(type);
            }
        }
        if (streamable.isEmpty()) {
            if (!otherTypes.isEmpty()) {
                throw invalid("quvi 는 remotes 의 streamable-http 로만 붙습니다. 이 server.json 의 remotes: "
                        + String.join(", ", otherTypes));
            }
            throw invalid("remotes(원격 서버 주소)가 없습니다. packages(로컬 실행)로만 된 서버는 quvi 가 붙지 못합니다");
        }
        if (streamable.size() > 1) {
            warnings.add("streamable-http remote 가 " + streamable.size() + "개입니다 — 첫 번째로 붙습니다");
        }
        return streamable.get(0);
    }

    private static String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) return null;
        return v.asText().trim();
    }

    private static String pretty(JsonNode node) {
        try {
            return JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
