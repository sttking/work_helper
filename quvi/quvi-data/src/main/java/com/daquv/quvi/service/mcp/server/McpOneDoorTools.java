package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 문 하나({@link McpSurface#ONE})의 한 목록 — 데이터 도구와 operator tools 를 잇는다. 이름이 양쪽에 있으면 데이터 도구의 정의가 선다:
 * 데이터 도구는 그 사람의 Access Rules·Masking 으로 돌고, 연결이 Branch 로 옮겼으면 그 Branch 의 Semantic Layer 를 읽는다.
 * operator tools 에만 있는 인자는 그 정의에 더해 내고, 그 인자를 실은 호출은 operator tools 로 간다({@link #takesOnlyDataArguments}).
 */
public final class McpOneDoorTools {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpOneDoorTools() {
    }

    /**
     * @param data     데이터 도구의 {@code tools/list} 결과 — 바꾸지 않는다
     * @param operator operator tools 의 {@code tools/list} 결과 — 없으면 null(operator tools 를 받지 않는 사람)
     */
    public static JsonNode merge(JsonNode data, JsonNode operator) {
        ArrayNode tools = MAPPER.createArrayNode();
        Map<String, ObjectNode> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (JsonNode tool : data.path("tools")) {
            ObjectNode copy = tool.deepCopy();
            tools.add(copy);
            byName.putIfAbsent(copy.path("name").asText(), copy);
        }
        if (operator != null) {
            for (JsonNode tool : operator.path("tools")) {
                ObjectNode same = byName.get(tool.path("name").asText());
                if (same == null) {
                    tools.add(tool.deepCopy());
                    continue;
                }
                JsonNode extra = tool.path("inputSchema").path("properties");
                if (!(same.path("inputSchema") instanceof ObjectNode schema) || !extra.isObject()) {
                    continue;
                }
                ObjectNode properties = schema.has("properties") && schema.get("properties").isObject()
                        ? (ObjectNode) schema.get("properties") : schema.putObject("properties");
                for (Iterator<Map.Entry<String, JsonNode>> it = extra.fields(); it.hasNext(); ) {
                    Map.Entry<String, JsonNode> e = it.next();
                    if (!properties.has(e.getKey())) {
                        properties.set(e.getKey(), e.getValue().deepCopy());
                    }
                }
            }
        }
        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", tools);
        return result;
    }

    /**
     * 그 호출의 인자가 모두 데이터 도구 정의에 있는가 — 아니면 operator tools 에만 있는 인자를 실은 호출이다. 목록에 그 도구가 없으면 참이다
     * (데이터 도구가 거절을 말한다).
     */
    public static boolean takesOnlyDataArguments(JsonNode dataList, String tool, Set<String> arguments) {
        for (JsonNode t : dataList.path("tools")) {
            if (t.path("name").asText().equalsIgnoreCase(tool)) {
                Set<String> declared = new TreeSet<>();
                t.path("inputSchema").path("properties").fieldNames().forEachRemaining(declared::add);
                return declared.containsAll(arguments);
            }
        }
        return true;
    }

    /** operator tools 를 받지 않는 사람이 operator tools 를 불렀다 — 목록에 없던 것이라 도구 결과로 거절한다. */
    public static JsonNode notForThisRole(String tool) {
        return McpToolSupport.toolResult(MAPPER, ToolResponse.error(ToolResponse.NOT_PERMITTED, "Your role does not "
                + "carry " + tool + ", so this connection does not offer it to you. A person whose role carries it can "
                + "use it."), true);
    }
}
