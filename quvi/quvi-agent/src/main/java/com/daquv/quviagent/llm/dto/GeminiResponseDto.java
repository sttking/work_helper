package com.daquv.quviagent.llm.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class GeminiResponseDto {
    
    @JsonProperty("candidates")
    private List<Candidate> candidates;
    
    @JsonProperty("usageMetadata")
    private UsageMetadata usageMetadata;
    
    @JsonProperty("modelVersion")
    private String modelVersion;
    
    @JsonProperty("responseId")
    private String responseId;
    
    @JsonProperty("error")
    private Error error;
    
    public boolean isSuccessful() {
        return error == null && candidates != null && !candidates.isEmpty() && 
               candidates.get(0) != null && 
               candidates.get(0).getContent() != null;
    }
    
    public boolean hasError() {
        return error != null;
    }
    
    public String getAnswerText() {
        if (isSuccessful()) {
            return candidates.get(0).getContent().getAnswerText();
        }
        return null;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Candidate {
        @JsonProperty("content")
        private Content content;
        
        @JsonProperty("finishReason")
        private String finishReason;
        
        @JsonProperty("index")
        private int index;
        
        @JsonProperty("safetyRatings")
        private List<Object> safetyRatings;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Content {
        @JsonProperty("parts")
        private List<Part> parts;
        
        @JsonProperty("role")
        private String role;
        
        /** thought 가 아닌 text part 전부를 이은 것 — 답이 여러 part 로 나뉘어 온다. 없으면 null. */
        public String getAnswerText() {
            if (parts == null) {
                return null;
            }
            StringBuilder text = null;
            for (Part p : parts) {
                if (p.getText() != null && !Boolean.TRUE.equals(p.getThought())) {
                    text = text == null ? new StringBuilder() : text;
                    text.append(p.getText());
                }
            }
            return text != null ? text.toString() : null;
        }
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Part {
        @JsonProperty("text")
        private String text;

        @JsonProperty("thought")
        private Boolean thought;

        @JsonProperty("thoughtSignature")
        private String thoughtSignature;

        @JsonProperty("inlineData")
        private Object inlineData;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class UsageMetadata {
        @JsonProperty("promptTokenCount")
        private int promptTokenCount;
        
        @JsonProperty("candidatesTokenCount")
        private int candidatesTokenCount;
        
        @JsonProperty("totalTokenCount")
        private int totalTokenCount;
        
        @JsonProperty("promptTokensDetails")
        private List<PromptTokensDetail> promptTokensDetails;

        /** implicit 캐싱 히트분. promptTokenCount 의 부분집합이다 */
        @JsonProperty("cachedContentTokenCount")
        private int cachedContentTokenCount;

        @JsonProperty("thoughtsTokenCount")
        private int thoughtsTokenCount;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PromptTokensDetail {
        @JsonProperty("modality")
        private String modality;
        
        @JsonProperty("tokenCount")
        private int tokenCount;
    }
    
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Error {
        @JsonProperty("code")
        private int code;
        
        @JsonProperty("message")
        private String message;
        
        @JsonProperty("status")
        private String status;
    }
}
