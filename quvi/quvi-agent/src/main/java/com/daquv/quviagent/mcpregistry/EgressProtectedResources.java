package com.daquv.quviagent.mcpregistry;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressHttpException;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.RoutedEgressHttpClient;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.oauth.OAuthDiscovery;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 서버의 {@code /.well-known/oauth-protected-resource} 를 읽는다 — MCP 인증 규격의 client 가 하는 대로, 주소의 경로가 있으면
 * 경로를 붙인 주소를 먼저 읽고 없으면 뿌리 주소를 읽는다. 읽는 곳은 등록이 받은 주소(PID-I18)와 그 서버가 밝힌 인가 서버뿐이다.
 * 리다이렉트는 따라가지 않는다.
 */
@Component
class EgressProtectedResources implements ProtectedResources {

    private static final long CONNECT_TIMEOUT_MS = 5_000L;
    private static final long READ_TIMEOUT_MS = 5_000L;
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final String WELL_KNOWN = "/.well-known/oauth-protected-resource";

    private final EgressHttpClient egress = new RoutedEgressHttpClient(CONNECT_TIMEOUT_MS, PcRoute::current);

    @Override
    public Metadata read(URI address) throws Unreadable {
        String origin = address.getScheme() + "://" + address.getRawAuthority();
        String path = address.getRawPath() == null ? "" : address.getRawPath().replaceAll("/+$", "");
        List<String> candidates = new ArrayList<>();
        if (!path.isEmpty()) {
            candidates.add(origin + WELL_KNOWN + path);
        }
        candidates.add(origin + WELL_KNOWN);
        // 어느 자리든 닿았으면 닿은 것이다 — 마지막 자리가 연결에 실패했다고 닿지 않은 서버로 말하지 않는다.
        Unreadable last = null;
        for (String url : candidates) {
            try {
                return parse(egress.getJsonCapped(EgressTarget.CUSTOMER_BOUNDARY, url, Map.of(), READ_TIMEOUT_MS,
                        MAX_BODY_BYTES));
            } catch (EgressHttpException e) {
                last = new Unreadable(Stage.HTTP, "HTTP " + e.statusCode() + " from " + url);
            } catch (IOException e) {
                if (last == null || last.stage() == Stage.UNREACHED) {
                    last = new Unreadable(Stage.UNREACHED, reason(e));
                }
            } catch (Unreadable e) {
                last = e;
            }
        }
        throw last;
    }

    @Override
    public AuthorizationServer authorizationServer(String issuer) throws Unreadable {
        Unreadable last = new Unreadable(Stage.HTTP, "no metadata at " + issuer);
        for (String url : OAuthDiscovery.asMetadataUrls(issuer)) {
            try {
                JsonNode json = JsonMappers.DEFAULT.readTree(egress.getJsonCapped(EgressTarget.CUSTOMER_BOUNDARY, url,
                        Map.of(), READ_TIMEOUT_MS, MAX_BODY_BYTES));
                if (json == null || !json.isObject()) {
                    last = new Unreadable(Stage.MALFORMED, "the metadata at " + url + " is not a JSON object");
                    continue;
                }
                boolean endpoints = json.path("authorization_endpoint").isTextual()
                        && json.path("token_endpoint").isTextual();
                boolean pkce = false;
                for (JsonNode method : json.path("code_challenge_methods_supported")) {
                    pkce |= "S256".equals(method.asText());
                }
                boolean registers = json.path("registration_endpoint").isTextual()
                        || json.path("client_id_metadata_document_supported").asBoolean(false);
                return new AuthorizationServer(endpoints, pkce, registers);
            } catch (EgressHttpException e) {
                last = new Unreadable(Stage.HTTP, "HTTP " + e.statusCode() + " from " + url);
            } catch (IOException e) {
                last = new Unreadable(Stage.UNREACHED, reason(e));
            }
        }
        throw last;
    }

    // 인증이 필요한 서버가 대부분이라 토큰 없는 initialize 는 거절당하는 것이 보통이다 — 답하면 이름을 얻고, 아니면 없는 대로 둔다.
    @Override
    public Optional<ServerInfo> serverInfo(URI address) {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
                + "\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"quring\",\"version\":\"dev\"}}}";
        try {
            HttpResponse<String> response = egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, address.toString(), body,
                    Map.of("Content-Type", "application/json", "Accept", "application/json, text/event-stream"),
                    READ_TIMEOUT_MS, MAX_BODY_BYTES);
            return response.statusCode() / 100 == 2 ? serverInfoOf(response.body()) : Optional.empty();
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    // 답은 JSON 한 덩어리이거나 SSE 의 data 줄이다.
    static Optional<ServerInfo> serverInfoOf(String body) {
        if (body == null) {
            return Optional.empty();
        }
        List<String> candidates = new ArrayList<>();
        candidates.add(body);
        for (String line : body.split("\\R")) {
            if (line.startsWith("data:")) {
                candidates.add(line.substring("data:".length()).strip());
            }
        }
        for (String candidate : candidates) {
            try {
                JsonNode info = JsonMappers.DEFAULT.readTree(candidate).path("result").path("serverInfo");
                String name = info.path("name").isTextual() ? info.path("name").asText().strip() : null;
                String title = info.path("title").isTextual() ? info.path("title").asText().strip() : null;
                if (name != null && !name.isEmpty() || title != null && !title.isEmpty()) {
                    return Optional.of(new ServerInfo(name, title));
                }
            } catch (IOException e) {
                // 이 줄은 JSON 이 아니다 — 다음 줄을 본다.
            }
        }
        return Optional.empty();
    }

    private static String reason(IOException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return message.length() > 200 ? message.substring(0, 200) : message;
    }

    static Metadata parse(String body) throws Unreadable {
        JsonNode json;
        try {
            json = JsonMappers.DEFAULT.readTree(body);
        } catch (IOException e) {
            throw new Unreadable("the metadata is not JSON");
        }
        if (json == null || !json.isObject() || !json.path("resource").isTextual()) {
            throw new Unreadable("the metadata names no resource");
        }
        String resourceName = json.path("resource_name").isTextual() ? json.path("resource_name").asText().strip() : null;
        return new Metadata(json.path("resource").asText(), texts(json, "authorization_servers"),
                texts(json, "scopes_supported"), resourceName == null || resourceName.isEmpty() ? null : resourceName);
    }

    // 없으면 빈 목록이다. 있는데 글의 목록이 아니면 서버가 틀리게 말한 것이다 — 일부만 받아 권한을 줄이거나 늘리지 않는다.
    private static List<String> texts(JsonNode json, String field) throws Unreadable {
        JsonNode array = json.path(field);
        List<String> out = new ArrayList<>();
        if (array.isMissingNode() || array.isNull()) {
            return out;
        }
        if (!array.isArray()) {
            throw new Unreadable(field + " is not a list");
        }
        for (JsonNode n : array) {
            if (!n.isTextual()) {
                throw new Unreadable(field + " holds a value that is not text");
            }
            out.add(n.asText());
        }
        return out;
    }
}
