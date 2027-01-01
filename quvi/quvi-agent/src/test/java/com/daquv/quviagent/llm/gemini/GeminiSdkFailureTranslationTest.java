package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.security.cert.CertificateException;
import java.util.List;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.LlmAuthenticationException;
import com.daquv.quviagent.llm.common.LlmConnectionException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmRateLimitException;
import com.daquv.quviagent.llm.common.LlmTimeoutException;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.google.genai.errors.ApiException;

/**
 * Purpose: invariant — Gemini SDK 경로의 실패도 HTTP 경로와 같은 LLM 예외 타입이 되어, 실패한 LLM 호출은 그 오류 키대로만 다시 한다:
 * 429·5xx 는 그 status 키, 연결 오류·타임아웃은 그 키, 401·403·컨텍스트 초과·인증서 거절·분류되지 않은 실패는 다시 하지 않는다.
 * SDK 예외는 LLM 예외 계층 밖에서 오므로 번역이 빠지면 이 경로만 재시도·압축 없이 provider 원문이 답이 된다.
 *
 * Rule: LLM-I12
 */
class GeminiSdkFailureTranslationTest {

    static List<Arguments> failures() {
        return List.of(
                row("401", api(401, "UNAUTHENTICATED", "bad key"), LlmAuthenticationException.class, null),
                row("403", api(403, "PERMISSION_DENIED", "no access"), LlmAuthenticationException.class, null),
                row("429", api(429, "RESOURCE_EXHAUSTED", "quota"), LlmRateLimitException.class, "429"),
                row("503", api(503, "UNAVAILABLE", "overloaded"), LlmHttpException.class, "503"),
                row("400 그 밖", api(400, "INVALID_ARGUMENT", "bad field"), LlmHttpException.class, null),
                row("400 컨텍스트 초과",
                        api(400, "INVALID_ARGUMENT", "The input token count exceeds the maximum number of tokens allowed"),
                        ContextOverflowException.class, null),
                row("status 없는 컨텍스트 초과",
                        new IllegalStateException("input exceeds the maximum number of tokens allowed"),
                        ContextOverflowException.class, null),
                row("읽기 타임아웃", new RuntimeException(new SocketTimeoutException("Read timed out")),
                        LlmTimeoutException.class, LlmRetryPolicy.TIMEOUT),
                row("연결 거절", new RuntimeException(new ConnectException("Connection refused")),
                        LlmConnectionException.class, LlmRetryPolicy.CONNECTION));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    void aSdkFailureBecomesTheTypeItsErrorKeyComesFrom(Exception sdkFailure, Class<? extends LlmException> type,
                                                       String retryKey) {
        RuntimeException failure = GeminiSdkDelegate.failureOf("structured call", "Gemini 응답 처리 실패: ", sdkFailure);

        assertThat(failure).isInstanceOf(type);
        assertThat(LlmRetryPolicy.keyOf(failure)).isEqualTo(retryKey);
    }

    static List<Named<Exception>> unclassified() {
        SSLHandshakeException certificateRefusal = new SSLHandshakeException("PKIX path building failed");
        certificateRefusal.initCause(new CertificateException("unknown issuer"));
        return List.of(
                Named.of("인증서 거절", new RuntimeException(certificateRefusal)),
                Named.of("응답 해석 실패", new IllegalStateException("parser bug")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unclassified")
    void aFailureWaitingCannotFixIsNotAnLlmFailure(Exception sdkFailure) {
        RuntimeException failure = GeminiSdkDelegate.failureOf("structured call", "Gemini 응답 처리 실패: ", sdkFailure);

        assertThat(failure).isNotInstanceOf(LlmException.class);
        assertThat(LlmRetryPolicy.keyOf(failure)).isNull();
    }

    // 호출 상한 대기(LlmCallGate.enter)가 취소 아닌 인터럽트로 끊기면 HTTP 경로처럼 오류 키 없는 실패가 되고, 스레드의 인터럽트 플래그는 남는다
    @Test
    void anInterruptWhileWaitingAtTheCallGateHasNoErrorKeyAndKeepsTheInterruptFlag() {
        try {
            RuntimeException failure = GeminiSdkDelegate.failureOf("structured call", "Gemini 응답 처리 실패: ",
                    new InterruptedException());

            assertThat(failure).isNotInstanceOf(LlmException.class);
            assertThat(LlmRetryPolicy.keyOf(failure)).isNull();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static Arguments row(String name, Exception sdkFailure, Class<? extends LlmException> type, String key) {
        return Arguments.of(Named.of(name, sdkFailure), type, key);
    }

    // SDK 는 ApiException 을 다른 예외에 감싸 올리기도 한다 — 원인 사슬 안에서도 찾아야 한다
    private static Exception api(int code, String status, String message) {
        return new RuntimeException(new ApiException(code, status, message));
    }
}
