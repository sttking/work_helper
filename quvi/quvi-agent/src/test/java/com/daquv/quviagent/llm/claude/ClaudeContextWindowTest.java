package com.daquv.quviagent.llm.claude;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.llm.config.LlmConfig;
import org.junit.jupiter.api.Test;
import com.daquv.quviagent.llm.common.LlmHttpTransport;

/**
 * Purpose: boundary — Claude Models API context-window 추출 contract
 * Claude Models API({@code GET /v1/models/{id}}) 응답에서 {@code max_input_tokens} 추출 파싱과
 * 모델 메타데이터 URL 도출(/v1 base 추출/기본 host fallback), 인증 가드 검증.
 */
public class ClaudeContextWindowTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    /** 무인증 config — 파싱/URL 도출 메서드만 사용 (네트워크 미진입 경로). */
    private ClaudeClient parserClient() {
        return new ClaudeClient(LlmConfig.builder()
                .url("https://api.anthropic.com/v1/messages")
                .modelName("claude-opus-4-6").modelType("claude").temperature(0.1).maxTokens(1024).build(), TX);
    }

    @Test
    public void shouldDeriveModelInfoUrlFromMessagesUrl() {
        String url = ClaudeClient.deriveModelInfoUrl(
                "https://api.anthropic.com/v1/messages", "claude-opus-4-6");
        assertThat(url).isEqualTo("https://api.anthropic.com/v1/models/claude-opus-4-6");
    }

    @Test
    public void shouldFallBackToDefaultHostWhenBaseUnderivable() {
        String url = ClaudeClient.deriveModelInfoUrl("https://proxy.example.com/llm", "claude-opus-4-6");
        assertThat(url).isEqualTo("https://api.anthropic.com/v1/models/claude-opus-4-6");
    }

    @Test
    public void shouldParseMaxInputTokens() {
        String body = "{\"id\":\"claude-opus-4-6\",\"type\":\"model\","
                + "\"max_input_tokens\":200000,\"max_tokens\":32000}";
        assertThat(parserClient().parseMaxInputTokens(body)).contains(200000);
    }

    @Test
    public void shouldReturnEmptyWhenMaxInputTokensMissing() {
        assertThat(parserClient().parseMaxInputTokens("{\"id\":\"claude-opus-4-6\"}")).isEmpty();
    }

    @Test
    public void shouldReturnEmptyWhenMaxInputTokensZero() {
        // 문서 예시처럼 0 이 오면(placeholder/미채움) 신뢰하지 않고 empty → 호출 측 fallback.
        assertThat(parserClient().parseMaxInputTokens("{\"id\":\"x\",\"max_input_tokens\":0}")).isEmpty();
    }

    @Test
    public void shouldReturnEmptyWithoutApiKey() {
        // 무인증(NONE) — Models API 호출 불가, 네트워크 진입 없이 즉시 empty.
        assertThat(parserClient().fetchContextWindow()).isEmpty();
    }

    @Test
    public void shouldSupportFetchOnlyWithApiKey() {
        // supportsContextWindowFetch 는 fetchContextWindow 의 가드(apiKey 유무)와 동일 조건이어야
        // 한다 (UI "auto 동작/수동 입력" 안내가 이 값을 따름).
        ClaudeClient apiKeyMode = new ClaudeClient(LlmConfig.builder()
                .url("https://api.anthropic.com/v1/messages")
                .modelName("claude-opus-4-6").modelType("claude").temperature(0.1).maxTokens(1024).thinkingBudget(0).verbosity("").effortLevel("").apiKey("my-api-key").jsonKeyFile("").build(), TX);

        assertThat(apiKeyMode.supportsContextWindowFetch()).isTrue();
        assertThat(parserClient().supportsContextWindowFetch()).isFalse();
    }
}
