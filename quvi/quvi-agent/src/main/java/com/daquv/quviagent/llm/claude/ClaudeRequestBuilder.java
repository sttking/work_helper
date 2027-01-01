package com.daquv.quviagent.llm.claude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.llm.common.ImagesUnsupportedException;
import com.daquv.quviagent.llm.common.ToolChoiceMappers;

@Slf4j
class ClaudeRequestBuilder {

    // max_tokens 는 Claude 요청의 필수 필드라 비운 모델도 채워 보낸다
    private static int claudeMaxTokens(LlmConfig llmConfig, LlmRequest request) {
        Integer maxTokens = request.effectiveMaxTokens(llmConfig);
        return maxTokens != null ? maxTokens : LlmSettings.CLAUDE_REQUIRED_MAX_TOKENS;
    }

    Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request) {
        return buildStructuredRequest(llmConfig, request, false);
    }

    Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request, boolean stream) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", llmConfig.getModelName());
        int maxTokens = claudeMaxTokens(llmConfig, request);
        requestBody.put("max_tokens", maxTokens);
        if (stream) {
            requestBody.put("stream", true);
        }

        EffortLevel claudeEffort = EffortLevel.fromString(llmConfig.getEffortLevel());
        ThinkingMode thinking = applyThinking(requestBody, llmConfig, request, claudeEffort);

        // temperature — thinking 이 켜졌거나 adaptive-only 세대면 싣지 않는다(둘 다 400). 그 세대는 sampling 칸을 받지 않는다.
        if (!thinking.enabled() && !ClaudeModels.adaptiveOnly(llmConfig.getModelName())) {
            requestBody.put("temperature", llmConfig.getTemperature());
        }

        // Anthropic 은 요청해야만 캐시한다. system 끝의 breakpoint 는 앞에 오는 tools 와 함께 고정 앞머리를 캐시한다 —
        // 대화가 어떻게 바뀌어도 그 둘은 읽힌다. 512~4096 토큰(모델마다)보다 짧으면 표시가 있어도 캐시하지 않을 뿐 오류는 없다.
        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            Map<String, Object> systemBlock = new LinkedHashMap<>();
            systemBlock.put("type", "text");
            systemBlock.put("text", request.getSystemPrompt());
            systemBlock.put("cache_control", ephemeral());
            requestBody.put("system", List.of(systemBlock));
        }

        List<Map<String, Object>> messages = toClaudeMessages(request.getMessages());
        requestBody.put("messages", messages);

        // 대화 breakpoint 는 다음 요청이 보낸 그대로 품는 끝에만 단다 — 다시 읽히지 않는 꼬리에는 쓰기 할증(1.25×)만 붙는다.
        // 자동 breakpoint 는 대화 끝을 따라간다. 앞 turn 교환까지만 품을 때는 그 마지막 assistant 메시지에 단다: 다음 turn 의
        // 자동 breakpoint 가 거슬러 찾는 자리라, 이번 교환을 다시 지어 이어도 그 앞까지는 읽힌다.
        switch (request.effectiveCarriedPrefix()) {
            case WHOLE -> requestBody.put("cache_control", ephemeral());
            case EARLIER_TURNS -> markLastAssistant(messages);
            case NONE -> { }
        }

        if (request.hasTools()) {
            requestBody.put("tools", toClaudeTools(request.getTools()));

            Map<String, Object> toolChoice = toClaudeToolChoice(llmConfig, request, thinking.enabled());
            if (toolChoice != null) {
                requestBody.put("tool_choice", toolChoice);
            }
        }

        Map<String, Object> outputConfig = buildOutputConfig(request, thinking.adaptive() ? claudeEffort : null);
        if (outputConfig != null) {
            requestBody.put("output_config", outputConfig);
        }

        return requestBody;
    }

    /** {@code adaptive} 이면 {@code enabled} 도 참이다. */
    private record ThinkingMode(boolean enabled, boolean adaptive) {
    }

    // adaptive-only 세대(Opus 4.7+, Sonnet 5+, Fable·Mythos): manual `enabled` 는 400 이라 budget 도 adaptive 로 켠다
    // Opus 4.6 / Sonnet 4.6: manual still works but deprecated; we keep manual for backwards compat
    // Older models (Sonnet 4.5, Opus 4.5, etc.): manual only
    private static ThinkingMode applyThinking(Map<String, Object> requestBody, LlmConfig llmConfig,
                                              LlmRequest request, EffortLevel claudeEffort) {
        boolean wantsThinking = llmConfig.getThinkingBudget() > 0 || claudeEffort != null;
        if (ClaudeModels.adaptiveOnly(llmConfig.getModelName()) && wantsThinking) {
            Map<String, Object> thinking = new HashMap<>();
            thinking.put("type", "adaptive");
            // Opus 4.7 defaults display to "omitted"; opt back into summarized so thinking text comes through
            thinking.put("display", "summarized");
            requestBody.put("thinking", thinking);
            // 요청마다 도는 자리라 정해진 설정을 INFO 로 남기면 한 turn 의 회차 수만큼 같은 줄이 쌓인다 — DEBUG.
            log.debug("Claude adaptive thinking enabled (model={}, effort={})",
                    llmConfig.getModelName(), claudeEffort);
            return new ThinkingMode(true, true);
        }
        if (llmConfig.getThinkingBudget() > 0) {
            if (claudeMaxTokens(llmConfig, request) <= llmConfig.getThinkingBudget()) {
                throw new IllegalArgumentException(
                        "Claude API requires max_tokens(" + claudeMaxTokens(llmConfig, request)
                        + ") > thinking.budget_tokens(" + llmConfig.getThinkingBudget()
                        + "). Increase max_tokens or decrease thinking_budget.");
            }
            Map<String, Object> thinking = new HashMap<>();
            thinking.put("type", "enabled");
            thinking.put("budget_tokens", llmConfig.getThinkingBudget());
            requestBody.put("thinking", thinking);
            log.debug("Claude thinking enabled, budget_tokens: {}", llmConfig.getThinkingBudget());
            return new ThinkingMode(true, false);
        }
        return new ThinkingMode(false, false);
    }

    private List<Map<String, Object>> toClaudeMessages(List<LlmMessage> source) {
        List<Map<String, Object>> messages = new ArrayList<>();
        // 사고 블록은 지금 도는 도구 루프(마지막 user 메시지 뒤)의 assistant 에만 되돌린다. 앞선 turn 의 것은 API 가 요구하지 않고,
        // 다음 turn 의 프롬프트로 다시 실리는 과정에서 글이 가려져 서명과 어긋나면 400 이다.
        int loopStart = lastUserIndex(source) + 1;
        for (int i = 0; i < source.size(); i++) {
            LlmMessage msg = source.get(i);
            Map<String, Object> msgMap = new HashMap<>();

            if ("tool".equals(msg.getRole())) {
                msgMap.put("role", "user");
                List<Map<String, Object>> contentBlocks = new ArrayList<>();
                Map<String, Object> toolResultBlock = new HashMap<>();
                toolResultBlock.put("type", "tool_result");
                toolResultBlock.put("tool_use_id", msg.getToolCallId());
                toolResultBlock.put("content", msg.getContent());
                contentBlocks.add(toolResultBlock);
                msgMap.put("content", contentBlocks);
            } else if ("assistant".equals(msg.getRole()) && msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                msgMap.put("role", "assistant");
                msgMap.put("content", toAssistantToolTurnBlocks(msg, i >= loopStart));
            } else if ("system".equals(msg.getRole())) {
                continue;
            } else if (msg.hasMultimodalParts()) {
                msgMap.put("role", msg.getRole());
                msgMap.put("content", toClaudeContentBlocks(msg.getParts()));
            } else {
                msgMap.put("role", msg.getRole());
                msgMap.put("content", msg.getContent());
            }

            messages.add(msgMap);
        }
        return messages;
    }

    private static List<Map<String, Object>> toAssistantToolTurnBlocks(LlmMessage msg, boolean inCurrentLoop) {
        List<Map<String, Object>> contentBlocks = new ArrayList<>();
        if (inCurrentLoop && msg.getThinkingSignature() != null && !msg.getThinkingSignature().isBlank()) {
            Map<String, Object> thinkingBlock = new LinkedHashMap<>();
            thinkingBlock.put("type", "thinking");
            thinkingBlock.put("thinking", msg.getThinking() != null ? msg.getThinking() : "");
            thinkingBlock.put("signature", msg.getThinkingSignature());
            contentBlocks.add(thinkingBlock);
        }
        // provider 가 가린 사고는 글도 서명도 없는 redacted_thinking 암호문으로만 온다 — 그것만 온 응답에서 빼면
        // 사고 블록 없는 turn 이 나가 400 이다
        if (inCurrentLoop && msg.getRedactedThinking() != null) {
            for (String data : msg.getRedactedThinking()) {
                Map<String, Object> redactedBlock = new LinkedHashMap<>();
                redactedBlock.put("type", "redacted_thinking");
                redactedBlock.put("data", data);
                contentBlocks.add(redactedBlock);
            }
        }
        if (msg.getContent() != null && !msg.getContent().isBlank()) {
            Map<String, Object> textBlock = new HashMap<>();
            textBlock.put("type", "text");
            textBlock.put("text", msg.getContent());
            contentBlocks.add(textBlock);
        }
        for (ToolCall tc : msg.getToolCalls()) {
            Map<String, Object> toolUseBlock = new HashMap<>();
            toolUseBlock.put("type", "tool_use");
            toolUseBlock.put("id", tc.getId());
            toolUseBlock.put("name", tc.getName());
            toolUseBlock.put("input", tc.getArguments());
            contentBlocks.add(toolUseBlock);
        }
        return contentBlocks;
    }

    private static List<Map<String, Object>> toClaudeTools(List<ToolDefinition> toolDefs) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (ToolDefinition toolDef : toolDefs) {
            Map<String, Object> toolMap = new HashMap<>();
            toolMap.put("name", toolDef.getName());
            toolMap.put("description", toolDef.getDescription());
            toolMap.put("input_schema", toolDef.getParameters());
            tools.add(toolMap);
        }
        return tools;
    }

    /** null 이면 tool_choice 를 싣지 않는다. */
    private static Map<String, Object> toClaudeToolChoice(LlmConfig llmConfig, LlmRequest request,
                                                          boolean thinkingEnabled) {
        Map<String, Object> toolChoice = ToolChoiceMappers.toClaude(request.getToolChoice());
        boolean hasParallelToggle = request.getParallelToolCalls() != null;
        if (toolChoice == null && hasParallelToggle) {
            // parallelToolCalls 단독 설정 — tool_choice 기본값 auto 로 wrap
            toolChoice = new HashMap<>();
            toolChoice.put("type", "auto");
        }
        if (toolChoice == null) {
            return null;
        }
        // 생각하며 도는 호출은 도구를 강제하지 못한다(`any`·`tool` 은 400) — auto 로 싣고 고르는 일은 prompt 에 맡긴다.
        // 첫 호출만 강제하던 노드도 그 세대에서는 매 호출 auto 라, turn 안에서 tool_choice 가 바뀌지 않아 대화 캐시도 산다.
        boolean thinkingOn = thinkingEnabled || ClaudeModels.thinksByDefault(llmConfig.getModelName());
        if (thinkingOn && isForced(toolChoice)) {
            log.debug("Claude tool_choice {} → auto (thinking on, model={})", toolChoice.get("type"),
                    llmConfig.getModelName());
            toolChoice.put("type", "auto");
            toolChoice.remove("name");
        }
        if (hasParallelToggle && !request.getParallelToolCalls()) {
            // Claude 는 disable_parallel_tool_use (반대 의미). true 일 땐 기본 동작이라 명시 X.
            toolChoice.put("disable_parallel_tool_use", true);
        }
        return toolChoice;
    }

    // adaptive effort 와 structured-output format 은 같은 top-level 칸 output_config 아래에 함께 싣는다.
    // adaptiveEffort 는 adaptive thinking 일 때만 넘긴다. 실을 것이 없으면 null.
    private static Map<String, Object> buildOutputConfig(LlmRequest request, EffortLevel adaptiveEffort) {
        Map<String, Object> outputConfig = null;
        if (adaptiveEffort != null) {
            String effortValue = adaptiveEffort.toClaudeEffort();
            if (effortValue != null) {
                outputConfig = new HashMap<>();
                outputConfig.put("effort", effortValue);
            }
        }
        if (request.hasResponseFormat()) {
            if (outputConfig == null) {
                outputConfig = new HashMap<>();
            }
            Map<String, Object> format = new HashMap<>();
            format.put("type", "json_schema");
            format.put("schema", request.getResponseFormat().getSchema());
            outputConfig.put("format", format);
        }
        return outputConfig;
    }

    // 글이 빈 블록에는 표시를 달 수 없다(400) — 그런 메시지면 달지 않는다.
    @SuppressWarnings("unchecked")
    private static void markLastAssistant(List<Map<String, Object>> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            Map<String, Object> msg = messages.get(i);
            if (!"assistant".equals(msg.get("role"))) {
                continue;
            }
            Object content = msg.get("content");
            if (content instanceof String text && !text.isBlank()) {
                Map<String, Object> textBlock = new LinkedHashMap<>();
                textBlock.put("type", "text");
                textBlock.put("text", text);
                textBlock.put("cache_control", ephemeral());
                msg.put("content", List.of(textBlock));
            } else if (content instanceof List<?> blocks && !blocks.isEmpty()) {
                ((Map<String, Object>) blocks.get(blocks.size() - 1)).put("cache_control", ephemeral());
            }
            return;
        }
    }

    private static int lastUserIndex(List<LlmMessage> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).getRole())) {
                return i;
            }
        }
        return -1;
    }

    // 5 분 TTL — 같은 앞머리를 5 분 안에 다시 읽으면 계속 산다. 1 시간 TTL 은 쓰기가 2× 라 turn 사이가 길 때만 남는다.
    private static Map<String, Object> ephemeral() {
        Map<String, Object> cacheControl = new LinkedHashMap<>();
        cacheControl.put("type", "ephemeral");
        return cacheControl;
    }

    private static boolean isForced(Map<String, Object> toolChoice) {
        Object type = toolChoice.get("type");
        return "any".equals(type) || "tool".equals(type);
    }

    private List<Map<String, Object>> toClaudeContentBlocks(List<LlmContent> parts) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (LlmContent part : parts) {
            if (part instanceof TextPart tp) {
                Map<String, Object> textBlock = new HashMap<>();
                textBlock.put("type", "text");
                textBlock.put("text", tp.getText());
                blocks.add(textBlock);
            } else if (part instanceof ImagePart ip) {
                Map<String, Object> imageBlock = new HashMap<>();
                imageBlock.put("type", "image");
                Map<String, Object> source = new HashMap<>();
                source.put("type", "base64");
                source.put("media_type", ip.getMediaType());
                source.put("data", ip.toBase64());
                imageBlock.put("source", source);
                blocks.add(imageBlock);
            } else {
                throw new ImagesUnsupportedException("claude",
                        "unknown content part type: " + part.getClass().getName());
            }
        }
        return blocks;
    }
}
