package com.daquv.quviagent.llm.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

/**
 * Purpose: incident — 2026-10-10 agent(gemini-3.5-flash-lite) 가 글자 1자를 토큰 1개로 쳐 4만 1천 토큰짜리
 * GetTableSchema 응답을 8만 8천으로 보고, budget 아래였는데도 압축이 돌아 이전 turn 의 사실을 잃었다. 잠그는 주장:
 * <b>글자→토큰 환산은 그 모델에서 배운 비율이 상수보다 앞서고, 배운 것이 없을 때만 그 자리의 fallback 을 쓴다.
 * 이미지가 섞인 요청의 입력 토큰은 그 비율에 섞이지 않는다.</b>
 *
 * <p>모델 설정은 test 마다 고유하게 쓴다 — 배운 비율은 process 전역이고 test class 는 병렬로 돈다.
 */
class TokenEstimatorTest {

    private static LlmConfig uniqueConfig() {
        return LlmConfig.builder()
                .url("http://estimator-" + UUID.randomUUID() + ":8002").modelName("estimator-test").modelType("vllm")
                .temperature(0.0).maxTokens(1024).build();
    }

    @Test
    void learnedRatio_overridesFallback_onlyOnceTheModelHasBeenObserved() {
        LlmConfig config = uniqueConfig();
        assertThat(TokenEstimator.forConfig(config, 3).charsPerToken()).isEqualTo(3.0);
        assertThat(TokenEstimator.forConfig(config, 3).measured()).isFalse();

        // 이번 사례의 비율: 글자 2.1자가 토큰 1개
        ModelTokenCalibration.shared().observe(config, LlmRequest.ofUser("가".repeat(21_000)), 10_000);

        TokenEstimator est = TokenEstimator.forConfig(config, 3);
        assertThat(est.measured()).isTrue();
        assertThat(est.charsPerToken()).isCloseTo(2.1, Offset.offset(0.001));
        assertThat(est.estimate("x".repeat(87_691))).isBetween(41_000, 42_000);
    }

    @Test
    void noConfig_fallsBack() {
        assertThat(TokenEstimator.forConfig(null, 1.4).charsPerToken()).isEqualTo(1.4);
        assertThat(TokenEstimator.forClient(null, 1.4).measured()).isFalse();
    }

    @Test
    void imageRequest_doesNotMoveTheLearnedRatio() {
        LlmConfig config = uniqueConfig();
        List<LlmContent> parts = List.of(new TextPart("가".repeat(1_000)),
                ImagePart.ofBytes("image/png", new byte[] {1, 2, 3}));
        LlmRequest withImage = LlmRequest.builder().messages(List.of(LlmMessage.userMultimodal(parts))).build();

        // 이미지 토큰이 inputTokens 에 얹혀 오지만 글자 수에는 없다 — 그대로 배우면 비율이 한없이 낮아진다
        ModelTokenCalibration.shared().observe(config, withImage, 5_000);

        assertThat(TokenEstimator.forConfig(config, 3).measured()).isFalse();
    }
}
