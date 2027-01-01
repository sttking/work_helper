package com.daquv.quviagent.llm.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class VllmResponseDto {
    
    @JsonProperty("choices")
    private List<Choice> choices;
    
    @JsonProperty("usage")
    private Usage usage;
    
    public boolean isSuccessful() {
        return choices != null && !choices.isEmpty() && 
               choices.get(0) != null && 
               choices.get(0).getMessage() != null;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Choice {
        @JsonProperty("message")
        private Message message;
        
        @JsonProperty("finish_reason")
        private String finishReason;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Message {
        @JsonProperty("role")
        private String role;

        @JsonProperty("content")
        private String content;

        // vLLM PR #27752: canonical field migrated from `reasoning_content` to `reasoning`.
        // Newer servers emit `reasoning`; older ones still emit `reasoning_content`.
        @JsonProperty("reasoning")
        private String reasoning;

        @JsonProperty("reasoning_content")
        private String reasoningContent;

        // OpenRouter: 생각을 서명·암호문까지 담은 구조로도 싣는다. 되돌릴 때 손대지 않고 그대로 보낸다.
        @JsonProperty("reasoning_details")
        private List<Map<String, Object>> reasoningDetails;

        @JsonProperty("tool_calls")
        private List<ToolCallEntry> toolCalls;

        public String getThinking() {
            return (reasoning != null && !reasoning.isEmpty()) ? reasoning : reasoningContent;
        }

        /** {@link #getThinking()} 를 실어 온 field 이름. 생각이 없으면 null. */
        public String getThinkingField() {
            if (reasoning != null && !reasoning.isEmpty()) {
                return "reasoning";
            }
            return (reasoningContent != null && !reasoningContent.isEmpty()) ? "reasoning_content" : null;
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ToolCallEntry {
        @JsonProperty("id")
        private String id;

        @JsonProperty("type")
        private String type;

        @JsonProperty("function")
        private FunctionCall function;

        // 게이트웨이·Vertex openapi endpoint 가 Gemini thought signature 를 싣는 자리
        // ({"google":{"thought_signature":"..."}}). 구조를 해석하지 않고 원본 그대로 보관해
        // 다음 턴 요청에 되돌려준다 — 자세한 배경은 ToolCall#extraContent.
        @JsonProperty("extra_content")
        private Map<String, Object> extraContent;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FunctionCall {
        @JsonProperty("name")
        private String name;

        @JsonProperty("arguments")
        private String arguments;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Usage {
        @JsonProperty("prompt_tokens")
        private int promptTokens;

        @JsonProperty("completion_tokens")
        private int completionTokens;

        @JsonProperty("total_tokens")
        private int totalTokens;

        /**
         * vLLM 은 서버가 {@code --enable-prompt-tokens-details} 로 기동돼야 이 필드를 내려보낸다 — 없으면 null.
         */
        @JsonProperty("prompt_tokens_details")
        private PromptTokensDetails promptTokensDetails;

        /** 생각 토큰 수 — completion_tokens 에 포함된 값이다. 서버가 내려보내지 않으면 null. */
        @JsonProperty("completion_tokens_details")
        private CompletionTokensDetails completionTokensDetails;

        public Integer reasoningTokensOrNull() {
            if (completionTokensDetails == null || completionTokensDetails.getReasoningTokens() <= 0) {
                return null;
            }
            return completionTokensDetails.getReasoningTokens();
        }

        /** 캐시 히트가 없거나 서버가 details 를 안 내려보내면 null — {@code TokenUsage.cachedInputTokens} 가 nullable 인 것과 맞춘다 */
        public Integer cachedTokensOrNull() {
            if (promptTokensDetails == null || promptTokensDetails.getCachedTokens() <= 0) {
                return null;
            }
            return promptTokensDetails.getCachedTokens();
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PromptTokensDetails {
        @JsonProperty("cached_tokens")
        private int cachedTokens;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CompletionTokensDetails {
        @JsonProperty("reasoning_tokens")
        private int reasoningTokens;
    }
}
