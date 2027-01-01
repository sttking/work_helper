package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 배포에서 한 번만 일어나는 일이 일어났다는 표시 — 배포 설정 표의 키 하나다. 운영자가 고르는 설정이 아니라 화면에 나오지 않는다.
 *
 * <p>계약: {@link #mark} 는 부르는 쪽의 트랜잭션 안에서 쓴다 — 한 번만 할 일과 같은 걸음에 표시가 선다.
 */
@Service
public class DeploymentMarks {

    private final DeploymentSettingRepository settings;

    DeploymentMarks(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public boolean has(String key) {
        return !settings.findBySettingKeyIn(List.of(key)).isEmpty();
    }

    @Transactional
    public void mark(String key, String by) {
        if (has(key)) {
            return;
        }
        settings.save(DeploymentSetting.builder().settingKey(key).settingValue("done").updatedBy(by)
                .updatedAt(LocalDateTime.now(Clock.systemUTC())).build());
    }
}
