package com.daquv.quviagent.llm.vllm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.common.LlmEmptyResponseException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
public class VllmResponseParser {

    /**
     * 모델이 native tool_call 토큰을 뱉었지만 vLLM 서버가 {@code tool_calls} 필드로 파싱하지 못해
     * 그대로 {@code content} 에 흘려보낸 패턴을 식별. 거의 항상 vLLM 서버 기동 시
     * {@code --enable-auto-tool-choice} 또는 {@code --tool-call-parser <name>} 누락이 원인.
     * 다양한 모델 family 의 tool call delimiter 를 한 번에 잡는다.
     */
    private static final Pattern TOOL_CALL_MARKUP_PATTERN = Pattern.compile(
            "<tool_call>|<\\|tool_call\\|>|\\[TOOL_CALLS\\]|<function_call>|<function=",
            Pattern.CASE_INSENSITIVE);

    private final ObjectMapper objectMapper;
    private final String provider;
    private final String displayName;

    public VllmResponseParser(ObjectMapper objectMapper) {
        this(objectMapper, "vllm", "vLLM");
    }

    /**
     * 같은 Chat Completions 응답을 받는 다른 provider(openrouter)가 쓴다.
     *
     * @param provider    토큰 사용량에 실리는 provider 이름. {@code vllm} 이 아니면 tool_call 마크업 경고를 남기지 않는다
     *                    — 그 경고는 vLLM 서버 기동 옵션을 짚는다
     * @param displayName 실패 문구에 쓰는 이름
     */
    public VllmResponseParser(ObjectMapper objectMapper, String provider, String displayName) {
        this.objectMapper = objectMapper;
        this.provider = provider;
        this.displayName = displayName;
    }

    public LlmResponse parseStructured(VllmResponseDto responseDto, String rawBody) {
        if (responseDto == null || !responseDto.isSuccessful()) {
            throw new LlmEmptyResponseException("API response is empty or invalid", displayName);
        }

        if (responseDto.getChoices() == null || responseDto.getChoices().isEmpty()) {
            throw new LlmEmptyResponseException(displayName + " response has no choices", displayName);
        }

        VllmResponseDto.Choice choice = responseDto.getChoices().get(0);
        VllmResponseDto.Message message = choice.getMessage();

        // reasoning extraction (prefer canonical `reasoning`, fall back to legacy `reasoning_content`)
        String thinkingContent = message.getThinking();

        // tool_calls
        if (message.getToolCalls() != null && !message.getToolCalls().isEmpty()) {
            List<ToolCall> toolCalls = new ArrayList<>();
            for (VllmResponseDto.ToolCallEntry entry : message.getToolCalls()) {
                VllmResponseDto.FunctionCall function = entry.getFunction();
                if (function == null) {
                    // 스트리밍 경로(OpenAiStreamAccumulator)도 이름·인자가 없는 조각은 버린다
                    log.warn("{} tool call without function skipped: id={}", displayName, entry.getId());
                    continue;
                }
                String arguments = function.getArguments();
                Map<String, Object> args;
                try {
                    // 인자 없는 tool 을 "" 나 null 로 내려보내는 서버가 있다
                    args = arguments == null || arguments.isBlank()
                            ? new HashMap<>()
                            : objectMapper.readValue(arguments, new TypeReference<Map<String, Object>>() {});
                } catch (Exception e) {
                    // 예외 메시지는 파서가 인자(SQL 문 포함) 조각을 되풀이할 수 있어 클래스 이름과 길이만 남긴다.
                    log.warn("Failed to parse tool call arguments: {} (length={})",
                            e.getClass().getSimpleName(), bodyLength(arguments));
                    args = ToolCall.unparsedArguments(arguments);
                }
                toolCalls.add(ToolCall.builder()
                        .id(entry.getId())
                        .name(function.getName())
                        .arguments(args)
                        .extraContent(entry.getExtraContent())
                        .build());
            }
            LlmResponse result = LlmResponse.ofToolCalls(toolCalls, message.getContent(), thinkingContent, rawBody);
            result.setReasoningField(message.getThinkingField());
            result.setReasoningDetails(message.getReasoningDetails());
            setUsage(result, responseDto);
            return result;
        }

        // text response
        String content = message.getContent() != null ? message.getContent().trim() : "";
        if ("vllm".equals(provider) && !content.isEmpty() && TOOL_CALL_MARKUP_PATTERN.matcher(content).find()) {
            // 미리보기를 찍지 않는다 — 그 content 는 LLM 응답 본문이고, 로그에는 Masking 도 at-rest 암호화도
            // 걸리지 않는다. 진단에 필요한 것은 "마크업이 있었다" 와 대략의 크기다.
            log.warn("vLLM 응답 content 에 tool_call 마크업 감지 — 서버에 --enable-auto-tool-choice / --tool-call-parser <parser> 가 설정되지 않았을 가능성. "
                    + "content 길이: {}", content.length());
        }
        FinishReason finishReason = FinishReason.fromOpenAi(choice.getFinishReason());
        LlmResponse result = LlmResponse.ofText(content, thinkingContent, rawBody, finishReason);
        result.setReasoningField(message.getThinkingField());
        result.setReasoningDetails(message.getReasoningDetails());
        setUsage(result, responseDto);
        return result;
    }

    private void setUsage(LlmResponse result, VllmResponseDto responseDto) {
        if (responseDto.getUsage() != null) {
            VllmResponseDto.Usage u = responseDto.getUsage();
            result.setUsage(TokenUsage.builder()
                    .inputTokens(u.getPromptTokens())
                    .outputTokens(u.getCompletionTokens())
                    .totalTokens(u.getTotalTokens())
                    .cachedInputTokens(u.cachedTokensOrNull())
                    .reasoningTokens(u.reasoningTokensOrNull())
                    .provider(provider)
                    .build());
        }
    }
}
