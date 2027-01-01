package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 개인 컨텍스트 설정 — 이 배포의 사람들이 자기 memory·skill 을 쓰는가. 배포 전체에 하나이고, 저장한 값이 없으면 쓴다. */
@Service
public class PersonalContextSetting {

    static final String KEY = "personalContext.enabled";

    private final DeploymentSettingRepository settings;

    PersonalContextSetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public boolean enabled() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream()
                .noneMatch(row -> "false".equals(row.getSettingValue()));
    }

    @Transactional
    public void change(String actor, boolean enabled) {
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        String value = String.valueOf(enabled);
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(KEY).settingValue(value).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(value, actor, at);
        }
        settings.save(row);
    }
}
