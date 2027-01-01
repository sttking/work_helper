package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.daquv.quvi.service.workflow.GenerationRequestText.ASSISTANT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.ASSISTANT_TOOL_CALLS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_MESSAGES;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_SYSTEM_PROMPT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_TOOLS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SECTION_TOOL_CHOICE;
import static com.daquv.quvi.service.workflow.GenerationRequestText.SEPARATOR;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_CALL_ARGS;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_CALL_LINE;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT_ID_PREFIX;
import static com.daquv.quvi.service.workflow.GenerationRequestText.TOOL_RESULT_ID_SUFFIX;
import static com.daquv.quvi.service.workflow.GenerationRequestText.USER;

/**
 * {@link GenerationRequestFormatter} 의 역함수.
 * generation의 prompt 필드(사람용 마커 텍스트)를 다시 구조화된 messages로 복원한다.
 *
 * 추가로, 복원된 messages + LLM output(JSON)을 OpenAI 호환 messages JSON 배열로 직렬화하는
 * 유틸리티({@link #toMessagesJson})도 제공한다. multi-turn 구조를
 * 그대로 노출하기 위한 용도.
 */
public final class GenerationRequestParser {

    private static final ObjectMapper M = JsonMappers.DEFAULT;

    private static final Pattern SECTION_HEADER =
            Pattern.compile(Pattern.quote(SEPARATOR) + "\\s+([A-Z_]+)\\s+" + Pattern.quote(SEPARATOR));

    private static final Pattern TOOL_RESULT_ID =
            Pattern.compile(Pattern.quote(TOOL_RESULT) + "\\s*" + Pattern.quote(TOOL_RESULT_ID_PREFIX.strip())
                    + "\\s*([^)]+)" + Pattern.quote(TOOL_RESULT_ID_SUFFIX));

    private GenerationRequestParser() {
    }

    /**
     * 포맷된 prompt 텍스트를 섹션별로 분해해 구조화한다.
     * null/blank 입력은 빈 결과를 반환.
     */
    public static ParsedGenerationInput parse(String formattedPrompt) {
        if (formattedPrompt == null || formattedPrompt.isBlank()) {
            return new ParsedGenerationInput("", List.of(), null, null);
        }

        Map<String, String> sections = splitSections(formattedPrompt);
        String systemPrompt = sections.getOrDefault(SECTION_SYSTEM_PROMPT, "").strip();
        List<ConversationMessage> messages = parseMessages(sections.getOrDefault(SECTION_MESSAGES, ""));
        String toolsRaw = sections.get(SECTION_TOOLS);
        if (toolsRaw != null) toolsRaw = toolsRaw.strip();
        if (toolsRaw != null && toolsRaw.isEmpty()) toolsRaw = null;
        String toolChoice = sections.getOrDefault(SECTION_TOOL_CHOICE, "").strip();
        if (toolChoice.isEmpty()) toolChoice = null;

        return new ParsedGenerationInput(systemPrompt, messages, toolsRaw, toolChoice);
    }

    /**
     * 포맷된 prompt + LLM output 을 합쳐 OpenAI 호환 messages JSON 배열을 pretty-print 한다.
     * <p>
     * llmOutput 은 옛 기록의 JSON 형태({finishReason, content?, toolCalls?})를 가정한다.
     * 파싱 실패 시 그 텍스트를 plain content 로 가진 assistant turn 으로 추가한다.
     */
    public static String toMessagesJson(ParsedGenerationInput input, String llmOutput) {
        List<Map<String, Object>> result = new ArrayList<>();

        if (input.systemPrompt() != null && !input.systemPrompt().isBlank()) {
            Map<String, Object> sys = new LinkedHashMap<>();
            sys.put("role", "system");
            sys.put("content", input.systemPrompt());
            result.add(sys);
        }

        for (ConversationMessage msg : input.messages()) {
            result.add(messageToMap(msg));
        }

        if (llmOutput != null && !llmOutput.isBlank()) {
            Map<String, Object> assistant = parseOutputAsAssistant(llmOutput);
            if (assistant != null) {
                result.add(assistant);
            }
        }

        try {
            return M.writerWithDefaultPrettyPrinter().writeValueAsString(result);
        } catch (Exception e) {
            return "[]";
        }
    }

    /**
     * 편의 메서드: parse + toMessagesJson 한 번에.
     */
    public static String formattedToMessagesJson(String formattedPrompt, String llmOutput) {
        return toMessagesJson(parse(formattedPrompt), llmOutput);
    }

    // ── internal ─────────────────────────────────────────────────────

    private static Map<String, String> splitSections(String text) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher m = SECTION_HEADER.matcher(text);

        String currentName = null;
        int currentStart = -1;
        while (m.find()) {
            if (currentName != null) {
                result.put(currentName, text.substring(currentStart, m.start()));
            }
            currentName = m.group(1);
            currentStart = m.end();
        }
        if (currentName != null) {
            result.put(currentName, text.substring(currentStart));
        }
        return result;
    }

    private static List<ConversationMessage> parseMessages(String section) {
        List<ConversationMessage> result = new ArrayList<>();
        if (section == null || section.isBlank()) return result;

        String[] lines = section.split("\n", -1);

        String currentRole = null;
        String currentToolCallId = null;
        StringBuilder currentContent = new StringBuilder();
        List<ToolCall> currentToolCalls = null;

        for (String line : lines) {
            if (isMessageMarker(line)) {
                flushMessage(result, currentRole, currentContent.toString(),
                        currentToolCallId, currentToolCalls);
                currentContent.setLength(0);
                currentToolCallId = null;
                currentToolCalls = null;

                if (USER.equals(line)) {
                    currentRole = "user";
                } else if (ASSISTANT.equals(line)) {
                    currentRole = "assistant";
                } else if (ASSISTANT_TOOL_CALLS.equals(line)) {
                    currentRole = "assistant_tool_calls";
                    currentToolCalls = new ArrayList<>();
                } else if (line.startsWith(TOOL_RESULT)) {
                    currentRole = "tool";
                    Matcher idMatcher = TOOL_RESULT_ID.matcher(line);
                    if (idMatcher.find()) {
                        currentToolCallId = idMatcher.group(1).strip();
                    }
                }
            } else if ("assistant_tool_calls".equals(currentRole)
                    && line.startsWith(TOOL_CALL_LINE)) {
                ToolCall tc = parseToolCallLine(line);
                if (tc != null) {
                    currentToolCalls.add(tc);
                }
            } else if (currentRole != null) {
                if (currentContent.length() > 0) currentContent.append("\n");
                currentContent.append(line);
            }
            // lines before the first marker are silently dropped
        }
        flushMessage(result, currentRole, currentContent.toString(),
                currentToolCallId, currentToolCalls);
        return result;
    }

    private static boolean isMessageMarker(String line) {
        return USER.equals(line)
                || ASSISTANT.equals(line)
                || ASSISTANT_TOOL_CALLS.equals(line)
                || line.startsWith(TOOL_RESULT);
    }

    private static ToolCall parseToolCallLine(String line) {
        String rest = line.substring(TOOL_CALL_LINE.length());
        int argIdx = rest.indexOf(TOOL_CALL_ARGS);
        String name;
        Map<String, Object> argsMap = null;
        if (argIdx >= 0) {
            name = rest.substring(0, argIdx).strip();
            String argsJson = rest.substring(argIdx + TOOL_CALL_ARGS.length()).strip();
            if (!argsJson.isEmpty()) {
                try {
                    argsMap = M.readValue(argsJson, new TypeReference<Map<String, Object>>() {});
                } catch (Exception e) {
                    argsMap = null;
                }
            }
        } else {
            name = rest.strip();
        }
        if (name.isEmpty()) return null;
        return ToolCall.builder().name(name).arguments(argsMap).build();
    }

    private static void flushMessage(List<ConversationMessage> result, String role, String content,
                                     String toolCallId, List<ToolCall> toolCalls) {
        if (role == null) return;
        String trimmed = content.strip();
        switch (role) {
            case "user" -> result.add(ConversationMessage.user(trimmed));
            case "assistant" -> result.add(ConversationMessage.assistant(trimmed));
            case "assistant_tool_calls" -> {
                List<ToolCall> calls = toolCalls != null ? toolCalls : List.of();
                String c = trimmed.isEmpty() ? null : trimmed;
                result.add(ConversationMessage.assistantWithToolCalls(calls, c));
            }
            case "tool" -> result.add(ConversationMessage.toolResult(toolCallId, trimmed));
            default -> {
                // unknown role — ignore
            }
        }
    }

    private static Map<String, Object> messageToMap(ConversationMessage msg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", msg.getRole());
        if (msg.getContent() != null && !msg.getContent().isEmpty()) {
            map.put("content", msg.getContent());
        }
        if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
            map.put("tool_calls", toolCallListToOpenAi(msg.getToolCalls()));
        }
        if ("tool".equals(msg.getRole()) && msg.getToolCallId() != null) {
            map.put("tool_call_id", msg.getToolCallId());
        }
        return map;
    }

    private static List<Map<String, Object>> toolCallListToOpenAi(List<ToolCall> calls) {
        return calls.stream()
                .map(GenerationRequestParser::toolCallToOpenAi)
                .collect(Collectors.toList());
    }

    private static Map<String, Object> toolCallToOpenAi(ToolCall call) {
        Map<String, Object> tcMap = new LinkedHashMap<>();
        if (call.getId() != null) {
            tcMap.put("id", call.getId());
        }
        tcMap.put("type", "function");
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", call.getName());
        fn.put("arguments", argumentsToJsonString(call.getArguments()));
        tcMap.put("function", fn);
        return tcMap;
    }

    private static String argumentsToJsonString(Map<String, Object> args) {
        try {
            return M.writeValueAsString(args != null ? args : Map.of());
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * llmOutput JSON(옛 기록의 응답 형태)을 assistant turn 으로 변환.
     */
    private static Map<String, Object> parseOutputAsAssistant(String llmOutput) {
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        try {
            Map<String, Object> parsed = M.readValue(llmOutput,
                    new TypeReference<Map<String, Object>>() {});

            Object content = parsed.get("content");
            if (content instanceof String s && !s.isEmpty()) {
                assistant.put("content", s);
            }

            Object thinking = parsed.get("thinking");
            if (thinking instanceof String s && !s.isEmpty()) {
                assistant.put("thinking", s);
            }

            Object toolCalls = parsed.get("toolCalls");
            if (toolCalls instanceof List<?> list && !list.isEmpty()) {
                List<Map<String, Object>> tc = new ArrayList<>();
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> rawMap)) continue;
                    Map<String, Object> tcMap = new LinkedHashMap<>();
                    tcMap.put("type", "function");
                    Map<String, Object> fn = new LinkedHashMap<>();
                    fn.put("name", rawMap.get("name"));
                    Object args = rawMap.get("arguments");
                    fn.put("arguments", args instanceof Map<?, ?> m
                            ? mapToJsonString(m)
                            : (args != null ? args.toString() : "{}"));
                    tcMap.put("function", fn);
                    tc.add(tcMap);
                }
                if (!tc.isEmpty()) {
                    assistant.put("tool_calls", tc);
                }
            }

            // 둘 다 없으면 raw output 을 content 로 fallback
            if (!assistant.containsKey("content") && !assistant.containsKey("tool_calls")) {
                assistant.put("content", llmOutput);
            }
        } catch (Exception e) {
            assistant.put("content", llmOutput);
        }
        return assistant;
    }

    private static String mapToJsonString(Map<?, ?> map) {
        try {
            return M.writeValueAsString(map);
        } catch (Exception e) {
            return "{}";
        }
    }
}
