package com.daquv.quviagent.llm.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Provider-agnostic 토큰 사용량 DTO.
 * JSON 직렬화하여 quvi_generation.token_usage VARCHAR(4000)에 저장.
 *
 * <p>{@code inputTokens} 는 <b>캐시 히트분을 포함한 총 입력</b>이고 {@code cachedInputTokens} 는 그 부분집합이다.
 * provider wire 는 여기서 갈리므로 파서가 이 의미로 맞춰 넣어야 한다 — Gemini {@code promptTokenCount},
 * OpenAI 계열 {@code prompt_tokens}·{@code input_tokens} 는 이미 캐시를 포함하지만, Claude {@code input_tokens} 는 캐시를 <b>뺀</b>
 * 잔여라서 {@code cache_read + cache_creation} 을 더해야 같은 뜻이 된다.</p>
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TokenUsage {

    private int inputTokens;
    private int outputTokens;
    private int totalTokens;

    /** Claude cache_read_input_tokens, Gemini cachedContentTokenCount, OpenAI 계열 cached_tokens */
    private Integer cachedInputTokens;

    /**
     * Claude cache_creation_input_tokens, OpenAI Responses cache_write_tokens. 캐시 <b>쓰기</b>라 할인이 아니라
     * 할증(Claude 5분 TTL 1.25배, 1시간 2배)이므로 {@link #cachedInputTokens} 와 합산하지 않는다. 쓰기를 보고하지 않는 provider 는 null.
     */
    private Integer cacheWriteTokens;

    /** GPT reasoning_tokens */
    private Integer reasoningTokens;

    /** Gemini thoughts_token_count */
    private Integer thinkingTokens;

    /** 프로바이더 식별 ("claude", "gpt", "vllm", "gemini", "openrouter") */
    private String provider;

    /**
     * JSON 문자열로 직렬화. null 필드는 제외.
     */
    public String toJson(ObjectMapper objectMapper) {
        try {
            return objectMapper.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * 로그 한 줄용 요약. 캐시 히트율은 {@code cachedInputTokens / inputTokens} 로, 둘 다 같은 "총 입력" 기준이다.
     */
    public String toLogString() {
        StringBuilder sb = new StringBuilder();
        sb.append("in=").append(inputTokens);
        if (cachedInputTokens != null && cachedInputTokens > 0) {
            double hitRate = inputTokens > 0 ? (100.0 * cachedInputTokens / inputTokens) : 0.0;
            sb.append(String.format("(cached %d, %.1f%%)", cachedInputTokens, hitRate));
        }
        if (cacheWriteTokens != null && cacheWriteTokens > 0) {
            sb.append("(cacheWrite ").append(cacheWriteTokens).append(')');
        }
        sb.append(", out=").append(outputTokens);
        if (thinkingTokens != null && thinkingTokens > 0) {
            sb.append(", thinking=").append(thinkingTokens);
        }
        if (reasoningTokens != null && reasoningTokens > 0) {
            sb.append(", reasoning=").append(reasoningTokens);
        }
        sb.append(", total=").append(totalTokens);
        return sb.toString();
    }
}
