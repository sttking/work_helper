package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 로그인하면 열리는 앱의 모양 — 사람이 고르지 않았을 때의 배포 기본. 저장한 값이 없으면 지금까지의 모양(normal)이다. */
@Service
public class StartAppViewSetting {

    static final String KEY = "startApp.view";
    static final String FIRST = "normal";

    private final DeploymentSettingRepository settings;

    StartAppViewSetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public String get() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().map(DeploymentSetting::getSettingValue)
                .filter(UserSettingService.START_APP_VIEWS::contains).findFirst().orElse(FIRST);
    }

    /** @throws SettingRejectedException 모르는 모양 */
    @Transactional
    public void change(String actor, String view) {
        if (view == null || !UserSettingService.START_APP_VIEWS.contains(view)) {
            throw new SettingRejectedException("view must be one of "
                    + String.join(", ", UserSettingService.choicesOf(UserSettingService.START_APP_VIEW)));
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(KEY).settingValue(view).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(view, actor, at);
        }
        settings.save(row);
    }
}
