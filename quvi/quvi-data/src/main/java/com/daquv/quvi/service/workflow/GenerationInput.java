package com.daquv.quvi.service.workflow;

import com.daquv.quvi.service.workflow.GenerationRequestFormatter;
import com.daquv.quvi.service.workflow.GenerationRequestParser;
import com.daquv.quvi.service.workflow.ParsedGenerationInput;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 한 Generation 이 기록한 입력을 필드로 나눈 것 — 본문 필드마다 한 text_store 행, tool choice 는 Generation 행의 컬럼에 저장돼 있고,
 * 읽기(도구·화면)가 이 모양으로 본다.
 *
 * <p>{@code tools}·{@code responseFormat} 은 구조화 기록에서는 정의 그대로({@code name, description, parameters} /
 * {@code name, schema}), 옛 기록(텍스트 하나)에서는 되읽은 글({@code name, raw} / {@code raw})이다 — 옛 기록은 정의를
 * 구조로 복원하지 않는다.
 */
public record GenerationInput(
        String systemPrompt,
        List<Map<String, Object>> messages,
        List<Map<String, Object>> tools,
        String toolChoice,
        Map<String, Object> responseFormat) {

    // 필드 이름은 text_store.field_name(VARCHAR 30) 이 상한이다.
    public static final String FIELD_SYSTEM_PROMPT = "systemPrompt";
    public static final String FIELD_MESSAGES = "messages";
    public static final String FIELD_TOOLS = "tools";
    public static final String FIELD_RESPONSE_FORMAT = "responseFormat";
    public static final List<String> FIELDS = List.of(
            FIELD_SYSTEM_PROMPT, FIELD_MESSAGES, FIELD_TOOLS, FIELD_RESPONSE_FORMAT);

    private static final TypeReference<List<Map<String, Object>>> LIST_OF_MAPS = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    // 되읽은 TOOLS 구역은 앞뒤 공백이 잘려 첫 블록의 들여쓰기가 없다.
    private static final Pattern TOOL_BLOCK = Pattern.compile("(?m)^ {0,2}\\[TOOL\\] ");

    public static GenerationInput fromStored(Map<String, String> fields, String toolChoice) {
        return new GenerationInput(
                emptyToNull(fields.get(FIELD_SYSTEM_PROMPT)),
                readList(fields.get(FIELD_MESSAGES)),
                readList(fields.get(FIELD_TOOLS)),
                emptyToNull(toolChoice),
                readMap(fields.get(FIELD_RESPONSE_FORMAT)));
    }

    /** 필드로 나뉘기 전의 기록 — 텍스트 하나를 구역 표지로 되읽는다. 메시지 경계는 추정이다. */
    public static GenerationInput fromLegacyText(String prompt) {
        ParsedGenerationInput parsed = GenerationRequestParser.parse(prompt);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (ConversationMessage m : parsed.messages()) {
            messages.add(normalize(messageMap(m)));
        }
        List<Map<String, Object>> tools = new ArrayList<>();
        if (parsed.toolsRaw() != null) {
            String[] blocks = TOOL_BLOCK.split(parsed.toolsRaw());
            for (String block : blocks) {
                if (block.isBlank()) continue;
                int nl = block.indexOf('\n');
                Map<String, Object> def = new LinkedHashMap<>();
                def.put("name", (nl < 0 ? block : block.substring(0, nl)).strip());
                def.put("raw", block.strip());
                tools.add(def);
            }
        }
        Map<String, Object> rf = null;
        String rfRaw = WorkflowTraceFormat.parsePromptSections(prompt).get("RESPONSE_FORMAT");
        if (rfRaw != null && !rfRaw.isBlank()) {
            rf = new LinkedHashMap<>();
            rf.put("raw", rfRaw);
        }
        return new GenerationInput(emptyToNull(parsed.systemPrompt()), messages, tools, parsed.toolChoice(), rf);
    }

    public List<String> toolNames() {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> t : tools) names.add(String.valueOf(t.get("name")));
        return names;
    }

    /** 사람이 읽는 텍스트("전체" 보기). 구조화 기록에서만 쓴다 — 옛 기록은 저장된 글이 있다. */
    public String toText() {
        List<ConversationMessage> msgs = new ArrayList<>();
        for (Map<String, Object> m : messages) msgs.add(toMessage(m));
        List<ToolDefinition> defs = new ArrayList<>();
        for (Map<String, Object> t : tools) {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = t.get("parameters") instanceof Map<?, ?> p ? (Map<String, Object>) p : null;
            defs.add(ToolDefinition.builder().name(String.valueOf(t.get("name")))
                    .description((String) t.get("description")).parameters(params).build());
        }
        ResponseFormatDto rf = null;
        if (responseFormat != null && responseFormat.get("schema") instanceof Map<?, ?> schema) {
            @SuppressWarnings("unchecked")
            Map<String, Object> s = (Map<String, Object>) schema;
            rf = ResponseFormatDto.builder().name((String) responseFormat.get("name")).schema(s).build();
        }
        return GenerationRequestFormatter.format(systemPrompt, msgs, defs.isEmpty() ? null : defs, toolChoice, rf);
    }

    // ── 메시지 ↔ 맵 ──

    private static Map<String, Object> messageMap(ConversationMessage m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", m.getRole());
        String content = m.hasMultimodalParts() ? GenerationRequestFormatter.renderParts(m.getParts()) : m.getContent();
        if (content != null) out.put("content", content);
        if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (ToolCall tc : m.getToolCalls()) {
                Map<String, Object> call = new LinkedHashMap<>();
                if (tc.getId() != null) call.put("id", tc.getId());
                call.put("name", tc.getName());
                if (tc.getArguments() != null) call.put("arguments", tc.getArguments());
                calls.add(call);
            }
            out.put("toolCalls", calls);
        }
        if (m.getToolCallId() != null) out.put("toolCallId", m.getToolCallId());
        return out;
    }

    @SuppressWarnings("unchecked")
    private static ConversationMessage toMessage(Map<String, Object> m) {
        List<ToolCall> calls = null;
        if (m.get("toolCalls") instanceof List<?> list) {
            calls = new ArrayList<>();
            for (Object o : list) {
                Map<String, Object> c = (Map<String, Object>) o;
                calls.add(ToolCall.builder().id((String) c.get("id")).name((String) c.get("name"))
                        .arguments((Map<String, Object>) c.get("arguments")).build());
            }
        }
        return ConversationMessage.builder().role((String) m.get("role")).content((String) m.get("content"))
                .toolCalls(calls).toolCallId((String) m.get("toolCallId")).build();
    }

    private static List<Map<String, Object>> readList(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return JsonMappers.DEFAULT.readValue(json, LIST_OF_MAPS);
        } catch (Exception e) {
            throw new IllegalStateException("stored generation field is not a JSON array", e);
        }
    }

    private static Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DEFAULT.readValue(json, MAP);
        } catch (Exception e) {
            throw new IllegalStateException("stored generation field is not a JSON object", e);
        }
    }

    // 저장 필드를 읽은 값과 같은 자바 타입으로 맞춘다 — 접두 비교가 타입 차이로 어긋나지 않게.
    private static Map<String, Object> normalize(Map<String, Object> m) {
        return JsonMappers.DEFAULT.convertValue(m, MAP);
    }

    // isBlank 가 아니다 — 공백뿐인 system prompt 도 기록된 입력이라 그대로 둔다.
    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
