package com.daquv.quviagent.llm.vllm;

import java.util.Map;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.EffortLevel;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.common.OpenAiChatRequestBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;

@Slf4j
public class VllmRequestBuilder {

    // 오픈 모델은 추론 중에도 temperature 를 받으므로 effort 가 temperature 를 대신하지 않는다 — effort 는 아래에서 따로 싣는다.
    private static final OpenAiChatRequestBuilder.Flavor FLAVOR = new OpenAiChatRequestBuilder.Flavor(
            "vllm", "max_tokens", false);

    private final ObjectMapper objectMapper;

    public VllmRequestBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request) throws Exception {
        return buildStructuredRequest(llmConfig, request, false);
    }

    public Map<String, Object> buildStructuredRequest(LlmConfig llmConfig, LlmRequest request, boolean stream) throws Exception {
        Map<String, Object> requestBody = OpenAiChatRequestBuilder.build(objectMapper, llmConfig, request, stream, FLAVOR);

        // effort 가 있으면 thinkingBudget 보다 우선한다. 어떤 필드에 싣는지는 모델 계열이 정한다
        VllmReasoningFamily family = VllmReasoningFamily.of(llmConfig);
        EffortLevel effort = EffortLevel.fromString(llmConfig.getEffortLevel());
        family.apply(requestBody, effort, llmConfig.getThinkingBudget());
        // 추론 중 greedy 에 가까운 제품 기본 temperature 는 같은 말 되풀이로 출력 상한을 태운다(Qwen3 는 thinking 에서 greedy 금지) —
        // 아무 층도 정하지 않았으면 싣지 않아 서버가 모델 권장값(generation_config)을 쓰게 한다
        if (llmConfig.isTemperatureDefaulted() && family.reasons(effort, llmConfig.getThinkingBudget())) {
            requestBody.remove("temperature");
        }
        // 끔의 권장값이 추론할 때와 다른 계열 — 어느 층도 정하지 않은 칸만 채운다
        Map<String, Object> samplingWhenOff = family.samplingWhenOff(effort, llmConfig.getThinkingBudget());
        if (!samplingWhenOff.isEmpty()) {
            if (llmConfig.isTemperatureDefaulted()) {
                requestBody.remove("temperature");
            }
            samplingWhenOff.forEach(requestBody::putIfAbsent);
        }
        // 운영자 body 조정(BodyOverrides)보다 먼저 싣는다 — 운영자가 이 필드를 null 로 두면 빠지고, 값을 주면 그 값이 이긴다.
        if (request.getVllmXargs() != null && !request.getVllmXargs().isEmpty()) {
            requestBody.put("vllm_xargs", request.getVllmXargs());
        }
        log.debug("vLLM reasoning control ({}): reasoning_effort={}, chat_template_kwargs={}",
                family, requestBody.get("reasoning_effort"), requestBody.get("chat_template_kwargs"));
        return requestBody;
    }
}
