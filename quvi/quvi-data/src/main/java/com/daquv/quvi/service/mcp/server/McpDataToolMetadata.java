package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 데이터 표면의 도구 정의에 MCP 표준의 표시 — {@code annotations}·{@code outputSchema}·{@code _meta.ui.visibility}·SQL 인자의
 * {@code contentMediaType} — 를 싣고, outputSchema 를 밝힌 도구의 성공 결과에 {@code structuredContent} 가 있게 한다. 어느 client 가
 * 붙어도 같은 표시다 — quvi-data 의 도구를 이름으로 아는 agent 가 없어도 같은 동작이 나오게 하는 자리다.
 *
 * <p>계약: outputSchema 를 밝힌 도구의 {@code structuredContent} 는 그 schema 에 맞아야 한다(MCP) — 실패 결과에 실리는 것까지다.
 * 도구의 결과 모양을 바꾸면 여기 schema 도 함께 바꾼다({@code McpDataToolOutputConformanceTest} 가 실제 결과로 잰다).
 */
@Slf4j
public final class McpDataToolMetadata {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** SQL 문장을 받는 인자와 결과 칸의 미디어 타입 — 이 표면에서 SQL 을 받는 인자는 모두 이름이 {@value #SQL_ARGUMENT} 다. */
    public static final String SQL_MEDIA_TYPE = "application/sql";
    static final String SQL_ARGUMENT = "sql";

    /** 사람이 화면에서 부르는 도구의 표시 — 모델에는 내지 않는 것과 모델에도 내는 것. */
    static final List<String> APP_ONLY = List.of("app");
    static final List<String> MODEL_AND_APP = List.of("model", "app");

    // card 가 그리는 것 — 모델에게 하는 말(notice)은 content 에만 있다.
    static final String DATA_RESPONSE_SCHEMA = """
            {"type": "object", "required": ["text", "parts", "tables"], "properties": {
              "text": {"type": "string"},
              "parts": {"type": "array", "items": {"type": "object", "required": ["text"],
                "properties": {"text": {"type": "string"}, "expression": {"type": "string"}}}},
              "tables": {"type": "array", "items": {"type": "object", "required": ["name", "rowCount"], "properties": {
                "name": {"type": "string"},
                "rowCount": {"type": "integer"},
                "sql": {"type": "string", "contentMediaType": "application/sql"}
              }}},
              "notices": {"type": "object"}
            }}""";

    // Data Endpoint 를 부른 결과 — 행, 또는 쓰기 endpoint 의 자리(행 없음)나 사람에게 물을 카드, 또는 돌지 않은 예약 갱신의 까닭. 모양마다
    // 다른 칸이라 요구하는 칸이 없다.
    static final String ENDPOINT_ROWS_SCHEMA = """
            {"type": "object", "properties": {
              "endpointId": {"type": "string"},
              "columns": {"type": "array", "items": {"type": "object", "required": ["name"],
                "properties": {"name": {"type": "string"}}}},
              "rows": {"type": "array"},
              "rowCount": {"type": "integer"},
              "truncated": {"type": "boolean"},
              "largeResult": {"type": "boolean"},
              "confirmRequired": {"type": "boolean"},
              "fromSnapshot": {"type": "boolean"},
              "offset": {"type": "integer"},
              "resultId": {"type": "string"},
              "skipped": {"type": "string"}
            }}""";

    static final String ENDPOINT_LIST_SCHEMA = """
            {"type": "object", "required": ["endpoints"], "properties": {
              "endpoints": {"type": "array", "items": {"type": "object", "required": ["endpointId"], "properties": {
                "endpointId": {"type": "string"},
                "sql": {"type": ["string", "null"], "contentMediaType": "application/sql"},
                "write": {"type": "object"}
              }}}
            }}""";

    private static final Map<String, Boolean> READ = hints(true, null, null);
    // 쓰는 도구는 넷 다 적는다(seed 의 annotations 와 같은 규칙) — destructive 는 있는 것을 바꾸거나 지울 수 있으면 참.
    private static final Map<String, Boolean> ADDS = hints(false, false, false);

    private static final Map<String, Map<String, Boolean>> OWN_ANNOTATIONS = ownAnnotations();
    private static final Map<String, JsonNode> OUTPUT_SCHEMAS = outputSchemas();
    private static final Map<String, List<String>> VISIBILITY = visibility();

    private final Map<String, Map<String, Boolean>> seeded;

    public McpDataToolMetadata() {
        this(SeedManifest.readSeededToolAnnotations());
    }

    McpDataToolMetadata(Map<String, Map<String, Boolean>> seeded) {
        Map<String, Map<String, Boolean>> s = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        s.putAll(seeded);
        this.seeded = Collections.unmodifiableMap(s);
    }

    private static Map<String, Boolean> hints(Boolean readOnly, Boolean destructive, Boolean idempotent) {
        Map<String, Boolean> h = new TreeMap<>();
        h.put("readOnlyHint", readOnly);
        if (destructive != null) {
            h.put("destructiveHint", destructive);
        }
        if (idempotent != null) {
            h.put("idempotentHint", idempotent);
        }
        h.put("openWorldHint", false);
        return Collections.unmodifiableMap(h);
    }

    // 이 표면 자신의 도구 — 질의 agent 의 도구(GetTableSchema·ExecuteSql·RetrieveCodeMapping·ReadAuditLog)는 seed 의 값이다.
    private static Map<String, Map<String, Boolean>> ownAnnotations() {
        Map<String, Map<String, Boolean>> a = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        a.put(McpDataPlaneService.TOOL_LIST_TABLES, READ);
        a.put(McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE, READ);
        a.put(McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT, ADDS);
        a.put(McpDataEndpointCatalog.TOOL_UPDATE_ENDPOINT, hints(false, true, true));
        // endpoint 하나가 쓰기를 품을 수 있다 — 부를 때마다 사람이 확인하지만 읽기가 아니다.
        a.put(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, hints(false, true, false));
        // 쓰는 endpoint 를 거절하고 읽는 것만 돈다 — 그래서 읽기라고 밝힌다. 이 표시가 앱이 읽을 때 사람에게 묻지 않는 근거다.
        a.put(McpDataEndpointCatalog.TOOL_READ_ENDPOINT, READ);
        a.put(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, READ);
        a.put(McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT, hints(false, true, true));
        Map<String, Boolean> notifies = new TreeMap<>(ADDS);
        notifies.put("openWorldHint", true);
        a.put(McpNotificationCatalog.TOOL_SEND_NOTIFICATION, Collections.unmodifiableMap(notifies));
        a.put(McpVocCatalog.TOOL_REGISTER_VOC, ADDS);
        a.put(McpStarterQuestionCatalog.TOOL_LIST_STARTER_QUESTIONS, READ);
        a.put(McpAuditLogCatalog.TOOL_EXPORT_AUDIT_LOG, READ);
        McpScreenToolCatalog.reads().forEach(name -> a.put(name, READ));
        // 화면의 쓰기는 사람이 승인한 뒤에만 돈다 — 무엇을 바꾸는지는 도구마다라 넓게 적는다.
        McpScreenToolCatalog.writes().forEach(name -> a.put(name, hints(false, true, false)));
        return Collections.unmodifiableMap(a);
    }

    private static Map<String, JsonNode> outputSchemas() {
        Map<String, JsonNode> s = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        s.put(McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE,
                parse(McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE, DATA_RESPONSE_SCHEMA));
        s.put(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT, parse(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT,
                ENDPOINT_ROWS_SCHEMA));
        s.put(McpDataEndpointCatalog.TOOL_READ_ENDPOINT, parse(McpDataEndpointCatalog.TOOL_READ_ENDPOINT,
                ENDPOINT_ROWS_SCHEMA));
        s.put(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, parse(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS,
                ENDPOINT_LIST_SCHEMA));
        return Collections.unmodifiableMap(s);
    }

    // 화면이 사람으로 부르는 도구 — 데이터 작업 화면의 표 목록·스키마·SQL 실행·결과 page 는 모델에게도 내는 도구이고, 시작 질문
    // 목록은 빈 대화 화면만 읽는다(모델은 prompts 로 같은 문장을 본다). 화면 도구는 자기 표시를 단다(McpScreenToolService).
    private static Map<String, List<String>> visibility() {
        Map<String, List<String>> v = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : List.of(McpDataPlaneService.TOOL_LIST_TABLES, "GetTableSchema", "RetrieveCodeMapping",
                "ExecuteSql")) {
            v.put(name, MODEL_AND_APP);
        }
        v.put(McpStarterQuestionCatalog.TOOL_LIST_STARTER_QUESTIONS, APP_ONLY);
        return Collections.unmodifiableMap(v);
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

    /** {@code tools/list} 의 result 사본에 표시를 단다 — 도구가 이미 단 표시({@code _meta.ui} 의 다른 칸 포함)는 그대로 둔다. */
    public JsonNode describe(JsonNode listResult) {
        if (!(listResult instanceof ObjectNode) || !listResult.path("tools").isArray()) {
            return listResult;
        }
        ObjectNode copy = listResult.deepCopy();
        for (JsonNode tool : copy.path("tools")) {
            if (tool instanceof ObjectNode def) {
                describeTool(def);
            }
        }
        return copy;
    }

    private void describeTool(ObjectNode def) {
        String name = def.path("name").asText("");
        Map<String, Boolean> hints = annotationsOf(name);
        if (hints != null && !def.has("annotations")) {
            ObjectNode node = def.putObject("annotations");
            // 정해진 순서로 — 같은 목록이 같은 바이트여야 client 의 캐시가 산다.
            new TreeMap<>(hints).forEach(node::put);
        }
        JsonNode schema = OUTPUT_SCHEMAS.get(name);
        if (schema != null) {
            def.set("outputSchema", schema.deepCopy());
        }
        List<String> visibility = VISIBILITY.get(name);
        if (visibility != null) {
            ObjectNode meta = def.has("_meta") && def.get("_meta").isObject() ? (ObjectNode) def.get("_meta")
                    : def.putObject("_meta");
            ObjectNode ui = meta.has("ui") && meta.get("ui").isObject() ? (ObjectNode) meta.get("ui")
                    : meta.putObject("ui");
            if (!ui.has("visibility")) {
                ArrayNode list = ui.putArray("visibility");
                visibility.forEach(list::add);
            }
        }
        String role = McpToolRoles.of(name);
        if (role != null) {
            ObjectNode meta = def.has("_meta") && def.get("_meta").isObject() ? (ObjectNode) def.get("_meta")
                    : def.putObject("_meta");
            if (!meta.has(McpScreenTool.META_ROLE)) {
                meta.put(McpScreenTool.META_ROLE, role);
            }
        }
        if (def.get("inputSchema") instanceof ObjectNode input) {
            markSql(input);
        }
    }

    private Map<String, Boolean> annotationsOf(String name) {
        Map<String, Boolean> own = OWN_ANNOTATIONS.get(name);
        if (own != null) {
            return own;
        }
        if (McpDataEndpointCatalog.isEndpointToolName(name)) {
            return OWN_ANNOTATIONS.get(McpDataEndpointCatalog.TOOL_CALL_ENDPOINT);
        }
        return seeded.get(name);
    }

    // properties·items 를 따라 내려가며 SQL 을 받는 문자열 칸에 단다.
    private static void markSql(ObjectNode schema) {
        if (schema.get("properties") instanceof ObjectNode props) {
            props.fields().forEachRemaining(field -> {
                if (!(field.getValue() instanceof ObjectNode prop)) {
                    return;
                }
                if (SQL_ARGUMENT.equals(field.getKey()) && takesString(prop)) {
                    prop.put("contentMediaType", SQL_MEDIA_TYPE);
                }
                markSql(prop);
            });
        }
        if (schema.get("items") instanceof ObjectNode items) {
            markSql(items);
        }
    }

    private static boolean takesString(JsonNode prop) {
        JsonNode type = prop.path("type");
        if (type.isTextual()) {
            return "string".equals(type.asText());
        }
        if (type.isArray()) {
            for (JsonNode t : type) {
                if ("string".equals(t.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 그 도구가 {@code tools/list} 에 밝힌 outputSchema — 밝히지 않은 도구면 null. */
    public static JsonNode outputSchema(String tool) {
        return tool == null ? null : OUTPUT_SCHEMAS.get(tool);
    }

    /** outputSchema 를 밝힌 도구 이름 — 대소문자를 가리지 않는다. */
    public static Set<String> declaringOutput() {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(OUTPUT_SCHEMAS.keySet());
        return Collections.unmodifiableSet(names);
    }

    /**
     * {@code tools/call} 의 result — outputSchema 를 밝힌 도구의 성공 결과에 {@code structuredContent} 가 없으면 그 JSON 칸을 싣는다.
     * 실패({@code isError})·사람에게 묻는 중인 결과({@code content} 가 없다)·밝히지 않은 도구는 그대로다.
     */
    public static JsonNode attach(String tool, JsonNode callResult) {
        if (tool == null || !OUTPUT_SCHEMAS.containsKey(tool) || !(callResult instanceof ObjectNode)
                || callResult.path("isError").asBoolean(false) || callResult.has("structuredContent")
                || !callResult.path("content").isArray()) {
            return callResult;
        }
        for (JsonNode item : callResult.path("content")) {
            if (!item.path("text").isTextual()) {
                continue;
            }
            try {
                if (MAPPER.readTree(item.path("text").asText()) instanceof ObjectNode o) {
                    ObjectNode copy = callResult.deepCopy();
                    copy.set("structuredContent", o);
                    return copy;
                }
            } catch (Exception e) {
                // JSON 이 아닌 칸 — 다음 칸을 본다
            }
        }
        log.warn("MCP DATA: outputSchema 를 밝힌 도구의 성공 결과에 JSON 이 없다 (tool={})", tool);
        return callResult;
    }
}
