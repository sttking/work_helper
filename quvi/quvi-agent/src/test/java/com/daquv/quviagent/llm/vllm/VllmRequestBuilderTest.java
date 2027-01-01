package com.daquv.quviagent.llm.vllm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.llm.common.BodyOverrides;
import com.daquv.quviagent.llm.common.ModelRoots;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — vLLM(OpenAI 호환) 요청 wire 포맷
 *
 * Rule: LLM-A5, LLM-A8, LLM-C4, LLM-I23, LLM-I29
 */
public class VllmRequestBuilderTest {

    private final VllmRequestBuilder builder = new VllmRequestBuilder(new ObjectMapper());

    private LlmConfig config() {
        return LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName("qwen").modelType("vllm").temperature(0.1).maxTokens(1024).build();
    }

    @Test
    public void imagePartGoesOutAsDataUrlImageBlock() throws Exception {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("hello"),
                ImagePart.ofBytes("image/png", new byte[]{1, 2, 3, 4})));
        LlmRequest request = LlmRequest.builder().messages(List.of(msg)).build();

        Map<String, Object> body = builder.buildStructuredRequest(config(), request);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) body.get("messages")).get(0).get("content");
        assertThat(content.get(0)).containsEntry("type", "text").containsEntry("text", "hello");
        assertThat(content.get(1)).containsEntry("type", "image_url")
                .containsEntry("image_url", Map.of("url", "data:image/png;base64,AQIDBA=="));
    }

    @Test
    public void effortNoneTurnsThinkingOffEvenWhenThinkingBudgetIsSet() throws Exception {
        LlmConfig cfg = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName("qwen").modelType("vllm")
                .temperature(0.1).maxTokens(1024).thinkingBudget(1024).effortLevel("none").build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        Map<String, Object> body = builder.buildStructuredRequest(cfg, request);

        assertThat(body).containsEntry("reasoning_effort", "none")
                .containsEntry("chat_template_kwargs", Map.of("enable_thinking", false, "thinking", false))
                .containsEntry("temperature", 0.1);
    }

    private Map<String, Object> body(String modelType, String modelName, String effort, int thinkingBudget) throws Exception {
        LlmConfig cfg = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName(modelName).modelType(modelType)
                .temperature(0.1).maxTokens(1024).thinkingBudget(thinkingBudget).effortLevel(effort).build();
        return builder.buildStructuredRequest(cfg, LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build());
    }

    @SuppressWarnings("unchecked")
    private static String kwargs(Map<String, Object> body) {
        Map<String, Object> kwargs = (Map<String, Object>) body.getOrDefault("chat_template_kwargs", Map.of());
        return new TreeMap<>(kwargs).entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(","));
    }

    // 같은 설정이 계열마다 다른 필드·값으로 나가야 운영자가 고른 수준이 닿는다. 끔은 effort none 또는 effort 없이 thinking budget 0(기본값).
    // 템플릿이 모르는 effort 값은 400, 템플릿과 parser 가 다르게 읽는 스위치는 추론문 누출이라 칸마다 그 모델이 받는 값이어야 한다.
    @ParameterizedTest(name = "{0} effort={1} budget={2}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            # 모델 이름                      | effort | budget | reasoning_effort | chat_template_kwargs
            openai/gpt-oss-120b              | -      | 0      | low     | ''
            gpt-oss-120b                     | none   | 1024   | low     | ''
            gpt-oss-120b                     | high   | 0      | high    | ''
            zai-org/GLM-5.3-Flash            | -      | 0      | low     | ''
            glm-5.3-flash                    | medium | 0      | high    | ''
            glm-5.2                          | low    | 0      | high    | enable_thinking=true,thinking=true
            zai-org/GLM-5.1                  | -      | 0      | -       | enable_thinking=false,thinking=false
            glm-4.5-air                      | -      | 0      | -       | enable_thinking=false,thinking=false
            Qwen/Qwen3.8-27B                 | high   | 0      | xhigh   | enable_thinking=true,thinking=true
            Qwen/Qwen3-32B                   | low    | 0      | low     | enable_thinking=true,thinking=true
            Qwen/Qwen3-235B-A22B-Thinking-2507 | none | 0      | -       | ''
            moonshotai/Kimi-K2-Thinking      | -      | 0      | -       | ''
            moonshotai/Kimi-K2.6             | -      | 0      | -       | enable_thinking=false,thinking=false
            deepseek-ai/DeepSeek-V3.1        | -      | 1024   | -       | enable_thinking=true,thinking=true
            deepseek-ai/DeepSeek-V4-Flash    | medium | 0      | high    | ''
            moonshotai/Kimi-K3               | -      | 0      | none    | ''
            mistral-small-4                  | low    | 0      | high    | ''
            upstage/Solar-Open-100B          | -      | 0      | low     | ''
            solar-open2-250b                 | medium | 0      | high    | ''
            solar-pro4                       | -      | 0      | -       | ''
            solar-4-pro                      | low    | 0      | low     | ''
            MiniMaxAI/MiniMax-M3             | -      | 0      | -       | thinking_mode=disabled
            kakaocorp/kanana-2-3b-instruct   | low    | 0      | -       | thinking_mode=think
            kakaocorp/kanana-2-30b-a3b-thinking-2601 | - | 0   | -       | ''
            naver-hyperclovax/HyperCLOVAX-SEED-Think-14B | - | 0 | -   | skip_reasoning=true
            CohereLabs/command-a-reasoning-08-2025 | - | 0     | -       | reasoning=false
            LGAI-EXAONE/K-EXAONE-236B-A23B   | -      | 0      | -       | enable_thinking=false,thinking=false
            LGAI-EXAONE/EXAONE-4.0-32B       | high   | 0      | high    | enable_thinking=true,thinking=true
            skt/A.X-K1                       | -      | -1     | -       | ''
            tencent/Hy3                      | medium | 0      | high    | ''
            tencent/Hy3                      | -      | 0      | -       | ''
            tencent/Hy4-preview              | -      | 0      | -       | reasoning_effort=no_think
            nvidia/NVIDIA-Nemotron-Nano-9B-v2 | -     | 0      | -       | ''
            Qwen/Qwen4-35B-A3B-FP8           | -      | 0      | -       | reasoning_effort=off
            qwen-4-35b                       | none   | 1024   | -       | reasoning_effort=off
            Qwen/Qwen4-35B-A3B-FP8           | low    | 0      | -       | reasoning_effort=low
            Qwen/Qwen4-35B-A3B-FP8           | medium | 0      | -       | reasoning_effort=high
            Qwen/Qwen4-35B-A3B-FP8           | high   | 0      | -       | reasoning_effort=xhigh
            Qwen/Qwen4-35B-A3B-FP8           | -      | 1024   | -       | reasoning_effort=high
            Qwen/Qwen4-35B-A3B-FP8           | -      | -1     | -       | ''
            """)
    void reasoningLevelGoesOutInTheFieldsTheModelFamilyReads(String modelName, String effort, int budget,
                                                              String reasoningEffort, String chatTemplateKwargs) throws Exception {
        Map<String, Object> body = body("vllm", modelName, effort, budget);

        assertThat(body.get("reasoning_effort")).isEqualTo(reasoningEffort);
        assertThat(kwargs(body)).isEqualTo(chatTemplateKwargs);
    }

    @Test
    public void vertexKeepsOnlyTheTemplateSwitchEvenForAFamilyModelName() throws Exception {
        assertThat(body("vertex", "openai/gpt-oss-120b-maas", null, 0))
                .doesNotContainKey("reasoning_effort")
                .containsEntry("chat_template_kwargs", Map.of("enable_thinking", false));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> messages(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("messages");
    }

    // 요청 필드로는 끌 수 없는 모델 — 끔은 프롬프트 플래그로만 닿는다. 질문 플래그는 앞선 턴에도 붙여야 다음 요청의 앞머리가 그대로다
    @Test
    public void promptFlagModelsAreTurnedOffInThePrompt() throws Exception {
        LlmRequest twoTurns = LlmRequest.builder().systemPrompt("sys")
                .messages(List.of(LlmMessage.user("q1"), LlmMessage.assistant("a1"), LlmMessage.user("q2"))).build();
        LlmConfig nemotron = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName("nvidia/NVIDIA-Nemotron-Nano-9B-v2")
                .modelType("vllm").temperature(0.1).maxTokens(1024).build();
        LlmConfig hunyuan = nemotron.toBuilder().modelName("tencent/Hunyuan-A13B-Instruct").build();

        assertThat(messages(builder.buildStructuredRequest(nemotron, twoTurns)).get(0))
                .containsEntry("role", "system").containsEntry("content", "/no_think\nsys");
        assertThat(messages(builder.buildStructuredRequest(hunyuan, twoTurns)))
                .filteredOn(m -> "user".equals(m.get("role")))
                .extracting(m -> m.get("content")).containsExactly("/no_think q1", "/no_think q2");
        assertThat(messages(builder.buildStructuredRequest(hunyuan.toBuilder().effortLevel("low").build(), twoTurns)))
                .filteredOn(m -> "user".equals(m.get("role")))
                .extracting(m -> m.get("content")).containsExactly("q1", "q2");
    }

    // 추론 중 제품 기본 temperature(0.1)는 되풀이로 출력 상한을 태운다 — 아무 층도 정하지 않았을 때만 빼서 모델 권장값에 맡기고, 정한 값은 그대로 보낸다
    @Test
    public void productDefaultTemperatureIsLeftToTheModelOnlyWhileItReasons() throws Exception {
        LlmConfig qwen = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName("Qwen/Qwen3-32B")
                .modelType("vllm").temperature(0.1).temperatureDefaulted(true).maxTokens(1024).build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        assertThat(builder.buildStructuredRequest(qwen.toBuilder().effortLevel("low").build(), request)).doesNotContainKey("temperature");
        assertThat(builder.buildStructuredRequest(qwen, request)).containsEntry("temperature", 0.1);
        assertThat(builder.buildStructuredRequest(qwen.toBuilder().modelName("gpt-oss-120b").build(), request))
                .doesNotContainKey("temperature");
        assertThat(builder.buildStructuredRequest(qwen.toBuilder().effortLevel("low").temperatureDefaulted(false).build(), request))
                .containsEntry("temperature", 0.1);
        assertThat(builder.buildStructuredRequest(qwen.toBuilder().modelType("vertex").effortLevel("low").build(), request))
                .containsEntry("temperature", 0.1);
    }

    // Qwen4 는 끔의 권장 sampling(0.7·0.8·20·presence 1.5)이 추론할 때와 달라 서버 기본에 맡길 수 없다 — 정한 칸은 그대로 둔다
    @Test
    public void qwen4WithThinkingOffGetsTheModelsNonThinkingSamplingWhereNoLayerSetIt() throws Exception {
        LlmConfig qwen4 = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName("Qwen/Qwen4-35B-A3B-FP8")
                .modelType("vllm").temperature(0.1).temperatureDefaulted(true).maxTokens(1024).build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        assertThat(builder.buildStructuredRequest(qwen4, request)).containsEntry("temperature", 0.7)
                .containsEntry("top_p", 0.8).containsEntry("top_k", 20).containsEntry("presence_penalty", 1.5);
        assertThat(builder.buildStructuredRequest(qwen4.toBuilder().temperature(0.3).temperatureDefaulted(false).topP(0.9).build(),
                request)).containsEntry("temperature", 0.3).containsEntry("top_p", 0.9).containsEntry("top_k", 20);
        // 아무것도 싣지 않으면 모델 기본(high)으로 추론한다
        assertThat(builder.buildStructuredRequest(qwen4.toBuilder().thinkingBudget(-1).build(), request))
                .doesNotContainKeys("temperature", "top_p", "top_k", "presence_penalty");
        assertThat(builder.buildStructuredRequest(qwen4.toBuilder().effortLevel("low").build(), request))
                .doesNotContainKeys("temperature", "presence_penalty");
    }

    // 모델 기본이 켬인 계열은 아무것도 싣지 않아도 추론한다 — 그때도 제품 기본 temperature 를 빼야 되풀이로 출력 상한을 태우지 않는다
    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "upstage/Solar-Open-100B", "tencent/Hy4-preview", "deepseek-ai/DeepSeek-V4-Flash", "moonshotai/Kimi-K3",
            "nvidia/NVIDIA-Nemotron-Nano-9B-v2", "tencent/Hunyuan-A13B-Instruct"
    })
    void aFamilyOnByDefaultReasonsWhenNothingIsSent(String modelName) throws Exception {
        LlmConfig cfg = LlmConfig.builder().url("http://vllm:8000/v1/chat/completions").modelName(modelName)
                .modelType("vllm").temperature(0.1).temperatureDefaulted(true).maxTokens(1024).thinkingBudget(-1).build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        assertThat(builder.buildStructuredRequest(cfg, request)).doesNotContainKey("temperature");
        assertThat(builder.buildStructuredRequest(cfg.toBuilder().effortLevel("none").build(), request))
                .containsEntry("temperature", 0.1);
    }

    @Test
    public void reasoningTokenCountIsRead() throws Exception {
        String body = """
                {"choices":[{"finish_reason":"stop","index":0,"message":{"role":"assistant","content":"ok"}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":30,"total_tokens":40,"completion_tokens_details":{"reasoning_tokens":25}}}
                """;
        ObjectMapper om = new ObjectMapper();
        assertThat(new VllmResponseParser(om).parseStructured(om.readValue(body, VllmResponseDto.class), body)
                .getUsage().getReasoningTokens()).isEqualTo(25);
    }

    // 서빙 이름이 계열을 감추면 목록 조회가 담아 둔 원 모델 경로로 계열을 읽는다 — 이름이 계열을 말하면 이름이 이긴다
    @Test
    public void aServedNameThatHidesTheFamilyIsReadThroughTheRecordedRoot() throws Exception {
        LlmConfig hidden = LlmConfig.builder().url("http://root-test-1:8000/v1/chat/completions").modelName("llm")
                .modelType("vllm").temperature(0.1).maxTokens(1024).build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        assertThat(builder.buildStructuredRequest(hidden, request)).doesNotContainKey("reasoning_effort");

        ModelRoots.record(hidden, Optional.of("/models/openai/gpt-oss-120b"));
        assertThat(builder.buildStructuredRequest(hidden, request))
                .containsEntry("reasoning_effort", "low").doesNotContainKey("chat_template_kwargs");

        LlmConfig named = hidden.toBuilder().url("http://root-test-2:8000/v1/chat/completions").modelName("glm-5.3-flash").build();
        ModelRoots.record(named, Optional.of("openai/gpt-oss-120b"));
        assertThat(builder.buildStructuredRequest(named.toBuilder().effortLevel("medium").build(), request))
                .containsEntry("reasoning_effort", "high");
    }

    @Test
    public void vllmXargsGoOutAsTheyAreAndTheOperatorCanDropThem() throws Exception {
        LlmRequest request = LlmRequest.ofUser("hi");
        request.setVllmXargs(Map.of("quvi_value_penalty", "{\"v\":1}"));

        assertThat(builder.buildStructuredRequest(config(), request))
                .containsEntry("vllm_xargs", Map.of("quvi_value_penalty", "{\"v\":1}"));
        assertThat(builder.buildStructuredRequest(config(), LlmRequest.ofUser("hi"))).doesNotContainKey("vllm_xargs");

        Map<String, Object> drop = new HashMap<>();
        drop.put("vllm_xargs", null);
        LlmConfig dropping = config().toBuilder().bodyOverrides(drop).build();
        assertThat(BodyOverrides.apply(builder.buildStructuredRequest(dropping, request), dropping))
                .doesNotContainKey("vllm_xargs");
    }

    @Test
    public void topPAndTopKAreLeftOutUntilALayerSetsThem() throws Exception {
        Map<String, Object> body = builder.buildStructuredRequest(config(),
                LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build());

        assertThat(body).doesNotContainKeys("top_p", "top_k");
    }

    @Test
    public void topPAndTopKGoOutAsSetEachOnItsOwn() throws Exception {
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("q"))).build();

        assertThat(builder.buildStructuredRequest(config().toBuilder().topP(0.8).topK(20).build(), request))
                .containsEntry("top_p", 0.8).containsEntry("top_k", 20);
        assertThat(builder.buildStructuredRequest(config().toBuilder().topK(20).build(), request))
                .containsEntry("top_k", 20).doesNotContainKey("top_p");
    }

    /** incident 2026-12 (#11422): a blank output limit is not filled in — the OpenAI-compatible body has no max_tokens. */
    @Test
    public void aBlankOutputLimitLeavesMaxTokensOut() throws Exception {
        LlmConfig blank = config().toBuilder().maxTokens(null).build();

        assertThat(builder.buildStructuredRequest(blank, LlmRequest.ofUser("hi")))
                .doesNotContainKeys("max_tokens", "max_completion_tokens");
    }
}
