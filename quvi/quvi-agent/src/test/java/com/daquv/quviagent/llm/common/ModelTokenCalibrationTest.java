package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ResponseFormatDto;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-27 vLLM Qwen(32k 창)에서 출력 상한 기본값 32768 이 창 전체를 먹어 첫 호출부터
 *          400("you requested 32768 output tokens … 0 tokens for input"). 설치 흐름만 창에서 상한을 유도해,
 *          모델을 바꾸거나 node 에 다른 모델을 붙이면 같은 400 이 다시 났고 압축 재시도로도 복구되지 않았다.
 *          출력 상한은 매 호출 창 − 입력 안으로 줄어야 하고, 입력은 평소엔 그 모델의 실측 비율로 근사하되
 *          창 경계에서는 provider 가 센 정확한 값을 따라야 한다.
 *          따로 들면 조회 실패
 *          한 번이 출력 상한에서만 JVM 수명 동안 남아, 작은 창 모델이 매 호출 넘쳤다.
 *          + invariant — RF schema 는 그 provider 가 세지 않는다고 실측된 때만 입력 근사에서 빠지고, 미측정
 *          provider 의 RF 호출은 비율 표본이 되지 않는다. 한 provider 의 실측을 다른 provider 로 일반화하면
 *          RF 없는 호출이 쓰는 비율이 흔들린다. provider 는 modelType 이름이 아니라 그 뒤의 서버다 — vllm 이름에는
 *          실측하지 않은 게이트웨이도 붙는다. 세기 API 는 schema 를 빼고 세므로, 창 경계의 정확한 값에도 같은
 *          기준으로 schema 몫이 얹힌다.
 *
 * Rule: RF-I3
 */
class ModelTokenCalibrationTest {

    /** 창·세기 결과를 정해 두고, 세기가 몇 번 불렸는지 센다. */
    private static final class FakeProbe implements ModelTokenCalibration.Probe {
        final Integer window;
        final Integer exact;
        final RuntimeException failure;
        final AtomicInteger counts = new AtomicInteger();
        final AtomicInteger fetches = new AtomicInteger();

        FakeProbe(Integer window, Integer exact) {
            this(window, exact, null);
        }

        FakeProbe(Integer window, Integer exact, RuntimeException failure) {
            this.window = window;
            this.exact = exact;
            this.failure = failure;
        }

        static FakeProbe failing(Integer window, RuntimeException failure) {
            return new FakeProbe(window, 0, failure);
        }

        @Override public boolean supportsWindowFetch() { return window != null; }
        @Override public Optional<Integer> fetchWindow() { fetches.incrementAndGet(); return Optional.ofNullable(window); }
        @Override public boolean supportsTokenCount() { return exact != null; }

        @Override
        public int countInputTokens(LlmRequest request) {
            counts.incrementAndGet();
            if (failure != null) {
                throw failure;
            }
            return exact;
        }
    }

    private final ModelTokenCalibration calibration = new ModelTokenCalibration();

    private static LlmConfig config(int maxTokens, Integer customWindow) {
        // 창 캐시는 shared() 하나라 key 가 테스트마다 달라야 클래스 병렬 실행에서 섞이지 않는다
        return LlmConfig.builder()
                .url("http://vllm-" + UUID.randomUUID() + ":8002").modelName("qwen").modelType("vllm")
                .temperature(0.0).maxTokens(maxTokens).contextWindowTokens(customWindow).build();
    }

    private static String key(LlmConfig cfg) {
        return cfg.getModelType() + "|" + cfg.getUrlSpec() + "|" + cfg.getModelName();
    }

    private ModelTokenCalibration.Stored stored(LlmConfig cfg) {
        return calibration.export().get(key(cfg));
    }

    private static LlmRequest requestOfChars(int chars) {
        return LlmRequest.ofUser("가".repeat(chars));
    }

    private static LlmConfig configOf(String modelType) {
        return LlmConfig.builder()
                .url("http://" + modelType + "-" + UUID.randomUUID() + ":8002").modelName("m").modelType(modelType)
                .temperature(0.0).maxTokens(4_096).build();
    }

    // 모델 목록이 vLLM 서버라고 알려 준 vllm 설정 — 그 전까지는 같은 이름의 게이트웨이와 가릴 수 없다
    private static LlmConfig vllmServer() {
        LlmConfig cfg = configOf("vllm");
        ModelOwners.record(cfg, Optional.of("vllm"));
        return cfg;
    }

    private static LlmRequest enforcedRequestOfChars(int chars) {
        LlmRequest req = requestOfChars(chars);
        req.setResponseFormat(ResponseFormatDto.builder().name("rf")
                .schema(Map.of("description", "x".repeat(2_000))).build());
        return req;
    }

    @Test
    @DisplayName("설정 출력 상한이 창 전체여도 입력 몫을 남기도록 이번 요청의 상한을 줄인다")
    void capsOutputWhenConfiguredEatsWholeWindow() {
        LlmConfig cfg = config(32_768, null);
        LlmRequest req = requestOfChars(4_000);

        Integer capped = calibration.capOutput(cfg, req, new FakeProbe(32_768, null));

        assertThat(capped).isNotNull().isLessThan(32_768);
        int estimated = ModelTokenCalibration.estimatedInput(4_000, OptionalDouble.empty());
        assertThat(capped + estimated).isLessThanOrEqualTo(32_768);
        assertThat(req.effectiveMaxTokens(cfg)).isEqualTo(capped);
    }

    @Test
    @DisplayName("출력 상한을 비운 모델은 싣는 상한이 없어 줄이지도, 창을 묻지도 않는다")
    void aBlankOutputLimitIsNeitherCutNorAskedAboutTheWindow() {
        LlmConfig cfg = config(4_096, null).toBuilder().maxTokens(null).build();
        LlmRequest req = requestOfChars(4_000);
        req.setMaxTokens(1_500);
        FakeProbe probe = new FakeProbe(8_000, null);

        assertThat(calibration.capOutput(cfg, req, probe)).isNull();
        assertThat(req.effectiveMaxTokens(cfg)).isNull();
        assertThat(probe.fetches.get()).isZero();
    }

    @Test
    @DisplayName("창 안에 들어가면 설정값을 그대로 쓰고, 이전 호출이 줄인 값도 지우며, 세지도 않는다")
    void leavesConfiguredWhenItFitsAndResetsPreviousCap() {
        LlmConfig cfg = config(4_096, null);
        LlmRequest req = requestOfChars(1_000);
        req.setMaxTokens(1_500);
        FakeProbe probe = new FakeProbe(128_000, 500);

        assertThat(calibration.capOutput(cfg, req, probe)).isNull();
        assertThat(req.effectiveMaxTokens(cfg)).isEqualTo(4_096);
        assertThat(probe.counts.get()).isZero();
    }

    @Test
    @DisplayName("창 경계에서는 정확히 센 값으로 상한을 정한다 — 근사가 과하게 줄이던 것을 되돌린다")
    void boundaryUsesExactCount() {
        LlmConfig cfg = config(8_000, null);
        // 근사(2자/토큰·여유 1.1)로는 22000자 ≈ 12100토큰이라 창 20000 에서 상한을 7900 으로 줄일 자리다
        LlmRequest req = requestOfChars(22_000);
        FakeProbe probe = new FakeProbe(20_000, 6_000);

        Integer capped = calibration.capOutput(cfg, req, probe);

        assertThat(probe.counts.get()).isEqualTo(1);
        // 정확히는 6000토큰이라 20000 안에 8000 이 그대로 들어간다
        assertThat(capped).isNull();
        assertThat(req.effectiveMaxTokens(cfg)).isEqualTo(8_000);
    }

    @Test
    @DisplayName("설정 출력만으로 창의 경계를 넘는 모델은 입력이 경계에 닿기 전까지 세지 않고 근사로 줄인다")
    void skipsExactCountWhenConfiguredOutputAloneExceedsBoundary() {
        LlmConfig cfg = config(32_768, null);
        FakeProbe probe = new FakeProbe(32_768, 6_000);

        Integer capped = calibration.capOutput(cfg, requestOfChars(4_000), probe);

        assertThat(probe.counts.get()).isZero();
        assertThat(capped).isNotNull().isLessThan(32_768);

        // 근사 입력이 창의 경계에 닿으면 이 모델도 센다
        calibration.capOutput(cfg, requestOfChars(54_000), probe);
        assertThat(probe.counts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("세기 API 가 없다고 답한 모델은 다음부터 묻지 않고 근사로 가며, 그 판정을 영속한다")
    void notOfferedCountFallsBackAndIsNotRetried() {
        LlmConfig cfg = config(32_768, null);
        FakeProbe probe = FakeProbe.failing(40_000,
                new LlmHttpException("HTTP request failed: 404 - not found", "HTTP", 404, "not found"));

        Integer first = calibration.capOutput(cfg, requestOfChars(16_000), probe);
        calibration.capOutput(cfg, requestOfChars(16_000), probe);

        assertThat(first).isNotNull().isLessThan(32_768);
        assertThat(probe.counts.get()).isEqualTo(1);
        assertThat(stored(cfg).countAvailable()).isFalse();
    }

    @Test
    @DisplayName("세기 API 의 일시 실패(timeout 등)는 잠시만 근사로 가고, 세기를 끈 것으로 영속하지 않는다")
    void transientCountFailureBacksOffWithoutPersisting() {
        LlmConfig cfg = config(32_768, null);
        FakeProbe probe = FakeProbe.failing(40_000, new LlmTimeoutException("HTTP request timed out", "HTTP"));

        Integer first = calibration.capOutput(cfg, requestOfChars(16_000), probe);
        // back-off 안이라 바로 다음 경계 요청은 다시 묻지 않는다
        calibration.capOutput(cfg, requestOfChars(16_000), probe);

        assertThat(first).isNotNull().isLessThan(32_768);
        assertThat(probe.counts.get()).isEqualTo(1);
        assertThat(stored(cfg).countAvailable()).isNull();
    }

    @Test
    @DisplayName("/llm 새로고침이 세기 불가를 지우면 그 초기화가 이전 저장본보다 새로워 다시 들여도 되살아나지 않는다")
    void forgetTokenCountResetOutlivesStoredUnavailable() {
        LlmConfig cfg = config(32_768, null);
        calibration.capOutput(cfg, requestOfChars(16_000), FakeProbe.failing(40_000,
                new UnsupportedOperationException("토큰 세기를 지원하지 않는 provider")));
        ModelTokenCalibration.Stored unavailable = stored(cfg);
        assertThat(unavailable.countAvailable()).isFalse();

        calibration.forgetTokenCount(cfg);
        calibration.absorb(Map.of(key(cfg), unavailable));

        assertThat(stored(cfg).countAvailable()).isNull();
        FakeProbe probe = new FakeProbe(40_000, 6_000);
        calibration.capOutput(cfg, requestOfChars(16_000), probe);
        assertThat(probe.counts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("상한을 올리지 않고, 창을 모르면 손대지 않으며, 바닥값 밑으로 내리지 않는다")
    void neverRaisesNeverGuessesKeepsFloor() {
        assertThat(ModelTokenCalibration.clampedMaxTokens(512, 1_000, 50_000, 0)).isNull();
        assertThat(ModelTokenCalibration.clampedMaxTokens(32_768, null, 50_000, 0)).isNull();
        assertThat(ModelTokenCalibration.clampedMaxTokens(32_768, 8_000, 50_000, 0))
                .isEqualTo(ModelTokenCalibration.MIN_OUTPUT_TOKENS);
        // Claude manual thinking 은 max_tokens > budget 이어야 한다
        assertThat(ModelTokenCalibration.clampedMaxTokens(32_768, 8_000, 50_000, 2_000)).isGreaterThan(2_000);
    }

    @Test
    @DisplayName("운영자 창과 조회 창이 둘 다 있으면 조회 창이 더 좁아도 운영자 창으로 자른다")
    void usesCustomWindowOverFetchedWindow() {
        Integer narrowerCustom = calibration.capOutput(
                config(32_768, 16_000), requestOfChars(2_000), new FakeProbe(131_072, null));
        assertThat(narrowerCustom).isNotNull().isLessThan(16_000);

        Integer widerCustom = calibration.capOutput(
                config(32_768, 131_072), requestOfChars(2_000), new FakeProbe(16_000, null));
        assertThat(widerCustom).isNull();
    }

    @Test
    @DisplayName("실측을 배우면 그 모델의 비율로 입력을 근사하고, 오차를 반영 전 비율로 남긴다")
    void learnedRatioDrivesEstimateAndRecordsError() {
        LlmConfig cfg = config(16_000, null);
        LlmRequest req = requestOfChars(20_000);
        // 20000자가 5000토큰으로 왔다 = 4자/토큰. 반영 전 근사(2자/토큰)는 10000 이라 오차 100%
        calibration.observe(cfg, req, 5_000);

        assertThat(calibration.charsPerToken(cfg).getAsDouble()).isEqualTo(4.0);
        assertThat(ModelTokenCalibration.estimatedInput(20_000, calibration.charsPerToken(cfg)))
                .isLessThan(ModelTokenCalibration.estimatedInput(20_000, OptionalDouble.empty()));
        assertThat(calibration.snapshot())
                .anySatisfy(r -> {
                    assertThat(r.lastActual()).isEqualTo(5_000);
                    assertThat(r.lastEstimate()).isEqualTo(10_000);
                    assertThat(r.avgEstimateErrorPct()).isEqualTo(100.0);
                });
    }

    @Test
    @DisplayName("같은 이름의 모델이 Endpoint 마다 따로 배운 행은 화면 줄에서 Endpoint 로 갈리고, 주소의 키는 실리지 않는다")
    void rowsOfOneModelNameAreToldApartByEndpointWithoutKeys() {
        String host = "gw-" + UUID.randomUUID();
        LlmConfig first = LlmConfig.builder()
                .url("https://user:secret@" + host + ":8443/v1beta?key=abc123").modelName("qwen").modelType("vllm")
                .temperature(0.0).maxTokens(4_096).build();
        LlmConfig second = LlmConfig.builder()
                .url("http://" + host + "/v2, http://" + host + "-b/v2").modelName("qwen").modelType("vllm")
                .temperature(0.0).maxTokens(4_096).build();
        calibration.observe(first, requestOfChars(2_000), 1_000);
        ModelTokenCalibration other = new ModelTokenCalibration();
        other.observe(second, requestOfChars(2_000), 500);
        calibration.absorb(other.export());

        assertThat(calibration.snapshot())
                .extracting(ModelTokenCalibration.Row::endpoint)
                .containsExactlyInAnyOrder(host + ":8443/v1beta", host + "/v2, " + host + "-b/v2");
    }

    @Test
    @DisplayName("같은 이름·종류의 모델이 Endpoint 마다 배워도 지금 쓰는 설정의 줄 하나에만 inUse 가 선다")
    void onlyTheRowOfTheConfigInUseIsMarked() {
        String host = "gw-" + UUID.randomUUID();
        LlmConfig current = LlmConfig.builder().url("http://" + host + "/v1").modelName("qwen").modelType("vllm")
                .temperature(0.0).maxTokens(4_096).build();
        LlmConfig sameNameElsewhere = LlmConfig.builder().url("http://" + host + "/v2").modelName("qwen")
                .modelType("vllm").temperature(0.0).maxTokens(4_096).build();
        calibration.observe(current, requestOfChars(2_000), 1_000);
        calibration.observe(sameNameElsewhere, requestOfChars(2_000), 1_000);

        assertThat(calibration.snapshot(current))
                .filteredOn(ModelTokenCalibration.Row::inUse)
                .extracting(ModelTokenCalibration.Row::endpoint)
                .containsExactly(host + "/v1");
        assertThat(calibration.snapshot()).noneMatch(ModelTokenCalibration.Row::inUse);
    }

    @Test
    @DisplayName("너무 짧은 요청과 말이 안 되는 usage 로는 비율을 배우지 않는다")
    void ignoresNoisySamples() {
        LlmConfig cfg = config(4_096, null);
        calibration.observe(cfg, requestOfChars(50), 10);
        calibration.observe(cfg, requestOfChars(5_000), 1);

        assertThat(calibration.charsPerToken(cfg)).isEmpty();
    }

    @Test
    @DisplayName("RF schema 는 세지 않는다고 실측된 provider 에서만 입력 글자에서 빠지고, 미측정은 세는 쪽으로 둔다")
    void schemaCharsFollowTheProvidersMeasuredAccounting() {
        LlmRequest plain = requestOfChars(1_000);
        LlmRequest enforced = enforcedRequestOfChars(1_000);

        LlmConfig server = vllmServer();
        assertThat(ModelTokenCalibration.requestChars(server, enforced))
                .isEqualTo(ModelTokenCalibration.requestChars(server, plain));
        assertThat(ModelTokenCalibration.requestChars(configOf("vllm"), enforced))
                .isGreaterThan(ModelTokenCalibration.requestChars(configOf("vllm"), plain) + 2_000);
        assertThat(ModelTokenCalibration.requestChars(configOf("gemini"), enforced))
                .isGreaterThan(ModelTokenCalibration.requestChars(configOf("gemini"), plain) + 2_000);
        assertThat(ModelTokenCalibration.requestChars(configOf("claude"), enforced))
                .isGreaterThan(ModelTokenCalibration.requestChars(configOf("claude"), plain) + 2_000);
    }

    @Test
    @DisplayName("창 경계에서 정확히 센 값에도 RF schema 몫을 얹는다 — 세지 않는다고 실측된 provider 만 빼고")
    void exactCountAddsSchemaShareUnlessMeasuredUncounted() {
        // 세기 API 는 schema 없이 센다: 15000 이면 창 20000 에 설정 출력 4096 이 그대로 들어가지만,
        // schema 2000여 자(≈1100토큰)를 얹으면 들어가지 않는다
        LlmRequest enforced = enforcedRequestOfChars(30_000);

        assertThat(calibration.capOutput(vllmServer(), enforced, new FakeProbe(20_000, 15_000))).isNull();
        assertThat(calibration.capOutput(configOf("gemini"), enforced, new FakeProbe(20_000, 15_000)))
                .isNotNull().isLessThan(4_096);
        assertThat(calibration.capOutput(configOf("claude"), enforced, new FakeProbe(20_000, 15_000)))
                .isNotNull().isLessThan(4_096);
        assertThat(calibration.capOutput(configOf("gemini"), requestOfChars(30_000), new FakeProbe(20_000, 15_000)))
                .isNull();
    }

    @Test
    @DisplayName("세지 않는다고 실측된 provider 의 RF 호출은 schema 없이 비율을 배운다")
    void uncountedProviderLearnsRatioWithoutSchema() {
        LlmConfig cfg = vllmServer();
        // 4000자가 2000토큰 — schema 2000자가 섞였으면 3자/토큰 이상으로 잘못 배운다
        calibration.observe(cfg, enforcedRequestOfChars(4_000), 2_000);

        assertThat(calibration.charsPerToken(cfg).getAsDouble()).isEqualTo(2.0);
    }

    @Test
    @DisplayName("미측정 provider 의 RF 호출은 비율 표본이 되지 않는다")
    void unmeasuredProviderSkipsEnforcedSamples() {
        LlmConfig cfg = configOf("gpt");
        calibration.observe(cfg, enforcedRequestOfChars(4_000), 2_000);
        assertThat(calibration.charsPerToken(cfg)).isEmpty();

        calibration.observe(cfg, requestOfChars(4_000), 2_000);
        assertThat(calibration.charsPerToken(cfg).getAsDouble()).isEqualTo(2.0);
    }

    @Test
    @DisplayName("vllm 이름이라도 모델 목록이 vLLM 서버라고 하지 않은 backend 는 미측정이다")
    void vllmLabelAloneIsUnmeasured() {
        LlmConfig gateway = configOf("vllm");
        ModelOwners.record(gateway, Optional.of("google"));
        calibration.observe(gateway, enforcedRequestOfChars(4_000), 2_000);
        assertThat(calibration.charsPerToken(gateway)).isEmpty();
        assertThat(ModelTokenCalibration.requestChars(gateway, enforcedRequestOfChars(1_000)))
                .isGreaterThan(ModelTokenCalibration.requestChars(gateway, requestOfChars(1_000)) + 2_000);

        LlmConfig unlisted = configOf("vllm");
        calibration.observe(unlisted, enforcedRequestOfChars(4_000), 2_000);
        assertThat(calibration.charsPerToken(unlisted)).isEmpty();
    }
}
