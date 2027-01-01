package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 비동기로 온 provider 실패가 클라이언트 밖으로 나가는 규칙(분류된 실패는 그대로, 그 밖은 가장 깊은 원인의 문구를 단
 * RuntimeException)이 네 클라이언트에 같다. 비동기 래퍼에 싸여 와도 분류된 실패는 분류된 채 나간다. 호출 본문에서 난 실패는 컨텍스트 초과로
 * 읽히면 분류된 실패여도 컨텍스트 초과로 나간다.
 */
class LlmFailuresTest {

    @Test
    void aClassifiedFailureInsideAnAsyncWrapperComesOutAsItself() {
        LlmException classified = new LlmResponseParseException("bad body", "GPT");

        RuntimeException out = LlmFailures.translate(null, "GPT API 호출 실패: ",
                new CompletionException(new CompletionException(classified)));

        assertThat(out).isSameAs(classified);
    }

    @Test
    void anUnclassifiedFailureCarriesTheDeepestCauseMessageAndKeepsTheOriginal() {
        Throwable original = new CompletionException(new IllegalStateException("outer", new IOException("socket closed")));

        RuntimeException out = LlmFailures.translate(null, "Claude API 호출 실패: ", original);

        assertThat(out).hasMessage("Claude API 호출 실패: socket closed").hasCause(original);
    }

    @Test
    void aClassifiedFailureCarryingA413InsideTheCallComesOutAsContextOverflow() {
        LlmHttpException payloadTooLarge = new LlmHttpException("HTTP 413", "vllm", 413, "<html>413</html>");

        RuntimeException out = LlmFailures.translateCall("vLLM call failed", payloadTooLarge);

        assertThat(out).isInstanceOf(ContextOverflowException.class).hasCause(payloadTooLarge);
    }

    @Test
    void anUnclassifiedFailureWithAnOverflowMessageInsideTheCallComesOutAsContextOverflow() {
        IllegalStateException failure = new IllegalStateException("This model's maximum context length is 8192 tokens");

        assertThat(LlmFailures.translateCall("OpenRouter call failed", failure))
                .isInstanceOf(ContextOverflowException.class).hasCause(failure);
    }

    @Test
    void anyOtherFailureInsideTheCallComesOutAsItselfOrWrappedUnderTheLabel() {
        LlmException classified = new LlmResponseParseException("bad body", "vllm");
        IOException unclassified = new IOException("socket closed");

        assertThat(LlmFailures.translateCall("vLLM call failed", classified)).isSameAs(classified);
        assertThat(LlmFailures.translateCall("vLLM call failed", unclassified))
                .isNotInstanceOf(LlmException.class).hasMessage("vLLM call failed").hasCause(unclassified);
    }

    @Test
    void aCauseWithoutAMessageIsNamedByItsType() {
        assertThat(LlmFailures.rootMessage(new RuntimeException(new IOException()))).isEqualTo("IOException");
    }
}
