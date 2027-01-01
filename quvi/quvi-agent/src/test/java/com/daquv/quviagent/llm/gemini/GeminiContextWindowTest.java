package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import org.junit.jupiter.api.Test;
import com.daquv.quviagent.llm.common.LlmHttpTransport;

/**
 * Purpose: boundary — Gemini 모델 목록·context window 조회 지원 가드 contract. 응답 파싱은 {@code ModelListParser} 가 잠근다.
 */
public class GeminiContextWindowTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    /** 인증 없는 config — 가드만 사용 (delegate 미초기화 경로). */
    private GeminiClient parserClient() {
        return new GeminiClient(LlmConfig.builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent")
                .modelName("gemini-2.0-flash").modelType("gemini").temperature(0.1).maxTokens(1024).build(), TX);
    }

    @Test
    public void shouldReturnEmptyWithoutAuth() {
        // NONE(무인증) 모드는 목록 조회 자체가 불가 — 네트워크 호출 없이 즉시 empty.
        assertThat(parserClient().fetchContextWindow()).isEmpty();
    }

    @Test
    public void structuredCallWithoutAuthFailsThroughTheFutureNotSynchronously() {
        // 무인증은 HTTP delegate 가 없다 — 호출 측이 받는 건 NPE 가 아니라 future 의 번역된 실패여야 한다.
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("hello"))).build();

        CompletableFuture<LlmResponse> future = parserClient().callModelStructured(request, null, null);

        assertThat(future).isCompletedExceptionally();
        assertThatThrownBy(future::join)
                .hasMessageContaining("Gemini HTTP delegate is not initialized.")
                .isNotInstanceOf(NullPointerException.class);
    }

    @Test
    public void shouldSupportFetchUnlessNoAuth() {
        // supportsContextWindowFetch 는 fetchContextWindow 의 모드 가드(NONE → 미지원)와
        // 동일 조건이어야 한다 (UI "auto 동작/수동 입력" 안내가 이 값을 따름).
        // SERVICE_ACCOUNT 는 생성자가 실제 키 파일을 요구해 단위 테스트에서 직접 생성 불가 —
        // API_KEY(true)/NONE(false) 두 분기로 가드 조건을 잠근다.
        GeminiClient apiKeyMode = new GeminiClient(LlmConfig.builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent")
                .modelName("gemini-2.0-flash").modelType("gemini").temperature(0.1).maxTokens(1024).thinkingBudget(0).verbosity("").effortLevel("").apiKey("my-api-key").jsonKeyFile("").build(), TX);

        assertThat(apiKeyMode.supportsContextWindowFetch()).isTrue();
        assertThat(parserClient().supportsContextWindowFetch()).isFalse();
    }
}
