package com.daquv.quviagent.settings;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.transaction.annotation.Transactional;

/** 기본 모델의 provider 에서 한 가지 일에만 쓰는 모델의 이름 — 운영자가 고른다. 줄이 없으면 빈 글이고, 비면 그 기능이 없다. */
public abstract class NamedModelSetting implements Supplier<String> {

    private static final int MAX_NAME = 255;

    private final String key;
    private final DeploymentSettingRepository settings;

    NamedModelSetting(String key, DeploymentSettingRepository settings) {
        this.key = key;
        this.settings = settings;
    }

    /** 지금 고른 이름 — 읽을 때마다 DB 에서 읽어 인스턴스가 여럿이어도 다음 요청부터 같다. 고른 적 없으면 빈 글. */
    @Override
    @Transactional(readOnly = true)
    public String get() {
        return settings.findBySettingKeyIn(List.of(key)).stream().findFirst().map(DeploymentSetting::getSettingValue)
                .orElse("");
    }

    /**
     * @param name 빈 글이면 줄을 지운다(그 기능이 없다)
     * @return 저장한 이름
     * @throws SettingRejectedException 이름이 너무 길 때
     */
    @Transactional
    public String change(String actor, String name) {
        String value = name == null ? "" : name.strip();
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_NAME) {
            throw new SettingRejectedException("model is longer than " + MAX_NAME + " bytes");
        }
        if (value.isEmpty()) {
            settings.deleteById(key);
            return "";
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor)
                    .updatedAt(at).build());
        } else {
            row.change(value, actor, at);
            settings.save(row);
        }
        return value;
    }
}
