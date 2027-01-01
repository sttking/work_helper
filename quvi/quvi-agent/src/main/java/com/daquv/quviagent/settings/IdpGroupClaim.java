package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 배포의 그룹 클레임 — IdP 로그인의 ID token 에서 IdP group 을 읽는 클레임의 이름. 줄이 없으면 로그인은 아무 Group 도 주지 않는다. 읽을 때마다
 * DB 에서 읽어 인스턴스가 여럿이어도 다음 로그인부터 같다.
 */
@Service
public class IdpGroupClaim {

    static final String KEY = "idp.groupClaim";

    private final DeploymentSettingRepository settings;

    IdpGroupClaim(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Optional<String> get() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().map(DeploymentSetting::getSettingValue);
    }

    /** @param claim null 이면 걷는다 — 부르는 쪽이 이름을 검사했다 */
    @Transactional
    public void set(String claim, String actor) {
        if (claim == null) {
            settings.deleteById(KEY);
            return;
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(KEY).settingValue(claim).updatedBy(actor).updatedAt(at)
                    .build());
        } else {
            row.change(claim, actor, at);
            settings.save(row);
        }
    }
}
