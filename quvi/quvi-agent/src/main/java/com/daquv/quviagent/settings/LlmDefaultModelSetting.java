package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 배포의 기본 LLM 모델 — 등록한 모델 가운데 사람이 아무것도 고르지 않았을 때 답하는 것. 줄이 없으면 먼저 등록한 모델이다. */
@Service
public class LlmDefaultModelSetting {

    static final String KEY = "llm.defaultModel";

    private final DeploymentSettingRepository settings;

    LlmDefaultModelSetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Optional<String> get() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().map(DeploymentSetting::getSettingValue);
    }

    /** @param modelId null 이면 줄을 지운다 */
    @Transactional
    public void change(String actor, String modelId) {
        if (modelId == null) {
            settings.deleteById(KEY);
            return;
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(KEY).settingValue(modelId).updatedBy(actor)
                    .updatedAt(at).build());
        } else {
            row.change(modelId, actor, at);
            settings.save(row);
        }
    }
}
