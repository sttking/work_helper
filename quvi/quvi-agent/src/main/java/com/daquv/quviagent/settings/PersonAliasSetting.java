package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사람을 찾고 태그할 때 이름·계정과 함께 별칭으로 쓰는 Request Attribute 의 이름들. 저장한 값이 없으면 하나도 없다. */
@Service
public class PersonAliasSetting {

    static final String KEY = "people.aliasAttributes";

    private final DeploymentSettingRepository settings;

    PersonAliasSetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public List<String> attributes() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst()
                .map(row -> List.of(row.getSettingValue().split(","))).orElse(List.of());
    }

    /** @param names Request Attribute 의 이름 — 문법에 쉼표가 없다. 비었으면 저장한 값을 지운다 */
    @Transactional
    public void change(String actor, List<String> names) {
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (names.isEmpty()) {
            if (row != null) {
                settings.deleteById(KEY);
            }
            return;
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        String value = String.join(",", names);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(KEY).settingValue(value).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(value, actor, at);
        }
        settings.save(row);
    }
}
