package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.google.genai.types.ThinkingConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static com.daquv.quviagent.fixture.JsonMaps.mapAt;

/**
 * incident: 2026-12-01 — gemini-3.5-flash-lite 에 생각 없음을 고르면 thinkingBudget 0 이 실려 400 이었다. 생각을 끌 수 없는
 * 세대에는 끄기가 그 모델이 받는 가장 낮은 단계로 실리고, 끌 수 있거나 세대를 모르는 모델에는 그대로 budget 0 이 실린다.
 * 첫 값이 거절되면 LOW 로 한 번 다시 보내고, 통한 값을 그 모델의 다음 요청이 쓴다.
 * Rule: LLM-I22
 */
class GeminiThinkingOffTest {

    @ParameterizedTest
    @CsvSource({
            "gemini-3.5-flash-lite, MINIMAL",
            "gemini-3-flash-preview, MINIMAL",
            "gemini-3.1-pro-preview, LOW",
            "gemini-4-hydrogen, LOW",
            "gemini-4-carbon, LOW",
            "models/gemini-4-neon, LOW",
    })
    void offBecomesTheLowestLevelWhereThinkingCannotBeTurnedOff(String model, String level) {
        LlmConfig config = config(model);

        ThinkingConfig sdk = GeminiThinkingConfig.buildSdkThinkingConfig(config);
        assertThat(sdk.thinkingLevel().map(Object::toString)).contains(level);
        assertThat(sdk.thinkingBudget()).isEmpty();

        assertThat(http(config)).containsEntry("thinkingLevel", level).doesNotContainKey("thinkingBudget");
    }

    @ParameterizedTest
    @CsvSource({"gemini-2.5-flash", "gemini-2.0-flash", "my-gateway-alias"})
    void offStaysBudgetZeroWhereThinkingCanBeTurnedOffOrTheGenerationIsUnknown(String model) {
        LlmConfig config = config(model);

        assertThat(GeminiThinkingConfig.buildSdkThinkingConfig(config).thinkingBudget()).contains(0);
        assertThat(http(config)).containsEntry("thinkingBudget", 0).doesNotContainKey("thinkingLevel");
    }

    @Test
    void aRefusedOffIsRetriedOnceAtLowAndTheModelKeepsLow() {
        LlmConfig config = uniqueConfig("gemini-3.9-flash-nano", "none");
        List<Map<String, Object>> sent = new ArrayList<>();

        String answer = GeminiThinkingOff.retryOnRefusal(config, () -> {
            sent.add(http(config));
            return sent.size() == 1 ? CompletableFuture.failedFuture(badRequest()) : CompletableFuture.completedFuture("ok");
        }).join();

        assertThat(answer).isEqualTo("ok");
        assertThat(sent).extracting(m -> m.get("thinkingLevel")).containsExactly("MINIMAL", "LOW");
        assertThat(http(config)).containsEntry("thinkingLevel", "LOW");
    }

    @Test
    void anUnknownGenerationRefusingBudgetZeroLearnsLow() {
        LlmConfig config = uniqueConfig("my-gateway-alias", "none");
        List<Map<String, Object>> sent = new ArrayList<>();

        GeminiThinkingOff.retryOnRefusal(config, () -> {
            sent.add(http(config));
            return sent.size() == 1 ? CompletableFuture.failedFuture(badRequest()) : CompletableFuture.completedFuture("ok");
        }).join();

        assertThat(sent.get(0)).containsEntry("thinkingBudget", 0);
        assertThat(sent.get(1)).containsEntry("thinkingLevel", "LOW");
    }

    @Test
    void aRetryThatAlsoFailsIsReportedAndNotRemembered() {
        LlmConfig config = uniqueConfig("gemini-3.9-flash-nano", "none");
        int[] calls = {0};

        assertThatThrownBy(() -> GeminiThinkingOff.retryOnRefusal(config, () -> {
            calls[0]++;
            return CompletableFuture.<String>failedFuture(badRequest());
        }).join()).isInstanceOf(CompletionException.class).hasCauseInstanceOf(LlmHttpException.class);

        assertThat(calls[0]).isEqualTo(2);
        assertThat(http(config)).containsEntry("thinkingLevel", "MINIMAL");
    }

    @Test
    void onlyARefusalOfAnOffRequestIsRetried() {
        LlmConfig off = uniqueConfig("gemini-3.9-flash-nano", "none");
        LlmConfig low = uniqueConfig("gemini-3.9-flash-nano", "low");
        int[] calls = {0};

        assertThatThrownBy(() -> GeminiThinkingOff.retryOnRefusal(off, () -> {
            calls[0]++;
            return CompletableFuture.<String>failedFuture(new LlmHttpException("boom", "gemini", 500, "{}"));
        }).join()).hasCauseInstanceOf(LlmHttpException.class);
        assertThatThrownBy(() -> GeminiThinkingOff.retryOnRefusal(low, () -> {
            calls[0]++;
            return CompletableFuture.<String>failedFuture(badRequest());
        }).join()).hasCauseInstanceOf(LlmHttpException.class);

        assertThat(calls[0]).isEqualTo(2);
    }

    private static LlmHttpException badRequest() {
        return new LlmHttpException("Request contains an invalid argument.", "gemini", 400, "{}");
    }

    // 배운 값은 프로세스 전역(modelKey)이라, 다른 테스트와 겹치지 않게 주소를 매번 새로 쓴다
    private static LlmConfig uniqueConfig(String model, String effort) {
        return LlmConfig.builder().url("https://gemini.test/" + UUID.randomUUID())
                .modelName(model).modelType("gemini").effortLevel(effort).thinkingBudget(0).build();
    }

    private static LlmConfig config(String model) {
        return LlmConfig.builder().url("https://generativelanguage.googleapis.com/v1beta")
                .modelName(model).modelType("gemini").effortLevel("none").thinkingBudget(0).build();
    }

    private static Map<String, Object> http(LlmConfig config) {
        Map<String, Object> generationConfig = new HashMap<>();
        GeminiThinkingConfig.applyHttpThinkingConfig(config, generationConfig);
        return mapAt(generationConfig, "thinkingConfig");
    }
}
