package com.daquv.quviagent.llmsetting;

import java.util.List;
import java.util.Optional;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.gemini.GeminiUrls;

/** 기동 때 한 번 — 지난 at-rest 키로 봉인한 공급자 자격을 다시 봉인하고, 주소에 다른 모델이 적힌 Gemini 등록을 로그로 알린다. */
@Slf4j
@Component
class LlmRegistryStartup implements ApplicationRunner {

    private final LlmRegistry registry;

    LlmRegistryStartup(LlmRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int moved = registry.resealAll();
            if (moved > 0) {
                log.info("[at-rest] {} LLM provider credential(s) moved to the current key", moved);
            }
        } catch (RuntimeException e) {
            // 다시 봉인하지 못해도 기동은 막지 않는다 — 지난 키로 열린다.
            log.warn("[llm] 기동 때 LLM 자격을 다시 봉인하지 못했다: {}", e.getClass().getSimpleName());
        }
        warnOfModelsWrittenInAddresses();
    }

    // 예전에는 주소에 적힌 모델이 답했다. 이제 등록한 이름을 부르므로 이런 등록은 답하는 모델이 바뀐다 — 고칠지는 사람이 정한다.
    private void warnOfModelsWrittenInAddresses() {
        for (RegisteredModel model : registry.current().models()) {
            for (String written : modelsWrittenInAddress(model)) {
                log.warn("[llm] Gemini 모델 '{}' 은 등록한 이름 {} 으로 부른다 — 공급자 '{}' 의 주소에 적힌 {} 은 쓰지 않는다",
                        model.name(), model.modelName(), model.provider().name(), written);
            }
        }
    }

    /** @return 이 모델의 API key 연결 주소에 적힌, 등록한 이름과 다른 모델. 없으면 빈 목록 */
    static List<String> modelsWrittenInAddress(RegisteredModel model) {
        if (!"gemini".equals(model.provider().modelType())) {
            return List.of();
        }
        try {
            LlmConfig config = LlmModels.configOf(model);
            if (config == null || config.getAuthType() != LlmConfig.AuthType.API_KEY) {
                return List.of();
            }
            return EndpointCandidates.parse(config.getUrlSpec()).stream().map(GeminiUrls::writtenModel)
                    .flatMap(Optional::stream).filter(written -> !written.equals(model.modelName())).distinct().toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}
