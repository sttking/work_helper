package com.daquv.quviagent.secretcard;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 비밀 카드 페이지가 부르는 quvi-data 의 문({@code <데이터 서버>/secret-cards}) — 그 사람의 토큰으로 부르고 답의 {@code data} 를 그대로
 * 낸다. 카드는 quvi-data 가 서명한 것이라 그 서버만 읽는다: {@code server} 는 그 서버의 등록된
 * 이름이고, 이름이 없는 링크(다른 MCP client 가 연 것)는 첫 데이터 서버로 간다.
 *
 * <p>계약: 끝은 모두 {@link Result} 다(던지는 것은 쓸 수 없는 본문뿐이고 그것은 문자열 맵으로는 나지 않는다). 사람이 친 비밀과 발급된 비밀은 어디에도 남기지 않는다: 로그·예외 글·감사에
 * 싣지 않고, 실패 글은 quvi-data 가 사람에게 보이라고 쓴 {@code message} 와 이 클래스의 고정 문구뿐이다.
 */
@Slf4j
final class SecretCardDoor {

    // 이 이름으로 끝나는 서버만 문이다 — 다른 MCP 서버에는 비밀을 보내지 않는다.
    static final String DATA_DOOR = "/mcp/data";
    static final String CARDS = "/secret-cards";

    private static final long VIEW_TIMEOUT_MS = 30_000L;
    private static final long APPLY_TIMEOUT_MS = 60_000L;
    private static final int MESSAGE_MAX_CHARS = 1_000;

    sealed interface Result {

        /** quvi-data 의 {@code data}. 발급된 비밀을 실을 수 있어 글로 옮기지 않는다. */
        record Ok(JsonNode data) implements Result {
            @Override
            public String toString() {
                return "Ok[data kept out]";
            }
        }

        /** 링크가 다른 사람의 것이거나 만료·이미 답함·적용의 거절 — {@code message} 는 quvi-data 가 사람에게 보이라고 쓴 글이다. */
        record Refused(String message) implements Result {
        }

        /** 그 사람에게 데이터 서버의 grant 가 없다. */
        record Consent(McpConsentRequired required) implements Result {
        }

        /** 데이터 서버가 그 사람의 토큰을 받지 않았다. */
        record TokenRejected() implements Result {
        }

        record NoDoor() implements Result {
        }

        record AccountUnavailable() implements Result {
        }

        record Unreachable() implements Result {
        }
    }

    private final AttachedServers servers;
    private final PersonMcpTokens mcpTokens;
    private final PersonRuns runs;
    private final EgressHttpClient egress;

    SecretCardDoor(AttachedServers servers, PersonMcpTokens mcpTokens, PersonRuns runs, EgressHttpClient egress) {
        this.servers = servers;
        this.mcpTokens = mcpTokens;
        this.runs = runs;
        this.egress = egress;
    }

    Result view(String person, String server, String card) {
        return call(person, server, "GET", CARDS + "?card=" + URLEncoder.encode(card, StandardCharsets.UTF_8), null,
                VIEW_TIMEOUT_MS);
    }

    Result apply(String person, String server, String card, Map<String, String> secrets) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("card", card);
        if (secrets != null) {
            body.set("secrets", JsonMappers.DEFAULT.valueToTree(secrets));
        }
        return call(person, server, "POST", CARDS + "/apply", body, APPLY_TIMEOUT_MS);
    }

    Result cancel(String person, String server, String card) {
        return call(person, server, "POST", CARDS + "/cancel",
                JsonMappers.DEFAULT.createObjectNode().put("card", card), VIEW_TIMEOUT_MS);
    }

    private Result call(String person, String server, String method, String path, ObjectNode body, long timeoutMs) {
        if (!runs.isUsable(person)) {
            return new Result.AccountUnavailable();
        }
        // 이름이 가리키는 데이터 서버가 없으면 다른 서버로 돌리지 않는다 — 사람이 친 비밀이 엉뚱한 서버로 간다.
        Optional<McpServer> door = server == null || server.isBlank()
                ? servers.all().stream().filter(SecretCardDoor::isDataDoor).findFirst()
                : servers.registeredAs(server).filter(SecretCardDoor::isDataDoor);
        if (door.isEmpty()) {
            return new Result.NoDoor();
        }
        String token;
        try {
            token = mcpTokens.token(person, door.get().url());
        } catch (McpConsentRequired e) {
            return new Result.Consent(e);
        } catch (McpClientException e) {
            log.warn("[SecretCard] the person's token for the data server could not be had: {}", e.getMessage());
            return new Result.Unreachable();
        }
        // 서버가 platform 의 토큰을 받는 등록에서 쓸 수 없는 계정이면 토큰이 없다 — 서버가 401 로 거절했을 것과 같다.
        if (token == null || token.isBlank()) {
            return new Result.TokenRejected();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        Map.Entry<String, String> authorization = mcpTokens.header(door.get().url(), token);
        headers.put(authorization.getKey(), authorization.getValue());
        headers.put("Accept", "application/json");
        byte[] bytes = null;
        if (body != null) {
            headers.put("Content-Type", "application/json");
            try {
                bytes = JsonMappers.DEFAULT.writeValueAsBytes(body);
            } catch (JsonProcessingException e) {
                // 원인을 잇지 않는다 — 원인의 글이 본문 조각을 실을 수 있다.
                throw new IllegalStateException("secret card body could not be written");
            }
        }
        HttpResponse<byte[]> response;
        try {
            List<String> doors = new ArrayList<>();
            for (URI listed : door.get().listed()) {
                doors.add(address(listed, path));
            }
            byte[] sent = bytes;
            response = EndpointHealth.shared().call(doors, EgressTarget.CUSTOMER_BOUNDARY,
                    url -> egress.sendBytes(EgressTarget.CUSTOMER_BOUNDARY, method, url, sent, headers, timeoutMs));
        } catch (URISyntaxException e) {
            log.warn("[SecretCard] the data server's address is not one a request can be made to");
            return new Result.Unreachable();
        } catch (IOException e) {
            // 글은 싣지 않는다 — 어느 주소에 무엇을 보내다 났는지 모르는 채로 종류만 남긴다.
            log.warn("[SecretCard] the data server could not be reached: {}", e.getClass().getSimpleName());
            return new Result.Unreachable();
        }
        return answer(response.statusCode(), response.body());
    }

    private static Result answer(int status, byte[] body) {
        JsonNode json = parse(body);
        if (status >= 200 && status < 300) {
            if (json == null || !json.path("success").asBoolean(false)) {
                log.warn("[SecretCard] the data server answered {} with no success envelope", status);
                return new Result.Unreachable();
            }
            return new Result.Ok(json.get("data"));
        }
        if (status == 401) {
            return new Result.TokenRejected();
        }
        if (status >= 400 && status < 500) {
            String message = json == null ? null : json.path("message").asText(null);
            return new Result.Refused(message == null || message.isBlank() ? "The data server refused this card."
                    : message.length() > MESSAGE_MAX_CHARS ? message.substring(0, MESSAGE_MAX_CHARS) : message);
        }
        log.warn("[SecretCard] the data server answered {}", status);
        return new Result.Unreachable();
    }

    private static JsonNode parse(byte[] body) {
        try {
            return body == null || body.length == 0 ? null : JsonMappers.DEFAULT.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean isDataDoor(McpServer server) {
        return stripSlash(server.url().getPath()).endsWith(DATA_DOOR);
    }

    // 서버 주소의 query(?branch=)·fragment 는 문에 닿지 않는다.
    private static String address(URI url, String path) throws URISyntaxException {
        int query = path.indexOf('?');
        return new URI(url.getScheme(), url.getAuthority(),
                stripSlash(url.getPath()) + (query < 0 ? path : path.substring(0, query)), null, null)
                + (query < 0 ? "" : path.substring(query));
    }

    private static String stripSlash(String path) {
        String p = path == null ? "" : path;
        return p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
    }
}
