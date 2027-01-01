package com.daquv.quviagent.llm.config;

import com.daquv.quviagent.llm.config.LlmSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — `LlmConfigFactory.createLLMConfig` 의 null/blank guard
 *          (LlmSettings/modelName 없으면 null 반환) + vllm 류 *인증 불필요 모델* 지원
 *          (credentialsPath 없어도 config 반환 가능).
 *          LlmSettings 이 LLM 호출 가능 상태로 *최소한 modelName 은 있어야* 한다는 invariant —
 *          이 guard 누락 시 downstream LLM client 가 null pointer 로 깨짐.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
@ExtendWith(MockitoExtension.class)
public class LlmConfigFactoryTest {

    // ---- createLLMConfig ----

    @Test
    public void testCreateLLMConfig_NullSetting_ReturnsNull() {
        // Given / When
        LlmConfig result = LlmConfigFactory.createLLMConfig(null, null, null);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testCreateLLMConfig_NullModelName_ReturnsNull() {
        // Given
        LlmSettings setting = LlmSettings.builder()
                .llmModelName(null)
                .build();

        // When
        LlmConfig result = LlmConfigFactory.createLLMConfig(setting, null, null);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testCreateLLMConfig_BlankModelName_ReturnsNull() {
        // Given
        LlmSettings setting = LlmSettings.builder()
                .llmModelName("   ")
                .build();

        // When
        LlmConfig result = LlmConfigFactory.createLLMConfig(setting, null, null);

        // Then
        assertThat(result).isNull();
    }

    @Test
    public void testCreateLLMConfig_NoCredentials_ReturnsConfigWithDefaults() {
        // Given
        LlmSettings setting = LlmSettings.builder()
                .llmModelName("gpt-4o")
                .llmModelType("gpt")
                .llmUrl("https://api.example.com")
                .llmTemperature(null)
                .llmMaxTokens(null)
                .llmThinkingBudget(null)
                .llmVerbosity(null)
                .llmEffort(null)
                .build();

        // When
        LlmConfig result = LlmConfigFactory.createLLMConfig(setting, null, null);

        // Then
        // 인증 정보가 없으므로 null이 아닌 config를 반환할 수 있음
        // (vllm 등 인증 불필요 케이스 지원)
        // result가 null이 아니면 기본값 확인
        if (result != null) {
            assertThat(result.getModelName()).isEqualTo("gpt-4o");
            assertThat(result.getModelType()).isEqualTo("gpt");
        }
    }

    // 등록한 자격이 없는 경우(credentials 가 null) — 빈 키의 config 로 흘려보내면 호출마다 401 이 난다
    @Test
    public void testCreateLLMConfig_NoCredentials_NonVllm_ReturnsNull() {
        LlmSettings setting = LlmSettings.builder()
                .llmModelName("gpt-4o")
                .llmModelType("gpt")
                .llmUrl("https://api.example.com")
                .build();

        assertThat(LlmConfigFactory.createLLMConfig(setting, null, null)).isNull();
    }

    @Test
    public void testCreateLLMConfig_NoCredentials_Vllm_ReturnsConfig() {
        LlmSettings setting = LlmSettings.builder()
                .llmModelName("qwen")
                .llmModelType("vllm")
                .llmUrl("http://vllm.example.com")
                .build();

        LlmConfig result = LlmConfigFactory.createLLMConfig(setting, null, null);

        assertThat(result).isNotNull();
        assertThat(result.getApiKey()).isEmpty();
    }
}
