package com.daquv.quviagent.llm.config;

import java.util.Map;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.auth.RequestCredential;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class NodeLlmConfigFactory {

    private NodeLlmConfigFactory() {
    }

    /**
     * node 조정과 개인 조정을 base 위에 얹는다. 겹치면 <b>node 가 이긴다</b> — 운영자가 그 node 에 따로 정한 항목은
     * 그 node 의 일에 맞춘 값이라(가벼운 라우팅의 낮은 생각 수준 같은) 사람의 선택이 덮지 않고, 운영자가 안 정한 항목만
     * 사람을 따른다. 개인 조정은 base 에 실려 다니고 여기서 node 마다 접힌다.
     */
    public static LlmConfig mergeConfig(LlmConfig base, LlmOverride nodeOverride) {
        LlmOverride override = effectiveOverride(base, nodeOverride);
        if (override == null || !override.hasAnyOverride()) {
            return base;
        }

        String modelName = override.getModelName() != null
                ? override.getModelName() : base.getModelName();
        String modelType = override.getModelType() != null
                ? override.getModelType() : base.getModelType();
        // url 은 override.url 이 있으면 항상 우선. modelType 을 다른 provider 로 바꿔도 endpoint 는 앞 provider 의 것이라
        // 바꾼 층이 직접 지정해야 한다.
        // node 가 모델 칸을 하나라도 정하면 사람의 모델 묶음은 결과에 없으므로(effectiveOverride) 그 층은 걷지 않는다.
        requireEndpointWithProviderSwitch(base,
                setsModel(nodeOverride) ? null : base.getPersonalOverride(), nodeOverride);
        String url = override.getUrl() != null
                ? override.getUrl() : base.getUrlSpec();
        double temperature = override.getTemperature() != null
                ? override.getTemperature() : base.getTemperature();
        Integer maxTokens = override.getMaxTokens() != null
                ? override.getMaxTokens() : base.getMaxTokens();
        Double topP = override.getTopP() != null ? override.getTopP() : base.getTopP();
        Integer topK = override.getTopK() != null ? override.getTopK() : base.getTopK();
        int thinkingBudget = override.getThinkingBudget() != null
                ? override.getThinkingBudget() : base.getThinkingBudget();
        String verbosity = override.getVerbosity() != null
                ? override.getVerbosity() : base.getVerbosity();
        String effort = override.getEffort() != null
                ? override.getEffort() : base.getEffortLevel();
        Boolean parallelToolCalls = override.getParallelToolCalls() != null
                ? override.getParallelToolCalls() : base.getParallelToolCalls();
        // context window 는 전역(Setting) 값만 사용 — node 단위 override 없음. base 값 그대로 통과
        // (모델이 node 별로 달라도 ContextWindowResolver 가 이 값을 자동 조회값보다 먼저 쓴다).
        Integer contextWindowTokens = base.getContextWindowTokens();

        String apiKey = base.getApiKey();
        String jsonKeyFile = base.getJsonKeyFile();
        boolean applicationDefaultCredentials = base.isApplicationDefaultCredentials();
        String googleCloudProject = base.getGoogleCloudProject();
        String vertexLocation = base.getVertexLocation();
        // header·body 조정은 provider 의 자격에 딸려 있어, provider 가 바뀌면 자격증명과 함께 비운다
        Map<String, String> customHeaders = base.getAllCustomHeaders();
        Map<String, Object> bodyOverrides = base.getBodyOverrides();
        RequestCredential requestCredential = base.getRequestCredential();
        if (override.getModelType() != null
                && !override.getModelType().equalsIgnoreCase(base.getModelType())) {
            // 자격은 공급자에 딸려 있다 — 다른 provider 로 바뀌면 앞 provider 의 키·서비스 계정·리전·header(대개 그쪽 gateway 키)·
            // 토큰·서명을 들고 가지 않고, 자격증명 없음으로 나가 그 provider 가 거절하게 둔다
            apiKey = "";
            jsonKeyFile = "";
            applicationDefaultCredentials = false;
            googleCloudProject = "";
            vertexLocation = "";
            customHeaders = Map.of();
            bodyOverrides = Map.of();
            requestCredential = null;
        }

        // override 계산값 + base 유지값(streaming)을 명시 조합.
        return LlmConfig.builder()
                .url(url).modelName(modelName).modelType(modelType)
                .temperature(temperature)
                .temperatureDefaulted(override.getTemperature() == null && base.isTemperatureDefaulted())
                .maxTokens(maxTokens).topP(topP).topK(topK)
                .thinkingBudget(thinkingBudget).verbosity(verbosity).effortLevel(effort)
                .apiKey(apiKey).jsonKeyFile(jsonKeyFile)
                .applicationDefaultCredentials(applicationDefaultCredentials).googleCloudProject(googleCloudProject)
                .customHeaders(customHeaders).bodyOverrides(bodyOverrides)
                .streamingDefault(base.isStreamingDefault())
                .parallelToolCalls(parallelToolCalls).vertexLocation(vertexLocation)
                .contextWindowTokens(contextWindowTokens)
                .personalOverride(base.getPersonalOverride())
                .requestCredential(requestCredential)
                .build();
    }

    // provider 를 바꾼 층이 url 을 안 가져오면 앞 층의 주소가 새 provider 의 wire 로 정규화돼 나간다
    // (vllm 호스트에 …/v1/responses → 404). 병합 결과만 봐서는 url 이 어느 층에서 왔는지 모르므로 층을 순서대로 걷는다 —
    // 바꾼 층이나 그 뒤 층이 url 을 주면 통과. managed vertex 는 url 을 쓰지 않고 location 으로 조립하므로 제외.
    private static void requireEndpointWithProviderSwitch(LlmConfig base, LlmOverride... layers) {
        String provider = base.getModelType();
        String switchedFrom = null;
        boolean endpointBrought = true;
        for (LlmOverride layer : layers) {
            if (layer == null) {
                continue;
            }
            if (layer.getModelType() != null && !layer.getModelType().equalsIgnoreCase(provider)) {
                switchedFrom = provider;
                provider = layer.getModelType();
                endpointBrought = layer.getUrl() != null;
            } else if (layer.getUrl() != null) {
                endpointBrought = true;
            }
        }
        if (!endpointBrought && !"vertex".equalsIgnoreCase(provider)) {
            throw new IllegalStateException("LLM 조정이 provider 를 " + switchedFrom + " → " + provider
                    + " 로 바꾸면서 url 을 주지 않았습니다 — 앞 provider 의 주소로는 보내지 않습니다. "
                    + "provider 를 바꾼 조정에 url 을 함께 지정하세요");
        }
    }

    /** node 조정이 base 의 개인 조정 위에 얹힌 최종 묶음. 둘 다 없으면 null. */
    private static LlmOverride effectiveOverride(LlmConfig base, LlmOverride nodeOverride) {
        LlmOverride personal = base == null ? null : base.getPersonalOverride();
        if (personal == null || !personal.hasAnyOverride()) {
            return nodeOverride;
        }
        if (nodeOverride == null || !nodeOverride.hasAnyOverride()) {
            return personal;
        }
        LlmOverride merged = nodeOverride.layeredOver(personal);
        // 모델은 공급자·주소·이름 셋이 한 묶음이다 — node 가 하나라도 정했으면 사람의 모델 칸은 하나도 섞지 않는다.
        // 항목마다 따로 고르면 node 의 모델 이름이 사람이 고른 다른 공급자의 주소로 나간다.
        if (setsModel(nodeOverride)) {
            merged.setModelType(nodeOverride.getModelType());
            merged.setUrl(nodeOverride.getUrl());
            merged.setModelName(nodeOverride.getModelName());
        }
        return merged;
    }

    private static boolean setsModel(LlmOverride o) {
        return o != null && (o.getModelType() != null || o.getUrl() != null || o.getModelName() != null);
    }

    public static LlmClient resolveNodeLlmClient(LlmConfig base, LlmOverride override, LlmHttpTransport transport) {
        return new LlmClient(mergeConfig(base, override), transport);
    }

    public static String resolveModelName(LlmConfig base, LlmOverride nodeOverride) {
        LlmOverride override = effectiveOverride(base, nodeOverride);
        if (override != null && override.getModelName() != null) {
            return override.getModelName();
        }
        return base.getModelName();
    }
}
