package com.daquv.quviagent.llm.gemini;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.google.genai.types.ThinkingConfig;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/** Purpose: refactor-safety — effort level / thinkingBudget 조합이 SDK·HTTP 두 경로에서 싣는 thinkingConfig */
public class GeminiThinkingConfigTest {

    private LlmConfig config(String effortLevel, int thinkingBudget) {
        return config("gemini-3-pro", effortLevel, thinkingBudget);
    }

    private LlmConfig config(String modelName, String effortLevel, int thinkingBudget) {
        return LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName(modelName).modelType("gemini")
                .effortLevel(effortLevel).thinkingBudget(thinkingBudget).build();
    }

    private Map<String, Object> http(LlmConfig config) {
        Map<String, Object> generationConfig = new HashMap<>();
        GeminiThinkingConfig.applyHttpThinkingConfig(config, generationConfig);
        return generationConfig;
    }

    @Test
    public void effortLevelWinsOverBudgetOnBothPaths() {
        LlmConfig config = config("low", 1000);

        ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
        assertThat(sdk.includeThoughts()).contains(true);
        assertThat(sdk.thinkingLevel().map(Object::toString)).contains("LOW");
        assertThat(sdk.thinkingBudget()).isEmpty();

        Map<String, Object> thinking = mapAt(http(config), "thinkingConfig");
        assertThat(thinking).containsEntry("includeThoughts", true).containsEntry("thinkingLevel", "LOW")
                .doesNotContainKey("thinkingBudget");
    }

    @Test
    public void effortNoneFallsBackToPositiveBudgetOnBothPaths() {
        LlmConfig config = config("none", 1000);

        ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
        assertThat(sdk.includeThoughts()).contains(true);
        assertThat(sdk.thinkingBudget()).contains(1000);
        assertThat(sdk.thinkingLevel()).isEmpty();

        Map<String, Object> thinking = mapAt(http(config), "thinkingConfig");
        assertThat(thinking).containsEntry("includeThoughts", true).containsEntry("thinkingBudget", 1000)
                .doesNotContainKey("thinkingLevel");
    }

    @Test
    public void zeroBudgetDisablesThinkingWithoutIncludingThoughtsOnBothPaths() {
        LlmConfig config = config("gemini-2.5-flash", "none", 0);

        ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
        assertThat(sdk.includeThoughts()).isEmpty();
        assertThat(sdk.thinkingBudget()).contains(0);

        Map<String, Object> thinking = mapAt(http(config), "thinkingConfig");
        assertThat(thinking).containsEntry("thinkingBudget", 0).doesNotContainKey("includeThoughts");
    }

    @Test
    public void gemini4AndLaterGetNoBudgetAndThinkAtTheirOwnLevelOnBothPaths() {
        for (int budget : new int[] {1000, -1}) {
            LlmConfig config = config("gemini-4-carbon", null, budget);

            ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
            assertThat(sdk.includeThoughts()).contains(true);
            assertThat(sdk.thinkingBudget()).isEmpty();
            assertThat(sdk.thinkingLevel()).isEmpty();

            Map<String, Object> thinking = mapAt(http(config), "thinkingConfig");
            assertThat(thinking).containsEntry("includeThoughts", true)
                    .doesNotContainKey("thinkingBudget").doesNotContainKey("thinkingLevel");
        }
    }

    @Test
    public void negativeBudgetIsDynamicOnBothPaths() {
        LlmConfig config = config("", -1);

        ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
        assertThat(sdk.includeThoughts()).contains(true);
        assertThat(sdk.thinkingBudget()).contains(-1);

        Map<String, Object> thinking = mapAt(http(config), "thinkingConfig");
        assertThat(thinking).containsEntry("includeThoughts", true).containsEntry("thinkingBudget", -1)
                .doesNotContainKey("thinkingLevel");
    }
}
