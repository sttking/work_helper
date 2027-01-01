package com.daquv.quviagent.llm.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ClaudeResponseDto {
    
    @JsonProperty("model")
    private String model;
    
    @JsonProperty("id")
    private String id;
    
    @JsonProperty("type")
    private String type;
    
    @JsonProperty("role")
    private String role;
    
    @JsonProperty("content")
    private List<Content> content;
    
    @JsonProperty("stop_reason")
    private String stopReason;
    
    @JsonProperty("stop_sequence")
    private String stopSequence;
    
    @JsonProperty("usage")
    private Usage usage;
    
    @JsonProperty("error")
    private Error error;
    
    @JsonProperty("request_id")
    private String requestId;
    
    public boolean isSuccessful() {
        return error == null && content != null && !content.isEmpty();
    }
    
    public boolean hasError() {
        return error != null;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Content {
        @JsonProperty("type")
        private String type;

        @JsonProperty("text")
        private String text;

        /** thinking 타입일 때의 사고 내용 */
        @JsonProperty("thinking")
        private String thinking;

        /** thinking 타입일 때의 서명 — 다음 요청에 사고 블록과 함께 되돌려야 한다 */
        @JsonProperty("signature")
        private String signature;

        /** redacted_thinking 타입일 때의 암호문 — 다음 요청에 받은 그대로 되돌려야 한다 */
        @JsonProperty("data")
        private String data;

        /** tool_use 타입일 때의 필드들 */
        @JsonProperty("id")
        private String id;

        @JsonProperty("name")
        private String name;

        @JsonProperty("input")
        private Map<String, Object> input;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Usage {
        @JsonProperty("input_tokens")
        private int inputTokens;
        
        @JsonProperty("cache_creation_input_tokens")
        private int cacheCreationInputTokens;
        
        @JsonProperty("cache_read_input_tokens")
        private int cacheReadInputTokens;
        
        @JsonProperty("cache_creation")
        private CacheCreation cacheCreation;
        
        @JsonProperty("output_tokens")
        private int outputTokens;
        
        @JsonProperty("service_tier")
        private String serviceTier;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CacheCreation {
        @JsonProperty("ephemeral_5m_input_tokens")
        private int ephemeral5mInputTokens;
        
        @JsonProperty("ephemeral_1h_input_tokens")
        private int ephemeral1hInputTokens;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Error {
        @JsonProperty("type")
        private String type;
        
        @JsonProperty("error")
        private ErrorDetail error;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ErrorDetail {
        @JsonProperty("type")
        private String type;
        
        @JsonProperty("message")
        private String message;
    }
}
