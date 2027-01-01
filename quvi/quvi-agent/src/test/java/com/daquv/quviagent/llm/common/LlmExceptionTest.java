package com.daquv.quviagent.llm.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — LlmException 타입 계층·필드·cause chain 판정 동작
 * LLM 예외 계층 구조 검증 테스트.
 */
public class LlmExceptionTest {

    // ==================== 1. 타입 계층 검증 ====================

    @Test
    public void testLlmExceptionIsRuntimeException() {
        LlmException ex = new LlmHttpException("test", "provider", 500, "body");
        assertThat(ex).isInstanceOf(RuntimeException.class);
    }

    @Test
    public void testContextOverflowExtendsLlmException() {
        ContextOverflowException ex = new ContextOverflowException("overflow");
        assertThat(ex).isInstanceOf(LlmException.class);
    }

    @Test
    public void testContextOverflowExtendsRuntimeException() {
        // 하위 호환성: 기존 catch(RuntimeException) 코드 정상 동작
        ContextOverflowException ex = new ContextOverflowException("overflow");
        assertThat(ex).isInstanceOf(RuntimeException.class);
    }

    @Test
    public void testLlmAuthenticationExtendsLlmHttpException() {
        LlmAuthenticationException ex = new LlmAuthenticationException("auth fail", "Claude", 401, "body");
        assertThat(ex).isInstanceOf(LlmHttpException.class);
        assertThat(ex).isInstanceOf(LlmException.class);
        assertThat(ex).isInstanceOf(RuntimeException.class);
    }

    @Test
    public void testLlmRateLimitExtendsLlmHttpException() {
        LlmRateLimitException ex = new LlmRateLimitException("rate limit", "GPT", 429, "body", 30L);
        assertThat(ex).isInstanceOf(LlmHttpException.class);
        assertThat(ex).isInstanceOf(LlmException.class);
    }

    // ==================== 2. 필드 검증 ====================

    @Test
    public void testLlmHttpExceptionFields() {
        LlmHttpException ex = new LlmHttpException("error", "GPT", 503, "Service Unavailable");
        assertThat(ex.getStatusCode()).isEqualTo(503);
        assertThat(ex.getResponseBody()).isEqualTo("Service Unavailable");
        assertThat(ex.getProvider()).isEqualTo("GPT");
    }

    @Test
    public void testRateLimitRetryAfterSeconds() {
        LlmRateLimitException ex = new LlmRateLimitException("rate limit", "GPT", 429, "body", 60L);
        assertThat(ex.getRetryAfterSeconds()).isEqualTo(60L);
    }

    @Test
    public void testRateLimitRetryAfterSecondsNullable() {
        LlmRateLimitException ex = new LlmRateLimitException("rate limit", "GPT", 429, "body", null);
        assertThat(ex.getRetryAfterSeconds()).isNull();
    }

    @Test
    public void testContextOverflowDefaultProvider() {
        ContextOverflowException ex = new ContextOverflowException("overflow");
        assertThat(ex.getProvider()).isEqualTo("unknown");
    }

    @Test
    public void testContextOverflowWithProvider() {
        ContextOverflowException ex = new ContextOverflowException("overflow", "VLLM");
        assertThat(ex.getProvider()).isEqualTo("VLLM");
    }

    // ==================== 3. isCausedBy / isCausedByLlmException 검증 ====================

    @Test
    public void testContextOverflowIsCausedBy() {
        // 하위 호환성: 기존 isCausedBy() 메서드 정상 동작
        RuntimeException wrapper = new RuntimeException("wrapper",
                new ContextOverflowException("overflow"));
        assertThat(ContextOverflowException.isCausedBy(wrapper)).isTrue();
    }

    @Test
    public void testContextOverflowIsCausedByNegative() {
        RuntimeException wrapper = new RuntimeException("wrapper",
                new RuntimeException("not overflow"));
        assertThat(ContextOverflowException.isCausedBy(wrapper)).isFalse();
    }

    @Test
    public void testIsCausedByLlmExceptionInCauseChain() {
        RuntimeException wrapper = new RuntimeException("wrapper",
                new LlmAuthenticationException("auth", "Claude", 401, "body"));
        assertThat(LlmException.isCausedByLlmException(wrapper)).isTrue();
    }

    @Test
    public void testIsCausedByLlmExceptionDirect() {
        LlmTimeoutException ex = new LlmTimeoutException("timeout", "HTTP");
        assertThat(LlmException.isCausedByLlmException(ex)).isTrue();
    }

    @Test
    public void testIsCausedByLlmExceptionNegative() {
        RuntimeException ex = new RuntimeException("not LLM");
        assertThat(LlmException.isCausedByLlmException(ex)).isFalse();
    }

    @Test
    public void testIsCausedByLlmExceptionDeepChain() {
        Exception deep = new RuntimeException("level3",
                new RuntimeException("level2",
                        new LlmEmptyResponseException("empty", "VLLM")));
        assertThat(LlmException.isCausedByLlmException(deep)).isTrue();
    }
}
