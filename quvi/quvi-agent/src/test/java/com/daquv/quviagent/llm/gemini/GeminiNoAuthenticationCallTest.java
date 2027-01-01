package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;

/**
 * Purpose: incident — 인증이 없는 Gemini 설정에서 structured 호출이 NPE 로 호출 자리에서 동기로 터져, 실패가 future 로 오지 않고
 * "Gemini API 호출 실패" 변환도 거치지 않았다. 스트림 호출과 같이 설명 있는 실패 future 로 돌아온다.
 */
class GeminiNoAuthenticationCallTest {

    @Test
    void structuredCallWithoutAuthenticationFailsAsAFutureWithAReason() {
        GeminiClient client = new GeminiClient(LlmConfig.builder()
                .url("http://127.0.0.1:1/v1beta/models/gemini-x:generateContent")
                .modelName("gemini-x").modelType("gemini").temperature(0.1).maxTokens(256)
                .thinkingBudget(0).verbosity("").effortLevel("").apiKey("").jsonKeyFile("").build(),
                new LlmHttpTransport());
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("hello"))).build();

        CompletableFuture<LlmResponse>[] call = new CompletableFuture[1];
        assertThatCode(() -> call[0] = client.callModelStructured(request, null, null)).doesNotThrowAnyException();

        assertThat(call[0]).isCompletedExceptionally();
        assertThat(call[0].handle((response, failure) -> failure.getMessage()).join())
                .contains("Gemini API 호출 실패")
                .contains("Gemini HTTP delegate is not initialized.");
    }
}
