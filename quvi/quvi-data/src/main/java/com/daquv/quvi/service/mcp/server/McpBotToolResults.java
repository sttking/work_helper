package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * operator tools 정의에 MCP 표준 {@code annotations}·{@code outputSchema} 를, 결과에 {@code structuredContent} 를 싣는다.
 * 값의 출처는 seed manifest 의 도구 항목이다.
 *
 * <p>operator tools 가 낸 응답이 나가는 마지막 자리에서 덧붙인다 — session 없는 revision 의 handle 바꾸기와 사람에게 물은 뒤의 결과까지
 * 지난 {@code content} 에서 꺼내야 글과 구조가 같은 것을 말한다. {@code content} 는 손대지 않는다. 데이터 도구의 정의와 결과에는 부르지
 * 않는다 — 이름이 양쪽에 있는 도구는 데이터 도구의 모양이 서고, 쓰기와 Suggestion 두 모양으로 답하는 편집 도구는 하나의 schema 로 밝힐 수
 * 없어 {@code outputSchema} 를 싣지 않는다(결과의 {@code structuredContent} 는 싣는다).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpBotToolResults {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /**
     * 사람에게 물을 카드를 낸 결과 — 그 client 가 사람에게 물을 수 없어 아무것도 쓰지 않고 카드를 그대로 돌려받은 것이다
     * (MSF-C16 의 확인 카드, 또는 Branch·Pull Request·Issue·Suggestion 카드). 아무것도 쓰지 않았으니 {@code applied} 는 있으면 늘
     * false 다.
     */
    static final String CARD_SCHEMA = """
            {"type": "object", "required": ["success", "data"], "properties": {
              "success": {"const": true},
              "data": {"type": "object", "anyOf": [{"required": ["applied"]}, {"required": ["suggestion"]}], "properties": {
                "applied": {"const": false},
                "created": {"const": false},
                "confirmRequired": {"const": true},
                "message": {"type": ["string", "null"]},
                "targets": {"type": ["array", "null"], "items": {"type": "string"}},
                "impact": {"type": ["object", "null"]},
                "changes": {"type": "array"},
                "leftOut": {"type": "array"},
                "previews": {"type": "array"},
                "warning": {"type": "string"},
                "secretFields": {"type": "array", "items": {"type": "string"}},
                "onBranch": {"type": "boolean"},
                "suggestion": {"type": "object", "required": ["kind"], "properties": {"kind": {"type": "string"}}}
              }}
            }}""";

    /**
     * 사람이 정한 뒤의 결과 — 누가({@code decidedBy}) 무엇을 골랐고({@code decision}) 무엇이 되었는지({@code result}). 사람이 답하지
     * 않아 글만 돌아온 결과는 그 글이 {@code result} 다.
     */
    static final String DECIDED_SCHEMA = """
            {"type": "object", "required": ["result"], "properties": {
              "decidedBy": {"type": "string"},
              "decision": {"type": "string"},
              "result": {}
            }}""";

    /**
     * 설정 영역({@code area})을 받는 도구가 그 영역으로 간 결과 — 영역 읽기({@code view}, 볼 수 있는 것만이면 {@code views}), 영역의
     * 시험({@code area}), 또는 {@code area} 가 Settings 화면({@code settings})일 때 그 화면의 Version 값({@code version}, ReadVersions)이나
     * 영역 목록({@code areas}). 영역에 쓰는 op 는 카드다.
     */
    static final String AREA_SCHEMA = """
            {"type": "object", "required": ["success", "data"], "properties": {
              "success": {"const": true},
              "data": {"type": "object", "anyOf": [{"required": ["view"]}, {"required": ["views"]}, {"required": ["area"]},
                {"required": ["version"]}, {"required": ["areas"]}]}
            }}""";

    private final Map<String, Map<String, Boolean>> annotations;
    private final Map<String, JsonNode> outputSchemas;
    private final Set<String> asksPerson;

    public McpBotToolResults() {
        this(SeedManifest.readSeededToolAnnotations(), SeedManifest.readSeededToolOutputSchemas(),
                SeedManifest.readSeededToolsAskingPerson());
    }

    McpBotToolResults(Map<String, Map<String, Boolean>> annotations, Map<String, String> outputSchemas,
                      Set<String> asksPerson) {
        Map<String, Map<String, Boolean>> a = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        a.putAll(annotations);
        this.annotations = Collections.unmodifiableMap(a);
        Set<String> asks = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        asks.addAll(asksPerson);
        this.asksPerson = Collections.unmodifiableSet(asks);
        Map<String, JsonNode> s = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        // 기동 때 한 번 푼다 — 깨진 schema 는 배포가 아니라 빌드에서 잡혀야 하니 여기서 기동을 멈춘다.
        outputSchemas.forEach((name, raw) -> s.put(name, published(name, parse(name, raw), asks.contains(name))));
        this.outputSchemas = Collections.unmodifiableMap(s);
    }

    private static JsonNode parse(String name, String raw) {
        try {
            JsonNode schema = MAPPER.readTree(raw);
            if (!"object".equals(schema.path("type").asText())) {
                throw new IllegalStateException("outputSchema of " + name + " must be an object schema");
            }
            return schema;
        } catch (Exception e) {
            throw new IllegalStateException("outputSchema of " + name + " is not a JSON schema", e);
        }
    }

    // 도구의 결과는 도구가 낸 그대로이거나 — 사람에게 묻는 도구면 물을 수 없어 돌려받은 카드나 사람이 정한 뒤의 결과, 설정 영역을
    // 받는 도구면 그 영역의 결과다. $defs 는 문서의 뿌리에서만 풀리므로 도구의 것을 뿌리로 올린다.
    private static JsonNode published(String name, JsonNode own, boolean asks) {
        boolean areas = ToolName.of(name).filter(BranchWriteTools.AREA_HOSTS::contains).isPresent();
        if (!asks && !areas) {
            return own;
        }
        ObjectNode tool = own.deepCopy();
        ObjectNode published = MAPPER.createObjectNode().put("type", "object");
        JsonNode defs = tool.remove("$defs");
        if (defs != null) {
            published.set("$defs", defs);
        }
        ArrayNode anyOf = published.putArray("anyOf").add(tool);
        if (asks) {
            anyOf.add(parse("card", CARD_SCHEMA)).add(parse("decided", DECIDED_SCHEMA));
        }
        if (areas) {
            anyOf.add(parse("area", AREA_SCHEMA));
        }
        return published;
    }

    /**
     * operator tools 의 {@code tools/list} result — 이름을 아는 도구마다 annotations·outputSchema 를 붙인 사본. 외부 MCP 서버의 도구는
     * 그대로다. Suggest 짝이 있는 편집 도구는 annotations 만 붙는다 — 한 이름이 쓰기와 Suggestion 두 모양으로 답한다.
     */
    public JsonNode describe(JsonNode listResult) {
        if (!(listResult instanceof ObjectNode) || !listResult.path("tools").isArray()) {
            return listResult;
        }
        ObjectNode copy = listResult.deepCopy();
        for (JsonNode tool : copy.path("tools")) {
            if (!(tool instanceof ObjectNode def)) {
                continue;
            }
            String name = def.path("name").asText("");
            Map<String, Boolean> hints = annotations.get(name);
            if (hints != null) {
                ObjectNode node = def.putObject("annotations");
                // 정해진 순서로 — 같은 목록이 같은 바이트여야 client 의 캐시가 산다.
                new TreeMap<>(hints).forEach(node::put);
            }
            JsonNode schema = AgentSuggestionService.suggestOf(name) != null ? null : outputSchemas.get(name);
            if (schema != null) {
                def.set("outputSchema", schema.deepCopy());
            }
        }
        return copy;
    }

    /**
     * {@code tools/call} 의 result — outputSchema 를 밝힌 도구의 성공 결과에 그 JSON 을 {@code structuredContent} 로 함께 싣는다.
     * 실패({@code isError})·사람에게 묻는 중인 결과({@code content} 가 없다)·외부 MCP 서버의 도구는 그대로다.
     */
    public JsonNode attach(String tool, JsonNode callResult) {
        if (tool == null || !outputSchemas.containsKey(tool) || !(callResult instanceof ObjectNode)
                || callResult.path("isError").asBoolean(false) || callResult.has("structuredContent")
                || !callResult.path("content").isArray()) {
            return callResult;
        }
        ObjectNode structured = toolJson(callResult);
        if (structured == null && asksPerson.contains(tool)) {
            // 사람이 답하지 않았다는 글뿐인 결과 — 정한 뒤의 결과 모양으로, 그 글을 그대로 싣는다
            structured = MAPPER.createObjectNode().put("result", text(callResult));
        }
        if (structured == null) {
            log.warn("MCP: outputSchema 를 밝힌 도구의 성공 결과에 JSON 이 없다 (tool={})", tool);
            return callResult;
        }
        ObjectNode copy = callResult.deepCopy();
        copy.set("structuredContent", structured);
        return copy;
    }

    /** {@code tools/list} 에 싣는 그 도구의 outputSchema — 밝히지 않은 도구면 null. */
    public JsonNode outputSchema(String tool) {
        return outputSchemas.get(tool);
    }

    // 도구의 JSON 은 첫 칸이 아닐 수 있다 — 사라진 Branch 를 알리는 글이 앞에 서고 Branch 안내가 뒤에 붙는다. 앞의 것은 JSON 이
    // 아니고 뒤의 것은 도구의 칸보다 뒤라, 첫 JSON object 칸이 도구의 것이다(McpStatelessHandles#finish 와 같은 규칙).
    private static ObjectNode toolJson(JsonNode callResult) {
        for (JsonNode item : callResult.path("content")) {
            if (!item.path("text").isTextual()) {
                continue;
            }
            try {
                if (MAPPER.readTree(item.path("text").asText()) instanceof ObjectNode o) {
                    return o;
                }
            } catch (Exception e) {
                // JSON 이 아닌 칸 — 다음 칸을 본다
            }
        }
        return null;
    }

    // Branch 가 사라졌다는 알림 칸은 도구의 글이 아니다
    private static String text(JsonNode callResult) {
        List<String> texts = new ArrayList<>();
        for (JsonNode item : callResult.path("content")) {
            if (item.path("text").isTextual() && !item.path("_meta").path(McpGonePin.NOTICE_META).asBoolean(false)) {
                texts.add(item.path("text").asText());
            }
        }
        return String.join("\n\n", texts);
    }
}
