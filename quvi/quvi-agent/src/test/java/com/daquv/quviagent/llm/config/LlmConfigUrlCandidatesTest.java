package com.daquv.quviagent.llm.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 주소 칸에 하나만 적은 기존 설정은 값이 그대로이고, 여럿 적으면 첫 후보로 가되 적은 원문은 보존된다.
 *
 * Rule: ET-I6
 */
class LlmConfigUrlCandidatesTest {

    @Test
    void singleUrl_isReturnedAsWritten() {
        LlmConfig config = LlmConfig.builder().url("http://llm.example:8000/v1/chat/completions").modelName("m").build();

        assertThat(config.getUrl()).isEqualTo("http://llm.example:8000/v1/chat/completions");
        assertThat(config.getUrlSpec()).isEqualTo(config.getUrl());
    }

    @Test
    void severalUrls_resolveToTheFirst_andTheWrittenSpecSurvivesRebinding() {
        String spec = "http://llm-1.invalid:8000/v1, http://llm-2.invalid:8000/v1";
        LlmConfig config = LlmConfig.builder().url(spec).modelName("m").build();

        assertThat(config.getUrl()).isEqualTo("http://llm-1.invalid:8000/v1");
        assertThat(config.toBuilder().modelName("other").build().getUrlSpec()).isEqualTo(spec);
    }

    @Test
    void modelKey_usesTheWrittenSpec_soItDoesNotShiftWhenTheFirstCandidateChanges() {
        String spec = "http://llm-1.invalid:8000/v1, http://llm-2.invalid:8000/v1";
        LlmConfig config = LlmConfig.builder().url(spec).modelName("m").modelType("vllm").build();

        assertThat(config.modelKey()).isEqualTo("vllm|" + spec + "|m");
    }
}
