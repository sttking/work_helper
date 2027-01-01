package com.daquv.quviagent.llm.config;

import java.util.Map;

import com.daquv.quviagent.llm.auth.RequestCredential;
import com.daquv.quviagent.llm.config.LlmCredentialsLoader.LlmCredentials;

import lombok.extern.slf4j.Slf4j;

/**
 * LLM 설정({@link LlmSettings})과 등록한 공급자의 자격으로 LlmConfig를 만드는 유틸리티.
 *
 * LlmClient 인스턴스화는 이 클래스에서 하지 않는다 —
 * 모든 LlmClient 생성은 {@link NodeLlmConfigFactory#resolveNodeLlmClient}로 단일화되어
 * AgentStep 컨텍스트(stepConfig)와 함께 일어난다.
 */
@Slf4j
public final class LlmConfigFactory {

    private LlmConfigFactory() {
    }

    /**
     * 자격은 부르는 쪽이 준다 — 배포가 등록한 공급자의 자격이다. 파일에서는 읽지 않는다.
     *
     * @param credentials null 이면 자격이 없는 것 — 인증이 필요 없는 provider(vllm)만 config 가 선다
     * @return LLM 설정이 없거나 쓸 자격이 없으면 {@code null}
     */
    public static LlmConfig createLLMConfig(LlmSettings setting, LlmCredentials credentials,
                                            LlmOverride personalOverride) {
        if (setting == null) {
            return null;
        }

        String llmModelName = setting.getLlmModelName();
        if (llmModelName == null || llmModelName.isBlank()) {
            return null;
        }

        String modelType = setting.getLlmModelType();
        String apiKey = "";
        String jsonKeyFile = "";
        boolean applicationDefaultCredentials = false;
        String googleCloudProject = "";

        // vertex(managed) 전용 — credentials에서 Vertex 리전을 가져옴 (vertex-endpoint는 url 사용)
        String vertexLocation = "";
        Map<String, String> customHeaders = Map.of();
        Map<String, Object> bodyOverrides = Map.of();
        RequestCredential requestCredential = null;

        if (credentials != null) {
            vertexLocation = credentials.getVertexLocation();
            customHeaders = credentials.getHeaders();
            bodyOverrides = credentials.getBody();

            // LlmCredentialsLoader.fromEntry 는 type 에 따라 apiKey·jsonKeyFile·요청 인증 중 하나만 채운다
            if (!credentials.getJsonKeyFile().isEmpty()) {
                jsonKeyFile = credentials.getJsonKeyFile();
                log.debug("LLM 인증 정보 로드 완료 - modelType: {}, AuthType: SERVICE_ACCOUNT, jsonKeyFile: {}",
                        modelType, jsonKeyFile);
            } else if (credentials.isApplicationDefaultCredentials()) {
                applicationDefaultCredentials = true;
                googleCloudProject = credentials.getGoogleCloudProject();
                log.debug("LLM 인증 정보 로드 완료 - modelType: {}, AuthType: ADC, project: {}", modelType, googleCloudProject);
            } else if (!credentials.getApiKey().isEmpty()) {
                apiKey = credentials.getApiKey();
                log.debug("LLM 인증 정보 로드 완료 - modelType: {}, AuthType: API_KEY, apiKey 길이: {}",
                        modelType, apiKey.length());
            } else if (credentials.getRequestCredential() != null) {
                requestCredential = credentials.getRequestCredential();
                log.debug("LLM 인증 정보 로드 완료 - modelType: {}, 요청 인증: {}", modelType, requestCredential);
            } else if ("vllm".equalsIgnoreCase(modelType)) {
                log.debug("VLLM은 인증이 불필요합니다.");
            } else {
                log.error("LLM 인증 정보가 비어있습니다. modelType: {}. 등록한 공급자의 자격을 확인하세요.", modelType);
                return null;
            }
        } else if (!"vllm".equalsIgnoreCase(modelType)) {
            // 로드 실패를 빈 키로 흘려보내면 config 는 만들어지고 호출마다 401 로 실패한다 — 항목이 빈 경우와 같이 막는다
            log.error("LLM 인증 정보를 읽지 못했습니다. modelType: {}. 공급자에 자격이 등록돼 있는지 확인하세요.", modelType);
            return null;
        }

        // URL 검증 로직
        // - SERVICE_ACCOUNT (jsonKeyFile)·ADC: llmUrl 불필요 (Vertex AI URL 자동 조립)
        // - API_KEY (apiKey): llmUrl 필수 (Generative Language API endpoint)
        String llmUrl = setting.getLlmUrl();
        boolean hasJsonKeyFile = jsonKeyFile != null && !jsonKeyFile.isBlank();
        boolean hasApiKey = apiKey != null && !apiKey.isBlank();
        
        if (hasJsonKeyFile || applicationDefaultCredentials) {
            // SERVICE_ACCOUNT·ADC 방식: llmUrl 불필요
            if (llmUrl == null || llmUrl.isBlank()) {
                llmUrl = ""; // 빈 문자열로 설정 (사용되지 않음)
            }
            log.debug("SERVICE_ACCOUNT 방식 - llmUrl은 무시됩니다. (Vertex AI URL 자동 조립)");
        } else if (hasApiKey || requestCredential != null) {
            // API_KEY·요청 인증 방식: llmUrl 필수 (Azure·Bedrock 도 endpoint 를 조립하지 않는다)
            if (llmUrl == null || llmUrl.isBlank()) {
                log.error("API_KEY·요청 인증 방식을 사용하는데 llmUrl이 설정되지 않았습니다.");
                return null;
            }
            log.debug("API_KEY 방식 - llmUrl: {}", llmUrl);
        } else {
            // vllm 등 인증이 불필요한 프로바이더
            log.debug("인증 정보 없음 (modelType: {}) — 인증 불필요 프로바이더로 진행", modelType);
        }

        boolean streamingDefault = setting.getLlmStreaming() != null
                ? setting.getLlmStreaming() : LlmSettings.LLM_STREAMING;
        boolean parallelToolCalls = setting.getLlmParallelToolCalls() != null
                ? setting.getLlmParallelToolCalls() : LlmSettings.LLM_PARALLEL_TOOL_CALLS;

        return LlmConfig.builder()
                .url(llmUrl)
                .modelName(llmModelName)
                .modelType(modelType)
                .temperature(setting.getLlmTemperature() != null ? setting.getLlmTemperature() : LlmSettings.LLM_TEMPERATURE)
                .temperatureDefaulted(setting.getLlmTemperature() == null)
                .maxTokens(setting.getLlmMaxTokens())
                .topP(setting.getLlmTopP())
                .topK(setting.getLlmTopK())
                .thinkingBudget(setting.getLlmThinkingBudget() != null ? setting.getLlmThinkingBudget() : LlmSettings.LLM_THINKING_BUDGET)
                .verbosity(setting.getLlmVerbosity() != null ? setting.getLlmVerbosity() : LlmSettings.LLM_VERBOSITY)
                .effortLevel(setting.getLlmEffort() != null ? setting.getLlmEffort() : LlmSettings.LLM_EFFORT)
                .apiKey(apiKey)
                .jsonKeyFile(jsonKeyFile)
                .applicationDefaultCredentials(applicationDefaultCredentials)
                .googleCloudProject(googleCloudProject)
                .customHeaders(customHeaders)
                .bodyOverrides(bodyOverrides)
                .streamingDefault(streamingDefault)
                .parallelToolCalls(parallelToolCalls)
                .vertexLocation(vertexLocation)
                // context window 전역 override (LlmSettings.llmContextWindowTokens). null = 미지정 →
                // ContextWindowResolver 가 provider 자동 조회로 해석. 운영자가 설정 화면에서 입력하면 그 값이 우선.
                .contextWindowTokens(setting.getLlmContextWindowTokens())
                .personalOverride(personalOverride)
                .requestCredential(requestCredential)
                .build();
    }
}
