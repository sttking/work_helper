package com.daquv.quviagent.runtime.loop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.support.JsonMappers;

/**
 * 한 LLM 호출이 모델에게 보낸 입력을 필드로 나눈 것 — quvi-data 의 같은 이름 record 에서 옮겼다. 저장은 필드마다 한 칸이다.
 *
 * <p>함정: 이미지는 바이트를 싣지 않고 표지(종류·크기)만 싣는다 — 기록 칸에 수 MB 를 넣지 않는다.
 */
public record GenerationInput(String systemPrompt, List<Map<String, Object>> messages,
                              List<Map<String, Object>> tools, String toolChoice) {

    public static final String FIELD_SYSTEM_PROMPT = "systemPrompt";
    public static final String FIELD_MESSAGES = "messages";
    public static final String FIELD_TOOLS = "tools";
    public static final String FIELD_TOOL_CHOICE = "toolChoice";

    public static GenerationInput of(LlmRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (request.getMessages() != null) {
            for (LlmMessage m : request.getMessages()) {
                if (m != null) {
                    messages.add(messageMap(m));
                }
            }
        }
        List<Map<String, Object>> tools = new ArrayList<>();
        if (request.getTools() != null) {
            for (ToolDefinition t : request.getTools()) {
                Map<String, Object> def = new LinkedHashMap<>();
                def.put("name", t.getName());
                if (t.getDescription() != null) {
                    def.put("description", t.getDescription());
                }
                if (t.getParameters() != null) {
                    def.put("parameters", t.getParameters());
                }
                tools.add(def);
            }
        }
        String system = request.getSystemPrompt() == null || request.getSystemPrompt().isEmpty()
                ? null : request.getSystemPrompt();
        String choice = request.getToolChoice() == null ? null : request.getToolChoice().toString();
        return new GenerationInput(system, messages, tools, choice);
    }

    /** 저장할 칸 이름 → 글. {@code messages} 는 비어도 쓴다 — 이 칸이 입력을 남긴 기록의 표지다. */
    public Map<String, String> toStoredFields() {
        Map<String, String> out = new LinkedHashMap<>();
        if (systemPrompt != null) {
            out.put(FIELD_SYSTEM_PROMPT, systemPrompt);
        }
        out.put(FIELD_MESSAGES, array(messageJsons()));
        if (!tools.isEmpty()) {
            out.put(FIELD_TOOLS, array(toolJsons()));
        }
        if (toolChoice != null) {
            out.put(FIELD_TOOL_CHOICE, toolChoice);
        }
        return out;
    }

    /** 메시지마다의 글 — {@link #array} 로 이으면 {@code messages} 칸의 글이다. */
    public List<String> messageJsons() {
        return messages.stream().map(GenerationInput::json).toList();
    }

    /** 도구 정의마다의 글 — {@link #array} 로 이으면 {@code tools} 칸의 글이다. */
    public List<String> toolJsons() {
        return tools.stream().map(GenerationInput::json).toList();
    }

    public static String array(List<String> jsons) {
        return "[" + String.join(",", jsons) + "]";
    }

    public List<String> toolNames() {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> t : tools) {
            names.add(String.valueOf(t.get("name")));
        }
        return names;
    }

    private static Map<String, Object> messageMap(LlmMessage m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", m.getRole());
        String content = m.hasMultimodalParts() ? renderParts(m.getParts()) : m.getContent();
        if (content != null) {
            out.put("content", content);
        }
        if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
            List<Map<String, Object>> calls = new ArrayList<>();
            for (ToolCall tc : m.getToolCalls()) {
                Map<String, Object> call = new LinkedHashMap<>();
                if (tc.getId() != null) {
                    call.put("id", tc.getId());
                }
                call.put("name", tc.getName());
                if (tc.getArguments() != null) {
                    call.put("arguments", tc.getArguments());
                }
                calls.add(call);
            }
            out.put("toolCalls", calls);
        }
        if (m.getToolCallId() != null) {
            out.put("toolCallId", m.getToolCallId());
        }
        return out;
    }

    private static String renderParts(List<LlmContent> parts) {
        StringBuilder sb = new StringBuilder();
        if (parts != null) {
            for (LlmContent part : parts) {
                if (part instanceof TextPart tp) {
                    if (tp.getText() != null) {
                        sb.append(tp.getText()).append('\n');
                    }
                } else if (part instanceof ImagePart ip) {
                    sb.append("[IMAGE ").append(ip.getMediaType()).append(", ")
                            .append(ip.getData() == null ? 0 : ip.getData().length).append(" bytes]\n");
                } else if (part != null) {
                    sb.append('[').append(part.getClass().getSimpleName()).append("]\n");
                }
            }
        }
        return sb.toString().stripTrailing();
    }

    private static String json(Object value) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("generation input is not serializable", e);
        }
    }
}
