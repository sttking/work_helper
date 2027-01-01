package com.daquv.quviagent.mcp;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP 서버가 광고하는 도구 하나 — 이 agent 가 도구를 다르게 다루는 근거는 이름이 아니라 여기 실린 MCP 표준의 표시뿐이다.
 *
 * @param visibility    서버가 {@code _meta.ui.visibility} 로 밝힌 보는 쪽({@code model}·{@code app}). 밝히지 않았으면 null — 모델만 본다
 * @param readOnly      서버가 표준 {@code annotations.readOnlyHint} 로 밝힌 값. 밝히지 않았거나 불리언이 아니면 null
 * @param outputSchema  서버가 밝힌 {@code outputSchema}. 없으면 빈 map
 * @param uiResourceUri 결과를 그리는 MCP Apps 자원({@code _meta.ui.resourceUri}). 없으면 null
 * @param role          서버가 {@code _meta["com.daquv.quvi/role"]} 로 밝힌 이 도구의 자리({@code ROLE_*}). 없으면 null
 * @param openWorld     서버가 표준 {@code annotations.openWorldHint} 로 밝힌 값. 밝히지 않았거나 불리언이 아니면 null
 * @param underServerName 서버가 {@code _meta["com.daquv.quring/under-server-name"]} 를 {@code true} 로 밝혔는가 — 같은 도구를 내는
 *                      곳이 여럿이라 이름만으로 어디에 쓰는지 알 수 없다는 뜻이다({@link ToolsUnderServerName})
 * @param preview       서버가 {@code _meta["com.daquv.quring/preview"]} 로 밝힌 미리보기. 밝히지 않았거나 믿을 수 없는 꼴이면 null
 */
public record McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility,
                          Boolean readOnly, Map<String, Object> outputSchema, String uiResourceUri, String role,
                          Boolean openWorld, boolean underServerName, boolean asksPerson, Preview preview) {

    public static final String MODEL = "model";
    public static final String APP = "app";
    /** SQL 문장을 받는 인자가 JSON Schema 로 밝히는 미디어 타입. */
    public static final String SQL_MEDIA_TYPE = "application/sql";
    /** MCP 표준에 자리가 없는 "이 결과는 로그인이 든다" 를 quvi-data 가 제 이름 공간의 {@code _meta} 키로 밝힌다. */
    public static final String META_ROLE = "com.daquv.quvi/role";
    public static final String META_UNDER_SERVER_NAME = "com.daquv.quring/under-server-name";
    /** 서버가 이 도구는 쓰기 전에 스스로 사람에게 묻는다(elicitation)고 밝히는 {@code _meta} 키 — 표준에 자리가 없다. */
    public static final String META_ASKS_PERSON = "com.daquv.quring/asks-person";
    /** 서버가 이 도구의 어느 인자가 실제 실행을 가르는지 밝히는 {@code _meta} 키 — 표준에 자리가 없다. */
    public static final String META_PREVIEW = "com.daquv.quring/preview";
    public static final String ROLE_INQUIRY_PURPOSE_POLICY = "inquiry-purpose-policy";
    public static final String ROLE_INQUIRY_PURPOSE_CHOICE = "inquiry-purpose-choice";

    /**
     * 서버의 약속: {@code argument} 가 {@code false} 인 호출은 아무것도 바꾸거나 내보내지 않고, 실행하면 나갈 것을 답의 {@code fields} 칸에 싣는다.
     *
     * @param argument 입력 schema 맨 위의 불리언 인자
     * @param fields   사람에게 보일 답의 칸, 보일 순서대로. 그때 없는 칸은 답에서 빠질 수 있다
     */
    public record Preview(String argument, List<String> fields) {

        public Preview {
            fields = List.copyOf(fields);
        }

        /**
         * 이 인자로 부르면 미리보기인가. 인자가 없거나 JSON {@code false} 일 때만 그렇다 — {@code "false"}·{@code 0}·{@code null} 을 서버가
         * 어떻게 읽을지 여기서는 알 수 없으므로 실행으로 친다.
         */
        public boolean asked(Map<String, Object> arguments) {
            return !arguments.containsKey(argument) || Boolean.FALSE.equals(arguments.get(argument));
        }

        /** 미리보기로 보낼 인자 — 서버의 기본값에 기대지 않고 {@code false} 를 적는다. */
        public Map<String, Object> of(Map<String, Object> arguments) {
            Map<String, Object> out = new LinkedHashMap<>(arguments);
            out.put(argument, false);
            return out;
        }
    }

    public McpToolSpec {
        inputSchema = inputSchema == null ? Map.of() : inputSchema;
        outputSchema = outputSchema == null ? Map.of() : outputSchema;
        // 가를 인자가 불리언으로 서 있지 않으면 선언을 버린다 — 그러면 모든 호출을 실행으로 치고 묻는다.
        if (preview != null && (preview.fields().isEmpty()
                || !(properties(inputSchema).get(preview.argument()) instanceof Map<?, ?> p && "boolean".equals(p.get("type"))))) {
            preview = null;
        }
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility,
                       Boolean readOnly, Map<String, Object> outputSchema, String uiResourceUri, String role,
                       Boolean openWorld, boolean underServerName, boolean asksPerson) {
        this(name, description, inputSchema, visibility, readOnly, outputSchema, uiResourceUri, role, openWorld,
                underServerName, asksPerson, null);
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility,
                       Boolean readOnly, Map<String, Object> outputSchema, String uiResourceUri, String role,
                       Boolean openWorld, boolean underServerName) {
        this(name, description, inputSchema, visibility, readOnly, outputSchema, uiResourceUri, role, openWorld,
                underServerName, false);
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema) {
        this(name, description, inputSchema, null, null, null, null, null, null, false);
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility,
                       Boolean readOnly, Map<String, Object> outputSchema, String uiResourceUri) {
        this(name, description, inputSchema, visibility, readOnly, outputSchema, uiResourceUri, null, null, false);
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility) {
        this(name, description, inputSchema, visibility, null, null, null, null, null, false);
    }

    public McpToolSpec(String name, String description, Map<String, Object> inputSchema, List<String> visibility,
                       Boolean readOnly) {
        this(name, description, inputSchema, visibility, readOnly, null, null, null, null, false);
    }

    /** 다른 이름으로 서는 같은 도구. */
    public McpToolSpec named(String other) {
        return new McpToolSpec(other, description, inputSchema, visibility, readOnly, outputSchema, uiResourceUri, role,
                openWorld, underServerName, asksPerson, preview);
    }

    /** 모델의 도구 목록에 서는가 — 보는 쪽을 밝히고 그 안에 모델이 없으면(화면만 쓰는 도구) 아니다. */
    public boolean visibleToModel() {
        return visibility == null || visibility.contains(MODEL);
    }

    /** 화면(MCP Apps 의 앱)이 부를 수 있다고 서버가 밝혔는가 — 밝히지 않은 도구는 모델의 것이다. */
    public boolean callableByApp() {
        return visibility != null && visibility.contains(APP);
    }

    /** 서버가 이 도구는 아무것도 바꾸지 않는다고 밝혔는가 — 밝히지 않은 것은 바꾸는 것으로 친다. */
    public boolean declaredReadOnly() {
        return Boolean.TRUE.equals(readOnly);
    }

    /** 서버가 이 도구는 바깥 세계에 닿지 않는다고 밝혔는가 — MCP 의 기본값이 닿는 쪽이라, 밝히지 않은 것은 닿는 것으로 친다. */
    public boolean declaredClosedWorld() {
        return Boolean.FALSE.equals(openWorld);
    }

    /** 인자 가운데 SQL 문장을 받는다고 밝힌 것 — 맨 위 칸만 본다. */
    public Set<String> sqlArguments() {
        Set<String> out = new LinkedHashSet<>();
        properties(inputSchema).forEach((name, prop) -> {
            if (prop instanceof Map<?, ?> p && SQL_MEDIA_TYPE.equals(p.get("contentMediaType"))) {
                out.add(name);
            }
        });
        return out;
    }

    /** 입력 schema 가 이 칸들을 모두 밝혔는가. */
    public boolean takes(String... arguments) {
        return properties(inputSchema).keySet().containsAll(List.of(arguments));
    }

    /** outputSchema 가 이 칸들을 모두 밝혔는가 — outputSchema 가 없으면 아니다. */
    public boolean returns(String... fields) {
        return properties(outputSchema).keySet().containsAll(List.of(fields));
    }

    /** 입력 schema 가 밝힌 칸의 이름. */
    public Set<String> argumentNames() {
        return properties(inputSchema).keySet();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(Map<String, Object> schema) {
        return schema.get("properties") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
    }
}
