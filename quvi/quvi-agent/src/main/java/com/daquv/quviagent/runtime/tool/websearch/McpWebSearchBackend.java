package com.daquv.quviagent.runtime.tool.websearch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 대화에 붙은 MCP 서버의 검색 도구 하나에 질문을 넘긴다 — 사내 검색이든 검색 서비스든 그 도구의 입출력 모양은 서버마다 달라, 질문을
 * 받을 인자는 도구 schema 에서 고르고 결과는 흔한 모양(JSON 의 결과 배열, 아니면 글과 그 안의 주소)에서 출처를 읽는다.
 *
 * <p>계약: 인스턴스는 한 턴의 것이다 — 그 턴을 일으킨 사람의 게이트로 부른다. 서버가 계정 연결을 요구하면
 * {@link UserActionRequired} 를 던진다 — 실패가 아니라 사람의 일이라 호출자가 턴을 끝낸다.
 */
public class McpWebSearchBackend implements WebSearchBackend {

    // 질문을 받는 인자로 먼저 보는 이름 — 이 중 하나가 schema 에 있으면 그것이다.
    private static final List<String> QUERY_NAMES = List.of("query", "q", "search_query", "question");
    // 결과 배열이 흔히 놓이는 자리. 값이 객체면 그 안의 results 를 본다(검색 API 가 web.results 처럼 싼다).
    private static final List<String> RESULT_KEYS = List.of("results", "sources", "items", "organic", "organic_results",
            "web", "data");
    private static final List<String> URL_KEYS = List.of("url", "link", "href", "uri");
    private static final List<String> TITLE_KEYS = List.of("title", "name");
    private static final List<String> SNIPPET_KEYS = List.of("snippet", "content", "text", "description", "summary");
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]\\n]+)]\\((https?://[^)\\s]+)\\)");
    private static final Pattern BARE_URL = Pattern.compile("https?://[^\\s<>()\\[\\]\"'`]+");
    // 글에서 주워 온 주소는 답이 인용한 것만이 아니다 — 목록이 길어지면 에이전트가 읽을 몫만 남긴다.
    private static final int MAX_TEXT_SOURCES = 20;

    private final ToolGate gate;
    private final String workflowId;
    private final String toolName;

    /** @param toolName 대화에 붙은 MCP 서버가 {@code tools/list} 에 내놓는 이름 그대로 */
    public McpWebSearchBackend(ToolGate gate, String workflowId, String toolName) {
        this.gate = gate;
        this.workflowId = workflowId;
        this.toolName = toolName;
    }

    @Override
    public Result search(String query) throws WebSearchException {
        // 도구는 부를 때 본다 — 서버가 지금 내놓지 않는 도구는 그 순간의 실패로 드러나야 한다.
        McpToolSpec spec;
        try {
            spec = gate.listTools().stream().filter(t -> toolName.equals(t.name())).findFirst().orElse(null);
            if (spec == null) {
                List<McpConsentRequired> unlinked = unlinkedOwners();
                if (!unlinked.isEmpty()) {
                    throw McpConsentRequired.all(unlinked);
                }
                throw new WebSearchException("MCP tool " + toolName + " is not available");
            }
        } catch (McpConsentRequired e) {
            throw new UserActionRequired(e.getMessage());
        } catch (RuntimeException e) {
            // 서버가 목록을 내지 못했다 — 검색이 돌지 않은 것이다.
            throw new WebSearchException(e.getMessage(), e);
        }
        String argument = queryArgument(spec.inputSchema());
        if (argument == null) {
            throw new WebSearchException("Cannot tell which argument of MCP tool " + toolName + " takes the question");
        }
        ToolGate.Read read = gate.read(workflowId, toolName, Map.of(argument, query));
        if (read instanceof ToolGate.Read.Done done) {
            return parse(done.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new UserActionRequired(action.message());
        }
        throw new WebSearchException(read instanceof ToolGate.Read.Refused refused ? refused.text()
                : ((ToolGate.Read.Unreachable) read).reason());
    }

    // 목록에 없는 검색 도구를 냈을 수 있는, 이 사람이 아직 연결하지 않은 서버. 연결 전에는 그 서버의 목록을 읽을 수 없어 이름의 머리로만
    // 가려낸다 — 머리가 없으면 어느 서버의 것인지 몰라 모두다.
    private List<McpConsentRequired> unlinkedOwners() {
        if (gate.turnsOff(toolName) || gate.toolServers().containsKey(toolName)) {
            // Group 이 껐거나 연결된 서버가 화면에만 내놓는 도구다 — 계정을 연결해도 풀리지 않는다.
            return List.of();
        }
        List<McpConsentRequired> pending = gate.consentPending();
        int cut = toolName.indexOf(McpServerSet.SEPARATOR);
        if (cut <= 0) {
            return pending;
        }
        String head = toolName.substring(0, cut);
        List<McpConsentRequired> named = pending.stream().filter(p -> p.server().equals(head)).toList();
        // 붙은 서버의 이름이면 그 서버의 일이다 — 목록을 못 낸 것이어도 다른 서버를 연결해서 풀리지 않는다.
        return !named.isEmpty() || gate.attachedServers().contains(head) ? named : pending;
    }

    /** 질문을 받을 인자 이름 — 알려진 이름, 아니면 문자열 인자가 하나뿐일 때 그것. 못 고르면 null. */
    static String queryArgument(Map<String, Object> schema) {
        if (schema == null || !(schema.get("properties") instanceof Map<?, ?> props) || props.isEmpty()) {
            return null;
        }
        for (String name : QUERY_NAMES) {
            if (props.containsKey(name)) {
                return name;
            }
        }
        List<String> strings = new ArrayList<>();
        for (Map.Entry<?, ?> e : props.entrySet()) {
            if (e.getValue() instanceof Map<?, ?> p && "string".equals(p.get("type"))) {
                strings.add(String.valueOf(e.getKey()));
            }
        }
        if (strings.size() == 1) {
            return strings.get(0);
        }
        if (schema.get("required") instanceof List<?> required) {
            List<String> requiredStrings = strings.stream().filter(required::contains).toList();
            if (requiredStrings.size() == 1) {
                return requiredStrings.get(0);
            }
        }
        return null;
    }

    static Result parse(String text) {
        String body = text == null ? "" : text.strip();
        JsonNode json = readJson(body);
        if (json != null) {
            JsonNode items = resultArray(json);
            if (items != null) {
                List<Source> sources = new ArrayList<>();
                for (JsonNode item : items) {
                    String url = firstText(item, URL_KEYS);
                    if (url != null) {
                        sources.add(new Source(firstText(item, TITLE_KEYS), url, firstText(item, SNIPPET_KEYS)));
                    }
                }
                // 주소 있는 항목이 없으면 answer 가 있어도 아래로 — answer 만 남기면 글의 나머지와 그 안의 주소를 버린다.
                if (!sources.isEmpty()) {
                    String answer = json.isObject() ? firstText(json, List.of("answer")) : null;
                    return new Result(answer, sources, false);
                }
            }
        }
        // 모양을 모르는 결과 — 글 전체를 답으로 두고, 그 안의 주소를 출처로 줍는다.
        return new Result(body.isEmpty() ? null : body, sourcesInText(body), false);
    }

    private static JsonNode readJson(String body) {
        if (!body.startsWith("{") && !body.startsWith("[")) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonNode resultArray(JsonNode json) {
        if (json.isArray()) {
            return json;
        }
        for (String key : RESULT_KEYS) {
            JsonNode v = json.path(key);
            if (v.isArray()) {
                return v;
            }
            if (v.isObject() && v.path("results").isArray()) {
                return v.path("results");
            }
        }
        return null;
    }

    private static String firstText(JsonNode node, List<String> keys) {
        for (String key : keys) {
            JsonNode v = node.path(key);
            if (v.isTextual() && !v.asText().isBlank()) {
                return v.asText();
            }
        }
        return null;
    }

    private static List<Source> sourcesInText(String body) {
        Map<String, Source> found = new LinkedHashMap<>();
        Matcher link = MARKDOWN_LINK.matcher(body);
        while (link.find()) {
            found.putIfAbsent(link.group(2), new Source(link.group(1), link.group(2), null));
        }
        Matcher bare = BARE_URL.matcher(body);
        while (bare.find()) {
            // 문장 끝 구두점은 주소가 아니다.
            String url = bare.group().replaceAll("[.,;:!?]+$", "");
            found.putIfAbsent(url, new Source(null, url, null));
        }
        return found.values().stream().limit(MAX_TEXT_SOURCES).toList();
    }
}
