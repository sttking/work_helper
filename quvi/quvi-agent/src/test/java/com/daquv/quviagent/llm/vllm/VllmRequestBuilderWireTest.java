package com.daquv.quviagent.llm.vllm;

import com.daquv.quviagent.llm.OpenAiWireFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — vllm 로 나가는 chat/completions 요청 body. 공통 core 와 vllm 의 차이 축이 합쳐진 결과를
 * golden 으로 고정한다 — 공통 builder 를 고치면 세 provider 의 golden 이 함께 움직여야 한다.
 *
 * Rule: LLM-A5, LLM-C2, LLM-C4, LLM-I3, LLM-I4
 */
class VllmRequestBuilderWireTest {

    private final VllmRequestBuilder builder = new VllmRequestBuilder(new ObjectMapper());

    @Test
    void withoutEffortAndStreaming() throws Exception {
        assertThat(OpenAiWireFixture.canonical(builder.buildStructuredRequest(
                OpenAiWireFixture.config(null), OpenAiWireFixture.richRequest(), true)))
                .isEqualTo(OpenAiWireFixture.golden("vllm-noeffort-stream"));
    }

    @Test
    void withEffortNotStreaming() throws Exception {
        assertThat(OpenAiWireFixture.canonical(builder.buildStructuredRequest(
                OpenAiWireFixture.config("high"), OpenAiWireFixture.richRequest(), false)))
                .isEqualTo(OpenAiWireFixture.golden("vllm-effort-nostream"));
    }
}
