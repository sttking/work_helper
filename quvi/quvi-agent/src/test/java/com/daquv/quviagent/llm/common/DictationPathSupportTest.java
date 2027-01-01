package com.daquv.quviagent.llm.common;

import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — Transcriptions wire 의 실패 중 모델·endpoint 가 받아쓰기를 거절한 status(400·404·405·415·422)만
 * chat 으로 넘어가는 조건이고, 인증·한도·server 장애(401·403·408·429·5xx)는 아니다. 다른 예외에 싸여 와도 cause 사슬에서 찾고,
 * 자기 자신을 cause 로 내는 예외에서도 멈춘다.
 */
class DictationPathSupportTest {

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 405, 415, 422})
    void aStatusThatRefusesTheModelSendsTheRecordingToChat(int status) {
        assertThat(DictationPathSupport.refusedTheModel(http(status))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 408, 429, 500, 502, 503})
    void aStatusUnrelatedToTheModelIsNotARefusal(int status) {
        assertThat(DictationPathSupport.refusedTheModel(http(status))).isFalse();
    }

    @Test
    void aRefusalWrappedInAnotherFailureIsStillARefusal() {
        Throwable wrapped = new CompletionException(new IllegalStateException("call failed", http(400)));

        assertThat(DictationPathSupport.refusedTheModel(wrapped)).isTrue();
    }

    @Test
    void aFailureWithoutAnHttpStatusIsNotARefusal() {
        assertThat(DictationPathSupport.refusedTheModel(new IllegalStateException("socket closed"))).isFalse();
        assertThat(DictationPathSupport.refusedTheModel(null)).isFalse();
    }

    @Test
    void aFailureThatIsItsOwnCauseEndsTheSearch() {
        RuntimeException selfCaused = new RuntimeException("loop") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };

        assertThat(DictationPathSupport.refusedTheModel(selfCaused)).isFalse();
    }

    private static LlmHttpException http(int status) {
        return new LlmHttpException("HTTP " + status, "vllm", status, "");
    }
}
