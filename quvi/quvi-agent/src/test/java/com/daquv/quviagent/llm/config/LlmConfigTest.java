package com.daquv.quviagent.llm.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — LlmConfig 빌더·authType 파생 동작
 * LlmConfig 테스트
 * 설정 클래스가 올바르게 동작하는지 검증합니다.
 */
public class LlmConfigTest {
    
    @Test
    public void testLLMConfigWithAllFields() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("http://localhost:8000")
            .modelName("test-model")
            .modelType("vllm")
            .temperature(0.1)
            .maxTokens(1000)
            .thinkingBudget(500)
            .verbosity("low")
            .effortLevel("high")
            .apiKey("api-key")
            .jsonKeyFile("/path/to/key.json")
            .build();
        
        // Then
        assertThat(config.getUrl()).isEqualTo("http://localhost:8000");
        assertThat(config.getModelName()).isEqualTo("test-model");
        assertThat(config.getModelType()).isEqualTo("vllm");
        assertThat(config.getTemperature()).isEqualTo(0.1);
        assertThat(config.getMaxTokens()).isEqualTo(1000);
        assertThat(config.getThinkingBudget()).isEqualTo(500);
        assertThat(config.getVerbosity()).isEqualTo("low");
        assertThat(config.getEffortLevel()).isEqualTo("high");
        assertThat(config.getApiKey()).isEqualTo("api-key");
        assertThat(config.getJsonKeyFile()).isEqualTo("/path/to/key.json");
    }
    
    @Test
    public void testLLMConfigWithMinimalFields() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("http://localhost:8000")
            .modelName("test-model")
            .modelType("vllm")
            .temperature(0.1)
            .maxTokens(1000)
            .build();
        
        // Then
        assertThat(config.getUrl()).isEqualTo("http://localhost:8000");
        assertThat(config.getModelName()).isEqualTo("test-model");
        assertThat(config.getModelType()).isEqualTo("vllm");
        assertThat(config.getTemperature()).isEqualTo(0.1);
        assertThat(config.getMaxTokens()).isEqualTo(1000);
        assertThat(config.getThinkingBudget()).isEqualTo(0); // 기본값
        assertThat(config.getVerbosity()).isEqualTo(""); // 기본값
        assertThat(config.getEffortLevel()).isEqualTo(""); // 기본값
        assertThat(config.getApiKey()).isEqualTo(""); // 기본값
        assertThat(config.getJsonKeyFile()).isEqualTo(""); // 기본값
    }
    
    @Test
    public void testLLMConfigWithThinkingBudget() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("http://localhost:8000")
            .modelName("test-model")
            .modelType("gemini")
            .temperature(0.7)
            .maxTokens(2000)
            .thinkingBudget(1000)
            .verbosity("")
            .effortLevel("")
            .build();
        
        // Then
        assertThat(config.getThinkingBudget()).isEqualTo(1000);
        assertThat(config.getVerbosity()).isEqualTo("");
        assertThat(config.getEffortLevel()).isEqualTo("");
    }
    
    @Test
    public void testLLMConfigWithGeminiSettings() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-pro:generateContent")
            .modelName("gemini-pro")
            .modelType("gemini")
            .temperature(0.7)
            .maxTokens(2000)
            .thinkingBudget(500)
            .verbosity("")
            .effortLevel("")
            .apiKey("gemini-api-key")
            .jsonKeyFile("/path/to/gemini-key.json")
            .build();
        
        // Then
        assertThat(config.getModelType()).isEqualTo("gemini");
        assertThat(config.getApiKey()).isEqualTo("gemini-api-key");
        assertThat(config.getJsonKeyFile()).isEqualTo("/path/to/gemini-key.json");
    }
    
    @Test
    public void testLLMConfigWithGptSettings() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("https://api.openai.com/v1/chat/completions")
            .modelName("gpt-4")
            .modelType("gpt")
            .temperature(0.5)
            .maxTokens(1500)
            .thinkingBudget(0)
            .verbosity("medium")
            .effortLevel("high")
            .apiKey("gpt-api-key")
            .jsonKeyFile("")
            .build();
        
        // Then
        assertThat(config.getModelType()).isEqualTo("gpt");
        assertThat(config.getVerbosity()).isEqualTo("medium");
        assertThat(config.getEffortLevel()).isEqualTo("high");
        assertThat(config.getApiKey()).isEqualTo("gpt-api-key");
    }
    
    @Test
    public void testLLMConfigWithClaudeSettings() {
        // Given & When
        LlmConfig config = LlmConfig.builder()
            .url("https://api.anthropic.com/v1/messages")
            .modelName("claude-sonnet-4-5")
            .modelType("claude")
            .temperature(0.8)
            .maxTokens(3000)
            .thinkingBudget(0)
            .verbosity("")
            .effortLevel("")
            .apiKey("claude-api-key")
            .jsonKeyFile("")
            .build();
        
        // Then
        assertThat(config.getModelType()).isEqualTo("claude");
        assertThat(config.getApiKey()).isEqualTo("claude-api-key");
        assertThat(config.getMaxTokens()).isEqualTo(3000);
    }
}

